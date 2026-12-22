package com.yuuev.service;

import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.dto.LoginRequest;
import com.yuuev.entity.SysUser;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.security.JwtTokenProvider;
import com.yuuev.vo.AuthTokenVO;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private SysUserMapper sysUserMapper;
    private PasswordEncoder passwordEncoder;
    private JwtTokenProvider jwtTokenProvider;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private CaptchaService captchaService;
    private EmailCodeService emailCodeService;
    private BuiltinExtensionService builtinExtensionService;
    private AuthService authService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        sysUserMapper = mock(SysUserMapper.class);
        passwordEncoder = new BCryptPasswordEncoder();
        AppProperties properties = new AppProperties();
        properties.getJwt().setSecret("auth-service-test-secret-key-at-least-32-chars");
        properties.getJwt().setAccessExpireMinutes(120);
        properties.getJwt().setRefreshExpireDays(7);
        jwtTokenProvider = new JwtTokenProvider(properties);

        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        captchaService = mock(CaptchaService.class);
        emailCodeService = mock(EmailCodeService.class);
        builtinExtensionService = mock(BuiltinExtensionService.class);

        authService = new AuthService(
                sysUserMapper,
                passwordEncoder,
                jwtTokenProvider,
                redisTemplate,
                captchaService,
                emailCodeService,
                builtinExtensionService
        );
    }

    @Test
    void loginWithRememberMeSetsHttpOnlyCookieAndWhitelist() {
        SysUser user = new SysUser();
        user.setId(10L);
        user.setUsername("alice");
        user.setEmail("alice@example.com");
        user.setNickname("Alice");
        user.setPasswordHash(passwordEncoder.encode("Pass1234"));
        user.setStatus(1);
        when(sysUserMapper.selectOne(any())).thenReturn(user);

        LoginRequest req = new LoginRequest();
        req.setAccount("alice");
        req.setPassword("Pass1234");
        req.setRememberMe(true);
        req.setCaptchaToken("valid-pass-token");

        MockHttpServletResponse response = new MockHttpServletResponse();
        AuthTokenVO tokenVO = authService.login(req, response);

        verify(captchaService).consumePassToken("valid-pass-token");
        verify(valueOps).set(startsWith("yuuev:auth:refresh:10:"), eq("1"), eq(Duration.ofDays(7)));
        String setCookie = response.getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie)
                .contains("yuuev_refresh=")
                .contains("HttpOnly")
                .contains("SameSite=Lax")
                .contains("Path=/api/auth");
        assertThat(tokenVO.getAccessToken()).isNotBlank();
        assertThat(tokenVO.getUser().getUsername()).isEqualTo("alice");
    }

    @Test
    void refreshRejectsRevokedTokenWith40100() {
        JwtTokenProvider.RefreshTokenBundle bundle = jwtTokenProvider.createRefreshToken(10L, "alice");
        when(redisTemplate.hasKey("yuuev:auth:refresh:10:" + bundle.jti())).thenReturn(false);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(AuthService.REFRESH_COOKIE_NAME, bundle.token()));
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> authService.refresh(request, response))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
    }

    @Test
    void validatePasswordStrengthEnforcesLengthLettersAndDigits() {
        assertThatThrownBy(() -> authService.validatePasswordStrength("12345678"))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> authService.validatePasswordStrength("abcdefgh"))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> authService.validatePasswordStrength("Ab1"))
                .isInstanceOf(BizException.class);
        authService.validatePasswordStrength("YuuEv2026");
    }
}
