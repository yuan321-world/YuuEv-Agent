package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.LoginRequest;
import com.yuuev.dto.RegisterRequest;
import com.yuuev.dto.ResetPasswordRequest;
import com.yuuev.entity.SysUser;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.security.JwtTokenProvider;
import com.yuuev.vo.AuthTokenVO;
import com.yuuev.vo.UserProfileVO;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

@Service
public class AuthService {

    public static final String REFRESH_COOKIE_NAME = "yuuev_refresh";
    public static final String REFRESH_COOKIE_PATH = "/api/auth";
    public static final String REFRESH_WHITELIST_PREFIX = "yuuev:auth:refresh:";

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final StringRedisTemplate redisTemplate;
    private final CaptchaService captchaService;
    private final EmailCodeService emailCodeService;
    private final BuiltinExtensionService builtinExtensionService;

    public AuthService(
            SysUserMapper sysUserMapper,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider jwtTokenProvider,
            StringRedisTemplate redisTemplate,
            CaptchaService captchaService,
            EmailCodeService emailCodeService,
            BuiltinExtensionService builtinExtensionService
    ) {
        this.sysUserMapper = sysUserMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.redisTemplate = redisTemplate;
        this.captchaService = captchaService;
        this.emailCodeService = emailCodeService;
        this.builtinExtensionService = builtinExtensionService;
    }

    @Transactional
    public AuthTokenVO register(RegisterRequest request, HttpServletResponse response) {
        validatePasswordStrength(request.getPassword());

        String username = request.getUsername().trim();
        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);

        emailCodeService.verifyAndConsumeCode("register", email, request.getEmailCode());

        Long usernameCount = sysUserMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username)
        );
        if (usernameCount != null && usernameCount > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "用户名已被占用");
        }

        Long emailCount = sysUserMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getEmail, email)
        );
        if (emailCount != null && emailCount > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该邮箱已注册");
        }

        SysUser user = new SysUser();
        user.setUsername(username);
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        user.setNickname(
                request.getNickname() != null && !request.getNickname().isBlank()
                        ? request.getNickname().trim()
                        : username
        );
        user.setThemeMode("system");
        user.setTotalTokens(0L);
        user.setStatus(1);
        sysUserMapper.insert(user);

        builtinExtensionService.initDefaultsForUser(user.getId());

        return issueTokensForUser(user, request.isRememberMe(), response);
    }

    public AuthTokenVO login(LoginRequest request, HttpServletResponse response) {
        captchaService.consumePassToken(request.getCaptchaToken());

        String account = request.getAccount().trim();
        String normalizedEmail = account.toLowerCase(Locale.ROOT);

        SysUser user = sysUserMapper.selectOne(
                new LambdaQueryWrapper<SysUser>()
                        .eq(SysUser::getUsername, account)
                        .or()
                        .eq(SysUser::getEmail, normalizedEmail)
                        .last("LIMIT 1")
        );
        if (user == null || user.getPasswordHash() == null
                || !passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "账号或密码错误");
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            throw new BizException(ErrorCode.FORBIDDEN, "当前账号已被禁用");
        }

        return issueTokensForUser(user, request.isRememberMe(), response);
    }

    public AuthTokenVO refresh(HttpServletRequest request, HttpServletResponse response) {
        String refreshToken = extractRefreshCookie(request);
        Optional<JwtTokenProvider.ParsedToken> parsedOpt =
                jwtTokenProvider.parseToken(refreshToken, JwtTokenProvider.TYPE_REFRESH);
        if (parsedOpt.isEmpty() || parsedOpt.get().jti() == null) {
            clearRefreshCookie(response);
            throw new BizException(ErrorCode.UNAUTHORIZED, "登录态已失效，请重新登录");
        }

        JwtTokenProvider.ParsedToken parsed = parsedOpt.get();
        String whitelistKey = buildRefreshKey(parsed.userId(), parsed.jti());
        if (!Boolean.TRUE.equals(redisTemplate.hasKey(whitelistKey))) {
            clearRefreshCookie(response);
            throw new BizException(ErrorCode.UNAUTHORIZED, "登录态已吊销，请重新登录");
        }

        SysUser user = sysUserMapper.selectById(parsed.userId());
        if (user == null || user.getStatus() == null || user.getStatus() != 1) {
            redisTemplate.delete(whitelistKey);
            clearRefreshCookie(response);
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号不可用，请重新登录");
        }

        String newAccessToken = jwtTokenProvider.createAccessToken(user.getId(), user.getUsername());
        return AuthTokenVO.builder()
                .accessToken(newAccessToken)
                .expiresInSeconds(jwtTokenProvider.getAccessExpireSeconds())
                .user(UserProfileVO.from(user))
                .build();
    }

    public void logout(HttpServletRequest request, HttpServletResponse response) {
        String refreshToken = extractRefreshCookie(request);
        jwtTokenProvider.parseToken(refreshToken, JwtTokenProvider.TYPE_REFRESH)
                .ifPresent(parsed -> {
                    if (parsed.jti() != null) {
                        redisTemplate.delete(buildRefreshKey(parsed.userId(), parsed.jti()));
                    }
                });
        clearRefreshCookie(response);
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest request, HttpServletResponse response) {
        validatePasswordStrength(request.getNewPassword());

        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);
        emailCodeService.verifyAndConsumeCode("reset", email, request.getEmailCode());

        SysUser user = sysUserMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getEmail, email).last("LIMIT 1")
        );
        if (user == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该邮箱尚未注册账号");
        }

        user.setPasswordHash(passwordEncoder.encode(request.getNewPassword()));
        sysUserMapper.updateById(user);

        revokeAllUserRefreshTokens(user.getId());
        clearRefreshCookie(response);
    }

    public AuthTokenVO issueTokensForUser(SysUser user, boolean rememberMe, HttpServletResponse response) {
        String accessToken = jwtTokenProvider.createAccessToken(user.getId(), user.getUsername());
        if (rememberMe) {
            issueRefreshCookie(user, response);
        } else {
            clearRefreshCookie(response);
        }

        return AuthTokenVO.builder()
                .accessToken(accessToken)
                .expiresInSeconds(jwtTokenProvider.getAccessExpireSeconds())
                .user(UserProfileVO.from(user))
                .build();
    }

    public void issueRefreshCookie(SysUser user, HttpServletResponse response) {
        JwtTokenProvider.RefreshTokenBundle bundle =
                jwtTokenProvider.createRefreshToken(user.getId(), user.getUsername());
        String whitelistKey = buildRefreshKey(user.getId(), bundle.jti());
        redisTemplate.opsForValue().set(
                whitelistKey,
                "1",
                Duration.ofDays(bundle.expireDays())
        );

        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE_NAME, bundle.token())
                .httpOnly(true)
                .sameSite("Lax")
                .path(REFRESH_COOKIE_PATH)
                .maxAge(Duration.ofDays(bundle.expireDays()))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public void clearRefreshCookie(HttpServletResponse response) {
        ResponseCookie expired = ResponseCookie.from(REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .sameSite("Lax")
                .path(REFRESH_COOKIE_PATH)
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, expired.toString());
    }

    public void validatePasswordStrength(String password) {
        if (password == null || password.length() < 8 || password.length() > 64) {
            throw new BizException(ErrorCode.BAD_REQUEST, "密码长度需为 8~64 位");
        }
        boolean hasLetter = password.chars().anyMatch(Character::isLetter);
        boolean hasDigit = password.chars().anyMatch(Character::isDigit);
        if (!hasLetter || !hasDigit) {
            throw new BizException(ErrorCode.BAD_REQUEST, "密码需同时包含字母和数字");
        }
    }

    private void revokeAllUserRefreshTokens(Long userId) {
        String pattern = REFRESH_WHITELIST_PREFIX + userId + ":*";
        Set<String> matchedKeys = redisTemplate.execute((RedisCallback<Set<String>>) connection -> {
            Set<String> keys = new HashSet<>();
            ScanOptions options = ScanOptions.scanOptions().match(pattern).count(100).build();
            try (Cursor<byte[]> cursor = connection.keyCommands().scan(options)) {
                while (cursor.hasNext()) {
                    keys.add(new String(cursor.next(), StandardCharsets.UTF_8));
                }
            }
            return keys;
        });
        if (matchedKeys != null && !matchedKeys.isEmpty()) {
            redisTemplate.delete(matchedKeys);
        }
    }

    private String extractRefreshCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (REFRESH_COOKIE_NAME.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private String buildRefreshKey(Long userId, String jti) {
        return REFRESH_WHITELIST_PREFIX + userId + ":" + jti;
    }
}
