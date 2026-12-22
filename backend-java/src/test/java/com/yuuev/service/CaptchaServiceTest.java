package com.yuuev.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.CaptchaVerifyRequest;
import com.yuuev.vo.CaptchaInitVO;
import com.yuuev.vo.CaptchaVerifyVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CaptchaServiceTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ObjectMapper objectMapper;
    private CaptchaService captchaService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        objectMapper = new ObjectMapper();
        captchaService = new CaptchaService(redisTemplate, objectMapper);
    }

    @Test
    void initChallengeGeneratesTargetInRangeAndStoresTtl() {
        CaptchaInitVO initVO = captchaService.initChallenge();

        assertThat(initVO.getCaptchaId()).isNotBlank();
        assertThat(initVO.getTargetPercent()).isBetween(45, 85);
        verify(valueOps).set(
                eq(CaptchaService.CHALLENGE_PREFIX + initVO.getCaptchaId()),
                any(String.class),
                eq(Duration.ofSeconds(CaptchaService.CHALLENGE_TTL_SECONDS))
        );
    }

    @Test
    void verifyChallengeSucceedsWithinToleranceAndIssuesPassToken() throws Exception {
        String challengeJson = objectMapper.writeValueAsString(
                new CaptchaService.ChallengePayload(68, System.currentTimeMillis() - 600)
        );
        when(valueOps.getAndDelete(CaptchaService.CHALLENGE_PREFIX + "cid1")).thenReturn(challengeJson);

        CaptchaVerifyRequest req = new CaptchaVerifyRequest();
        req.setCaptchaId("cid1");
        req.setOffsetPercent(69.5);
        req.setDurationMs(540L);

        CaptchaVerifyVO result = captchaService.verifyChallenge(req);

        assertThat(result.getCaptchaToken()).isNotBlank();
        assertThat(result.getExpiresInSeconds()).isEqualTo(60);
        verify(valueOps).set(
                eq(CaptchaService.PASS_PREFIX + result.getCaptchaToken()),
                eq("1"),
                eq(Duration.ofSeconds(60))
        );
    }

    @Test
    void verifyChallengeRejectsMisalignedOrTooFastDrag() throws Exception {
        String challengeJson = objectMapper.writeValueAsString(
                new CaptchaService.ChallengePayload(68, System.currentTimeMillis() - 500)
        );
        when(valueOps.getAndDelete(CaptchaService.CHALLENGE_PREFIX + "cid2")).thenReturn(challengeJson);

        CaptchaVerifyRequest req = new CaptchaVerifyRequest();
        req.setCaptchaId("cid2");
        req.setOffsetPercent(50.0);
        req.setDurationMs(500L);

        assertThatThrownBy(() -> captchaService.verifyChallenge(req))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
    }

    @Test
    void consumePassTokenRejectsMissingOrReplayedToken() {
        when(valueOps.getAndDelete(CaptchaService.PASS_PREFIX + "used-token")).thenReturn(null);

        assertThatThrownBy(() -> captchaService.consumePassToken("used-token"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
    }
}
