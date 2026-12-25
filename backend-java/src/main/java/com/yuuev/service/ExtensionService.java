package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.ProbeMcpRequest;
import com.yuuev.dto.SaveExtensionRequest;
import com.yuuev.entity.UserPluginSkill;
import com.yuuev.mapper.UserPluginSkillMapper;
import com.yuuev.vo.ExtensionVO;
import com.yuuev.vo.McpProbeVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class ExtensionService {

    private static final Set<String> CREATABLE_TYPES = Set.of("MCP", "SKILL");
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final UserPluginSkillMapper extensionMapper;
    private final BuiltinExtensionService builtinExtensionService;
    private final PythonEngineClient pythonEngineClient;
    private final ObjectMapper objectMapper;

    public ExtensionService(
            UserPluginSkillMapper extensionMapper,
            BuiltinExtensionService builtinExtensionService,
            PythonEngineClient pythonEngineClient,
            ObjectMapper objectMapper
    ) {
        this.extensionMapper = extensionMapper;
        this.builtinExtensionService = builtinExtensionService;
        this.pythonEngineClient = pythonEngineClient;
        this.objectMapper = objectMapper;
    }

    public List<ExtensionVO> listExtensions(Long userId) {
        if (userId == null) {
            return builtinExtensionService.buildGuestCatalog().stream()
                    .map(this::toVO)
                    .toList();
        }
        builtinExtensionService.initDefaultsForUser(userId);
        List<UserPluginSkill> rows = extensionMapper.selectList(
                new LambdaQueryWrapper<UserPluginSkill>()
                        .eq(UserPluginSkill::getUserId, userId)
                        .orderByDesc(UserPluginSkill::getIsBuiltin)
                        .orderByAsc(UserPluginSkill::getId)
        );
        return rows.stream().map(this::toVO).toList();
    }

    @Transactional
    public ExtensionVO toggleExtension(Long userId, Long id, Boolean enabled) {
        UserPluginSkill row = requireOwned(userId, id);
        boolean nextEnabled = (enabled != null) ? enabled : !Integer.valueOf(1).equals(row.getEnabled());
        row.setEnabled(nextEnabled ? 1 : 0);
        row.setUpdatedAt(LocalDateTime.now());
        extensionMapper.updateById(row);
        return toVO(row);
    }

    @Transactional
    public ExtensionVO createExtension(Long userId, SaveExtensionRequest req) {
        String itemType = normalizeItemType(req.getItemType());
        if (!CREATABLE_TYPES.contains(itemType)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "仅支持新增自定义 MCP 或 SKILL 类型扩展");
        }

        String name = req.getName().trim();
        String code = normalizeCode(req.getCode(), name, itemType);
        validatePayloadByType(itemType, req);

        Long dup = extensionMapper.selectCount(
                new LambdaQueryWrapper<UserPluginSkill>()
                        .eq(UserPluginSkill::getUserId, userId)
                        .eq(UserPluginSkill::getItemType, itemType)
                        .eq(UserPluginSkill::getCode, code)
        );
        if (dup != null && dup > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "标识码 " + code + " 已存在，请更换其他 code");
        }

        UserPluginSkill entity = new UserPluginSkill();
        entity.setUserId(userId);
        entity.setItemType(itemType);
        entity.setCode(code);
        entity.setName(name);
        entity.setDescription(req.getDescription() != null ? req.getDescription().trim() : "");
        entity.setEnabled(Boolean.FALSE.equals(req.getEnabled()) ? 0 : 1);
        entity.setIsBuiltin(0);
        entity.setConfigJson("MCP".equals(itemType) ? writeConfigJson(req.getConfig()) : null);
        entity.setSkillMarkdown("SKILL".equals(itemType) ? req.getSkillMarkdown().trim() : null);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        extensionMapper.insert(entity);

        return toVO(entity);
    }

    @Transactional
    public ExtensionVO updateExtension(Long userId, Long id, SaveExtensionRequest req) {
        UserPluginSkill row = requireOwned(userId, id);
        boolean isBuiltin = Integer.valueOf(1).equals(row.getIsBuiltin());
        String itemType = row.getItemType();

        if (isBuiltin) {
            if (req.getEnabled() != null) {
                row.setEnabled(req.getEnabled() ? 1 : 0);
            }
            if ("SKILL".equals(itemType) && req.getSkillMarkdown() != null && !req.getSkillMarkdown().isBlank()) {
                row.setSkillMarkdown(req.getSkillMarkdown().trim());
            }
            if (req.getDescription() != null) {
                row.setDescription(req.getDescription().trim());
            }
        } else {
            validatePayloadByType(itemType, req);
            row.setName(req.getName().trim());
            row.setDescription(req.getDescription() != null ? req.getDescription().trim() : "");
            if (req.getEnabled() != null) {
                row.setEnabled(req.getEnabled() ? 1 : 0);
            }
            if ("MCP".equals(itemType)) {
                row.setConfigJson(writeConfigJson(req.getConfig()));
            } else if ("SKILL".equals(itemType)) {
                row.setSkillMarkdown(req.getSkillMarkdown().trim());
            }
        }

        row.setUpdatedAt(LocalDateTime.now());
        extensionMapper.updateById(row);
        return toVO(row);
    }

    @Transactional
    public void deleteExtension(Long userId, Long id) {
        UserPluginSkill row = requireOwned(userId, id);
        if (Integer.valueOf(1).equals(row.getIsBuiltin())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "内置工具插件与默认技能不可删除，可点击开关停用");
        }
        extensionMapper.deleteById(row.getId());
    }

    public McpProbeVO probeMcpEndpoint(ProbeMcpRequest req) {
        String url = req.getEndpointUrl().trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "MCP 端点地址必须以 http:// 或 https:// 开头");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("endpoint_url", url);
        if (req.getHeaders() != null && !req.getHeaders().isEmpty()) {
            payload.put("headers", req.getHeaders());
        }
        return pythonEngineClient.probeMcpServer(payload);
    }

    public boolean isPluginEnabled(Long userId, String pluginCode) {
        if (userId == null) {
            return true;
        }
        builtinExtensionService.initDefaultsForUser(userId);
        UserPluginSkill row = extensionMapper.selectOne(
                new LambdaQueryWrapper<UserPluginSkill>()
                        .eq(UserPluginSkill::getUserId, userId)
                        .eq(UserPluginSkill::getItemType, "PLUGIN")
                        .eq(UserPluginSkill::getCode, pluginCode)
                        .last("LIMIT 1")
        );
        return row == null || Integer.valueOf(1).equals(row.getEnabled());
    }

    public ActiveChatExtensions resolveActiveChatExtensions(Long userId, List<String> requestedSkillCodes) {
        if (userId == null) {
            List<String> guestPlugins = builtinExtensionService.buildGuestCatalog().stream()
                    .filter(e -> "PLUGIN".equals(e.getItemType()))
                    .map(UserPluginSkill::getCode)
                    .toList();
            List<Map<String, Object>> guestSkills = new ArrayList<>();
            if (requestedSkillCodes != null && !requestedSkillCodes.isEmpty()) {
                Set<String> reqSet = Set.copyOf(requestedSkillCodes);
                for (UserPluginSkill item : builtinExtensionService.buildGuestCatalog()) {
                    if ("SKILL".equals(item.getItemType()) && reqSet.contains(item.getCode())) {
                        guestSkills.add(Map.of(
                                "code", item.getCode(),
                                "name", item.getName(),
                                "markdown", item.getSkillMarkdown() != null ? item.getSkillMarkdown() : ""
                        ));
                    }
                }
            }
            return new ActiveChatExtensions(guestPlugins, guestSkills, List.of());
        }

        builtinExtensionService.initDefaultsForUser(userId);
        List<UserPluginSkill> allEnabled = extensionMapper.selectList(
                new LambdaQueryWrapper<UserPluginSkill>()
                        .eq(UserPluginSkill::getUserId, userId)
                        .eq(UserPluginSkill::getEnabled, 1)
                        .orderByAsc(UserPluginSkill::getId)
        );

        List<String> enabledPlugins = new ArrayList<>();
        List<Map<String, Object>> activeSkills = new ArrayList<>();
        List<Map<String, Object>> enabledMcpServers = new ArrayList<>();
        Set<String> requestedSet = (requestedSkillCodes != null && !requestedSkillCodes.isEmpty())
                ? Set.copyOf(requestedSkillCodes)
                : Collections.emptySet();

        for (UserPluginSkill item : allEnabled) {
            if ("PLUGIN".equals(item.getItemType())) {
                enabledPlugins.add(item.getCode());
            } else if ("SKILL".equals(item.getItemType()) && requestedSet.contains(item.getCode())) {
                activeSkills.add(Map.of(
                        "code", item.getCode(),
                        "name", item.getName(),
                        "markdown", item.getSkillMarkdown() != null ? item.getSkillMarkdown() : ""
                ));
            } else if ("MCP".equals(item.getItemType())) {
                Map<String, Object> cfg = readConfigJson(item.getConfigJson());
                Object endpointObj = cfg.get("endpointUrl");
                if (endpointObj instanceof String endpoint && !endpoint.isBlank()) {
                    Map<String, Object> server = new LinkedHashMap<>();
                    server.put("code", item.getCode());
                    server.put("name", item.getName());
                    server.put("endpoint_url", endpoint.trim());
                    if (cfg.get("headers") instanceof Map<?, ?> rawHeaders) {
                        Map<String, String> cleanHeaders = new LinkedHashMap<>();
                        rawHeaders.forEach((k, v) -> {
                            if (k != null && v != null) {
                                cleanHeaders.put(String.valueOf(k), String.valueOf(v));
                            }
                        });
                        server.put("headers", cleanHeaders);
                    }
                    enabledMcpServers.add(server);
                }
            }
        }

        return new ActiveChatExtensions(enabledPlugins, activeSkills, enabledMcpServers);
    }

    private UserPluginSkill requireOwned(Long userId, Long id) {
        UserPluginSkill row = extensionMapper.selectById(id);
        if (row == null || !userId.equals(row.getUserId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "未找到对应的插件或技能，或无权操作");
        }
        return row;
    }

    private void validatePayloadByType(String itemType, SaveExtensionRequest req) {
        if ("MCP".equals(itemType)) {
            Map<String, Object> cfg = req.getConfig();
            Object urlObj = (cfg != null) ? cfg.get("endpointUrl") : null;
            if (!(urlObj instanceof String url) || (!url.trim().startsWith("http://") && !url.trim().startsWith("https://"))) {
                throw new BizException(ErrorCode.BAD_REQUEST, "MCP 插件需要填写有效的 http:// 或 https:// Endpoint URL");
            }
        } else if ("SKILL".equals(itemType)) {
            if (req.getSkillMarkdown() == null || req.getSkillMarkdown().isBlank()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "SKILL.md 技能正文内容不能为空");
            }
        }
    }

    private String normalizeItemType(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private String normalizeCode(String rawCode, String name, String itemType) {
        String candidate = (rawCode != null && !rawCode.isBlank()) ? rawCode.trim() : name;
        String slug = candidate.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_-]+", "_")
                .replaceAll("^_+|_+$", "");
        if (slug.isBlank()) {
            slug = itemType.toLowerCase(Locale.ROOT) + "_" + UUID.randomUUID().toString().substring(0, 6);
        }
        return slug.length() > 64 ? slug.substring(0, 64) : slug;
    }

    private String writeConfigJson(Map<String, Object> config) {
        if (config == null || config.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(config);
        } catch (JsonProcessingException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST, "扩展配置 JSON 格式无效");
        }
    }

    private Map<String, Object> readConfigJson(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException ex) {
            return Map.of();
        }
    }

    private ExtensionVO toVO(UserPluginSkill entity) {
        return ExtensionVO.builder()
                .id(entity.getId())
                .itemType(entity.getItemType())
                .code(entity.getCode())
                .name(entity.getName())
                .description(entity.getDescription())
                .enabled(Integer.valueOf(1).equals(entity.getEnabled()))
                .builtin(Integer.valueOf(1).equals(entity.getIsBuiltin()))
                .config(readConfigJson(entity.getConfigJson()))
                .skillMarkdown(entity.getSkillMarkdown())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    public record ActiveChatExtensions(
            List<String> enabledPlugins,
            List<Map<String, Object>> activeSkills,
            List<Map<String, Object>> mcpServers
    ) {
    }
}
