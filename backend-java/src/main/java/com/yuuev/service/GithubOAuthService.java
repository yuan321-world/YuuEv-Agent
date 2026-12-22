package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.entity.SysUser;
import com.yuuev.entity.UserOauthBinding;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.mapper.UserOauthBindingMapper;
import com.yuuev.vo.GithubOAuthUrlVO;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
public class GithubOAuthService {

    private static final String OAUTH_STATE_PREFIX = "yuuev:oauth:state:";
    private static final String PROVIDER_GITHUB = "GITHUB";
    private static final Duration STATE_TTL = Duration.ofMinutes(5);

    private final AppProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final WebClient githubWebClient;
    private final SysUserMapper sysUserMapper;
    private final UserOauthBindingMapper oauthBindingMapper;
    private final BuiltinExtensionService builtinExtensionService;
    private final AuthService authService;

    public GithubOAuthService(
            AppProperties properties,
            StringRedisTemplate redisTemplate,
            WebClient.Builder webClientBuilder,
            SysUserMapper sysUserMapper,
            UserOauthBindingMapper oauthBindingMapper,
            BuiltinExtensionService builtinExtensionService,
            AuthService authService
    ) {
        this.properties = properties;
        this.redisTemplate = redisTemplate;
        this.githubWebClient = webClientBuilder
                .defaultHeader(HttpHeaders.USER_AGENT, "YuuEv-App")
                .build();
        this.sysUserMapper = sysUserMapper;
        this.oauthBindingMapper = oauthBindingMapper;
        this.builtinExtensionService = builtinExtensionService;
        this.authService = authService;
    }

    public GithubOAuthUrlVO buildAuthorizeUrl() {
        ensureConfigured();
        String state = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(OAUTH_STATE_PREFIX + state, "1", STATE_TTL);

        String authorizeUrl = UriComponentsBuilder
                .fromUriString("https://github.com/login/oauth/authorize")
                .queryParam("client_id", properties.getGithub().getClientId())
                .queryParam("redirect_uri", properties.getGithub().getRedirectUri())
                .queryParam("scope", "read:user user:email")
                .queryParam("state", state)
                .build()
                .encode(StandardCharsets.UTF_8)
                .toUriString();

        return GithubOAuthUrlVO.builder()
                .authorizeUrl(authorizeUrl)
                .state(state)
                .build();
    }

    @Transactional
    public String handleCallback(String code, String state, HttpServletResponse response) {
        String frontendBase = properties.getFrontendOrigin().replaceAll("/+$", "");
        try {
            ensureConfigured();
            if (code == null || code.isBlank() || state == null || state.isBlank()) {
                return buildErrorRedirect(frontendBase, "missing_params");
            }
            String validState = redisTemplate.opsForValue().getAndDelete(OAUTH_STATE_PREFIX + state.trim());
            if (!"1".equals(validState)) {
                return buildErrorRedirect(frontendBase, "invalid_state");
            }

            String githubAccessToken = exchangeCodeForToken(code.trim());
            Map<String, Object> ghUser = fetchGithubUser(githubAccessToken);
            String providerUserId = String.valueOf(ghUser.get("id"));
            String login = ghUser.get("login") != null ? String.valueOf(ghUser.get("login")) : "ghuser";
            String nickname = ghUser.get("name") != null && !String.valueOf(ghUser.get("name")).isBlank()
                    ? String.valueOf(ghUser.get("name"))
                    : login;
            String avatarUrl = ghUser.get("avatar_url") != null ? String.valueOf(ghUser.get("avatar_url")) : null;
            String email = resolveGithubEmail(githubAccessToken, ghUser);

            SysUser user = findOrCreateUser(providerUserId, login, nickname, avatarUrl, email);
            authService.issueRefreshCookie(user, response);
            return frontendBase + "/chat?oauth=github_success";
        } catch (Exception ex) {
            log.warn("GitHub OAuth callback failed: {}", ex.getMessage());
            return buildErrorRedirect(frontendBase, "oauth_failed");
        }
    }

    private SysUser findOrCreateUser(
            String providerUserId,
            String login,
            String nickname,
            String avatarUrl,
            String email
    ) {
        UserOauthBinding existingBinding = oauthBindingMapper.selectOne(
                new LambdaQueryWrapper<UserOauthBinding>()
                        .eq(UserOauthBinding::getProvider, PROVIDER_GITHUB)
                        .eq(UserOauthBinding::getProviderUserId, providerUserId)
                        .last("LIMIT 1")
        );
        if (existingBinding != null) {
            SysUser boundUser = sysUserMapper.selectById(existingBinding.getUserId());
            if (boundUser != null && boundUser.getStatus() != null && boundUser.getStatus() == 1) {
                return boundUser;
            }
            throw new BizException(ErrorCode.FORBIDDEN, "关联账号已被禁用");
        }

        SysUser user = null;
        if (email != null && !email.isBlank()) {
            user = sysUserMapper.selectOne(
                    new LambdaQueryWrapper<SysUser>()
                            .eq(SysUser::getEmail, email.toLowerCase(Locale.ROOT))
                            .last("LIMIT 1")
            );
        }

        if (user == null) {
            user = new SysUser();
            user.setUsername(generateUniqueUsername(login));
            user.setEmail(email != null && !email.isBlank() ? email.toLowerCase(Locale.ROOT) : null);
            user.setNickname(nickname.length() > 64 ? nickname.substring(0, 64) : nickname);
            user.setAvatarUrl(avatarUrl);
            user.setThemeMode("system");
            user.setTotalTokens(0L);
            user.setStatus(1);
            sysUserMapper.insert(user);
            builtinExtensionService.initDefaultsForUser(user.getId());
        }

        UserOauthBinding binding = new UserOauthBinding();
        binding.setUserId(user.getId());
        binding.setProvider(PROVIDER_GITHUB);
        binding.setProviderUserId(providerUserId);
        binding.setProviderUsername(login);
        oauthBindingMapper.insert(binding);
        return user;
    }

    private String generateUniqueUsername(String rawLogin) {
        String sanitized = rawLogin.replaceAll("[^a-zA-Z0-9_]", "_");
        if (sanitized.length() < 3) {
            sanitized = "gh_" + sanitized;
        }
        String base = sanitized.length() > 24 ? sanitized.substring(0, 24) : sanitized;
        String candidate = base;
        int attempt = 0;
        while (sysUserMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, candidate)
        ) > 0) {
            attempt++;
            candidate = base + "_" + attempt;
        }
        return candidate;
    }

    private String exchangeCodeForToken(String code) {
        Map<String, Object> tokenResp = githubWebClient.post()
                .uri("https://github.com/login/oauth/access_token")
                .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "client_id", properties.getGithub().getClientId(),
                        "client_secret", properties.getGithub().getClientSecret(),
                        "code", code,
                        "redirect_uri", properties.getGithub().getRedirectUri()
                ))
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>() {})
                .timeout(Duration.ofSeconds(10))
                .block();

        if (tokenResp == null || tokenResp.get("access_token") == null) {
            throw new BizException(ErrorCode.UPSTREAM_ERROR, "GitHub 授权令牌获取失败");
        }
        return String.valueOf(tokenResp.get("access_token"));
    }

    private Map<String, Object> fetchGithubUser(String accessToken) {
        Map<String, Object> profile = githubWebClient.get()
                .uri("https://api.github.com/user")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>() {})
                .timeout(Duration.ofSeconds(10))
                .block();
        if (profile == null || profile.get("id") == null) {
            throw new BizException(ErrorCode.UPSTREAM_ERROR, "获取 GitHub 用户信息失败");
        }
        return profile;
    }

    private String resolveGithubEmail(String accessToken, Map<String, Object> ghUser) {
        Object directEmail = ghUser.get("email");
        if (directEmail != null && !String.valueOf(directEmail).isBlank()) {
            return String.valueOf(directEmail);
        }
        try {
            List<Map<String, Object>> emails = githubWebClient.get()
                    .uri("https://api.github.com/user/emails")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .retrieve()
                    .bodyToMono(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
                    .timeout(Duration.ofSeconds(8))
                    .block();
            if (emails != null) {
                return emails.stream()
                        .filter(e -> Boolean.TRUE.equals(e.get("primary")) && Boolean.TRUE.equals(e.get("verified")))
                        .map(e -> String.valueOf(e.get("email")))
                        .findFirst()
                        .orElse(null);
            }
        } catch (Exception ex) {
            log.debug("Could not fetch GitHub private email: {}", ex.getMessage());
        }
        return null;
    }

    private void ensureConfigured() {
        String clientId = properties.getGithub().getClientId();
        String clientSecret = properties.getGithub().getClientSecret();
        if (clientId == null || clientId.isBlank() || clientId.startsWith("your_")
                || clientSecret == null || clientSecret.isBlank() || clientSecret.startsWith("your_")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "尚未配置 GitHub OAuth 凭据，请在 .env 中填入真实 Client ID 与 Secret");
        }
    }

    private String buildErrorRedirect(String frontendBase, String reason) {
        return frontendBase + "/chat?oauth=github_error&reason=" + URLEncoder.encode(reason, StandardCharsets.UTF_8);
    }
}
