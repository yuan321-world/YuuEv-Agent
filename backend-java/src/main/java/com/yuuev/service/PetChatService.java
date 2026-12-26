package com.yuuev.service;

import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.PetChatRequest;
import com.yuuev.entity.SysUser;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.PetChatVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Slf4j
@Service
public class PetChatService {

    static final int GUEST_DAILY_LIMIT = 30;
    private static final int MAX_HISTORY_ITEMS = 12;
    private static final ZoneId CN_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static final Set<String> ALLOWED_MOODS = Set.of(
            "idle", "happy", "shy", "thinking", "eureka", "curtsy", "yawn", "error"
    );
    private static final Set<String> ALLOWED_PERSONAS = Set.of(
            "maid", "tsundere", "cute", "roast"
    );

    private final SysUserMapper sysUserMapper;
    private final UserApiProviderService apiProviderService;
    private final FreeDefaultProviderService freeDefaultProviderService;
    private final PythonEngineClient pythonEngineClient;
    private final StringRedisTemplate stringRedisTemplate;

    public PetChatService(
            SysUserMapper sysUserMapper,
            UserApiProviderService apiProviderService,
            FreeDefaultProviderService freeDefaultProviderService,
            PythonEngineClient pythonEngineClient,
            StringRedisTemplate stringRedisTemplate
    ) {
        this.sysUserMapper = sysUserMapper;
        this.apiProviderService = apiProviderService;
        this.freeDefaultProviderService = freeDefaultProviderService;
        this.pythonEngineClient = pythonEngineClient;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public PetChatVO chat(Long userId, String clientIp, PetChatRequest request) {
        if (userId == null) {
            enforceGuestDailyLimit(clientIp);
        }

        String nickname = null;
        String preferenceText = null;
        if (userId != null) {
            SysUser user = sysUserMapper.selectById(userId);
            if (user != null) {
                nickname = hasText(user.getNickname()) ? user.getNickname().trim() : user.getUsername();
                preferenceText = hasText(user.getPreferenceText()) ? user.getPreferenceText().trim() : null;
            }
        }

        ResolvedEndpoint endpoint = resolveEndpoint(userId);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("provider_cfg", Map.of(
                "base_url", endpoint.baseUrl(),
                "api_key", endpoint.apiKey()
        ));
        payload.put("model_id", endpoint.modelId());
        payload.put("message", request.getMessage().trim());
        payload.put("history", buildSanitizedHistory(request.getHistory()));
        if (hasText(nickname)) {
            payload.put("user_nickname", nickname);
        }
        if (hasText(preferenceText)) {
            payload.put("preference_text", preferenceText);
        }
        payload.put("current_time_label", ZonedDateTime.now(CN_ZONE).format(TIME_FMT));
        payload.put("persona", sanitizePersona(request.getPersona()));

        PythonEngineClient.PythonPetChatResponse response = pythonEngineClient.petChat(payload);
        String mood = sanitizeMood(response.mood());

        return PetChatVO.builder()
                .reply(response.reply().trim())
                .mood(mood)
                .modelId(endpoint.modelId())
                .build();
    }

    private void enforceGuestDailyLimit(String clientIp) {
        String normalizedIp = hasText(clientIp) ? clientIp.trim() : "unknown";
        String day = LocalDate.now(CN_ZONE).toString();
        String key = "yuuev:pet:guest:" + day + ":" + normalizedIp;
        try {
            Long count = stringRedisTemplate.opsForValue().increment(key);
            if (count != null && count == 1L) {
                stringRedisTemplate.expire(key, Duration.ofHours(26));
            }
            if (count != null && count > GUEST_DAILY_LIMIT) {
                throw new BizException(
                        ErrorCode.TOO_MANY_REQUESTS,
                        "今日游客宠物闲聊额度（30 次）已用完，登录后即可继续和 Yuu 酱畅聊"
                );
            }
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Pet guest rate-limit Redis check skipped: {}", ex.getMessage());
        }
    }

    private ResolvedEndpoint resolveEndpoint(Long userId) {
        Optional<FreeDefaultProviderService.ResolvedFreeProvider> fastFree =
                freeDefaultProviderService.resolveFastMapProvider();
        if (fastFree.isPresent()) {
            FreeDefaultProviderService.ResolvedFreeProvider fp = fastFree.get();
            return new ResolvedEndpoint(fp.baseUrl(), fp.apiKey(), fp.modelId());
        }

        if (userId != null) {
            UserApiProviderService.DecryptedProviderConfig active =
                    apiProviderService.resolveActiveProviderForUser(userId);
            if (active != null && hasText(active.baseUrl()) && hasText(active.apiKey())) {
                String modelId = hasText(active.defaultChatModel())
                        ? active.defaultChatModel().trim()
                        : "gpt-4o-mini";
                return new ResolvedEndpoint(active.baseUrl(), active.apiKey(), modelId);
            }
        }

        Optional<FreeDefaultProviderService.ResolvedFreeProvider> primaryFree =
                freeDefaultProviderService.resolvePrimaryDefaultProvider();
        if (primaryFree.isPresent()) {
            FreeDefaultProviderService.ResolvedFreeProvider fp = primaryFree.get();
            return new ResolvedEndpoint(fp.baseUrl(), fp.apiKey(), fp.modelId());
        }

        throw new BizException(ErrorCode.BAD_REQUEST, "当前未配置可用的 AI 模型，请先在设置中配置 API Key");
    }

    private List<Map<String, String>> buildSanitizedHistory(List<PetChatRequest.HistoryItem> history) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        List<Map<String, String>> valid = new ArrayList<>();
        for (PetChatRequest.HistoryItem item : history) {
            if (item == null || !hasText(item.getRole()) || !hasText(item.getContent())) {
                continue;
            }
            String role = item.getRole().trim().toLowerCase(Locale.ROOT);
            if (!"user".equals(role) && !"assistant".equals(role)) {
                continue;
            }
            valid.add(Map.of("role", role, "content", item.getContent().trim()));
        }
        if (valid.size() <= MAX_HISTORY_ITEMS) {
            return valid;
        }
        return valid.subList(valid.size() - MAX_HISTORY_ITEMS, valid.size());
    }

    private String sanitizeMood(String rawMood) {
        if (!hasText(rawMood)) {
            return "idle";
        }
        String normalized = rawMood.trim().toLowerCase(Locale.ROOT);
        return ALLOWED_MOODS.contains(normalized) ? normalized : "idle";
    }

    private String sanitizePersona(String rawPersona) {
        if (!hasText(rawPersona)) {
            return "maid";
        }
        String normalized = rawPersona.trim().toLowerCase(Locale.ROOT);
        return ALLOWED_PERSONAS.contains(normalized) ? normalized : "maid";
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private record ResolvedEndpoint(String baseUrl, String apiKey, String modelId) {
    }
}
