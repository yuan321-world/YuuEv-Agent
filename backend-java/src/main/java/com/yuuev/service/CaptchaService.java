package com.yuuev.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.CaptchaVerifyRequest;
import com.yuuev.vo.CaptchaInitVO;
import com.yuuev.vo.CaptchaVerifyVO;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.UUID;

@Service
public class CaptchaService {

    public static final String CHALLENGE_PREFIX = "yuuev:captcha:challenge:";
    public static final String PASS_PREFIX = "yuuev:captcha:pass:";
    public static final int CHALLENGE_TTL_SECONDS = 120;
    public static final int PASS_TTL_SECONDS = 60;
    public static final double TOLERANCE_PERCENT = 4.0;
    private static final long MIN_DRAG_DURATION_MS = 200L;
    private static final long MAX_DRAG_DURATION_MS = 30_000L;
    private static final long MIN_SERVER_ELAPSED_MS = 150L;

    private final SecureRandom secureRandom = new SecureRandom();
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public CaptchaService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public CaptchaInitVO initChallenge() {
        String captchaId = UUID.randomUUID().toString().replace("-", "");
        int targetPercent = 45 + secureRandom.nextInt(41); // 45..85
        ChallengePayload payload = new ChallengePayload(targetPercent, System.currentTimeMillis());
        try {
            String json = objectMapper.writeValueAsString(payload);
            redisTemplate.opsForValue().set(
                    CHALLENGE_PREFIX + captchaId,
                    json,
                    Duration.ofSeconds(CHALLENGE_TTL_SECONDS)
            );
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize captcha challenge", ex);
        }

        return CaptchaInitVO.builder()
                .captchaId(captchaId)
                .targetPercent(targetPercent)
                .tolerancePercent(TOLERANCE_PERCENT)
                .build();
    }

    public CaptchaVerifyVO verifyChallenge(CaptchaVerifyRequest request) {
        String key = CHALLENGE_PREFIX + request.getCaptchaId().trim();
        String rawJson = redisTemplate.opsForValue().getAndDelete(key);
        if (rawJson == null || rawJson.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "滑块验证已过期或已失效，请重新拖动");
        }

        ChallengePayload challenge;
        try {
            challenge = objectMapper.readValue(rawJson, ChallengePayload.class);
        } catch (JsonProcessingException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST, "滑块验证数据异常，请重试");
        }

        long serverElapsed = System.currentTimeMillis() - challenge.createdAt();
        long clientDuration = request.getDurationMs();
        double diff = Math.abs(request.getOffsetPercent() - challenge.targetPercent());

        if (diff > TOLERANCE_PERCENT
                || clientDuration < MIN_DRAG_DURATION_MS
                || clientDuration > MAX_DRAG_DURATION_MS
                || serverElapsed < MIN_SERVER_ELAPSED_MS) {
            throw new BizException(ErrorCode.BAD_REQUEST, "滑块位置未对齐或轨迹异常，请重新验证");
        }

        String captchaToken = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(
                PASS_PREFIX + captchaToken,
                "1",
                Duration.ofSeconds(PASS_TTL_SECONDS)
        );

        return CaptchaVerifyVO.builder()
                .captchaToken(captchaToken)
                .expiresInSeconds(PASS_TTL_SECONDS)
                .build();
    }

    public void consumePassToken(String captchaToken) {
        if (captchaToken == null || captchaToken.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请先完成滑块人机验证");
        }
        String key = PASS_PREFIX + captchaToken.trim();
        String passed = redisTemplate.opsForValue().getAndDelete(key);
        if (!"1".equals(passed)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "滑块验证凭证无效或已过期，请重新验证");
        }
    }

    public record ChallengePayload(int targetPercent, long createdAt) {
    }
}
