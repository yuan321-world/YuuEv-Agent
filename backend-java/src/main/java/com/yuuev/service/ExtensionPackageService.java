package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.ImportMcpRequest;
import com.yuuev.entity.UserPluginSkill;
import com.yuuev.mapper.UserPluginSkillMapper;
import com.yuuev.vo.ExtensionImportResultVO;
import com.yuuev.vo.ExtensionVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

@Service
public class ExtensionPackageService {

    private static final long MAX_UPLOAD_BYTES = 5L * 1024 * 1024;
    private static final int MAX_ZIP_TEXT_BYTES = 512 * 1024;
    private static final int MAX_ZIP_ENTRIES = 80;
    private static final int MAX_REFERENCE_FILES = 8;
    private static final int MAX_SKILL_MARKDOWN_CHARS = 40000;
    private static final String REF_SECTION_HEADER = "## 附带参考资料";
    private static final Pattern REF_MARKER_PATTERN =
            Pattern.compile("<!--\\s*yuuev-ref:\\s*([^>]+?)\\s*-->\\R?");
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final UserPluginSkillMapper extensionMapper;
    private final BuiltinExtensionService builtinExtensionService;
    private final ObjectMapper objectMapper;

    public ExtensionPackageService(
            UserPluginSkillMapper extensionMapper,
            BuiltinExtensionService builtinExtensionService,
            ObjectMapper objectMapper
    ) {
        this.extensionMapper = extensionMapper;
        this.builtinExtensionService = builtinExtensionService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public ExtensionImportResultVO importSkillPackage(Long userId, MultipartFile file, boolean overwrite) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择要导入的 .md 或 .zip 技能文件");
        }
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            throw new BizException(ErrorCode.BAD_REQUEST, "技能包文件不能超过 5 MB");
        }

        String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename().trim() : "skill.md";
        String lowerName = originalName.toLowerCase(Locale.ROOT);

        byte[] rawBytes;
        try {
            rawBytes = file.getBytes();
        } catch (IOException ex) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "读取上传文件失败");
        }

        ParsedSkill parsed;
        if (lowerName.endsWith(".zip")) {
            parsed = parseZipSkillPackage(rawBytes, originalName);
        } else if (lowerName.endsWith(".md") || lowerName.endsWith(".markdown") || lowerName.endsWith(".txt")) {
            parsed = parseMarkdownSkill(new String(rawBytes, StandardCharsets.UTF_8), originalName, List.of());
        } else {
            throw new BizException(ErrorCode.BAD_REQUEST, "仅支持导入 .md、.markdown、.txt 或 .zip 技能包");
        }

        builtinExtensionService.initDefaultsForUser(userId);
        UserPluginSkill existing = extensionMapper.selectOne(
                new LambdaQueryWrapper<UserPluginSkill>()
                        .eq(UserPluginSkill::getUserId, userId)
                        .eq(UserPluginSkill::getItemType, "SKILL")
                        .eq(UserPluginSkill::getCode, parsed.code())
                        .last("LIMIT 1")
        );

        List<String> notes = new ArrayList<>(parsed.notes());
        Map<String, Object> metaConfig = new LinkedHashMap<>();
        if (!parsed.referencePaths().isEmpty()) {
            metaConfig.put("referenceCount", parsed.referencePaths().size());
            metaConfig.put("references", parsed.referencePaths());
        }

        UserPluginSkill saved;
        if (existing != null) {
            if (!overwrite) {
                throw new BizException(
                        ErrorCode.BAD_REQUEST,
                        "已存在标识码为 @" + parsed.code() + " 的技能，请勾选「覆盖同名已有项」后重试"
                );
            }
            if (Integer.valueOf(1).equals(existing.getIsBuiltin())) {
                existing.setDescription(parsed.description());
                existing.setSkillMarkdown(parsed.fullMarkdown());
                existing.setEnabled(1);
            } else {
                existing.setName(parsed.name());
                existing.setDescription(parsed.description());
                existing.setSkillMarkdown(parsed.fullMarkdown());
                existing.setConfigJson(metaConfig.isEmpty() ? null : writeJson(metaConfig));
                existing.setEnabled(1);
            }
            existing.setUpdatedAt(LocalDateTime.now());
            extensionMapper.updateById(existing);
            saved = existing;
            notes.add("已覆盖更新原有技能 @" + parsed.code());
        } else {
            UserPluginSkill entity = new UserPluginSkill();
            entity.setUserId(userId);
            entity.setItemType("SKILL");
            entity.setCode(parsed.code());
            entity.setName(parsed.name());
            entity.setDescription(parsed.description());
            entity.setEnabled(1);
            entity.setIsBuiltin(0);
            entity.setConfigJson(metaConfig.isEmpty() ? null : writeJson(metaConfig));
            entity.setSkillMarkdown(parsed.fullMarkdown());
            entity.setCreatedAt(LocalDateTime.now());
            entity.setUpdatedAt(LocalDateTime.now());
            extensionMapper.insert(entity);
            saved = entity;
        }

        return ExtensionImportResultVO.builder()
                .imported(List.of(toVO(saved)))
                .skipped(List.of())
                .notes(notes)
                .build();
    }

    @Transactional
    public ExtensionImportResultVO importMcpJson(Long userId, ImportMcpRequest req) {
        if (req == null || req.getJson() == null || req.getJson().isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请提供有效的 MCP JSON 配置");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(stripBom(req.getJson()).trim());
        } catch (JsonProcessingException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST, "JSON 格式解析失败，请检查括号与引号是否正确");
        }

        List<McpCandidate> candidates = extractMcpCandidates(root);
        if (candidates.isEmpty()) {
            throw new BizException(
                    ErrorCode.BAD_REQUEST,
                    "未识别到 MCP 服务条目，请使用 {\"mcpServers\": {\"name\": {\"url\": \"https://...\"}}} 或数组格式"
            );
        }

        builtinExtensionService.initDefaultsForUser(userId);
        List<ExtensionVO> imported = new ArrayList<>();
        List<ExtensionImportResultVO.SkippedItem> skipped = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        for (McpCandidate candidate : candidates) {
            if (candidate.endpointUrl() == null || candidate.endpointUrl().isBlank()) {
                String reason = (candidate.stdioCommand() != null && !candidate.stdioCommand().isBlank())
                        ? "检测到本地 stdio 命令（" + candidate.stdioCommand() + "），Web 版仅支持远程 HTTP/SSE MCP 端点"
                        : "缺少有效的 http:// 或 https:// Endpoint URL";
                skipped.add(ExtensionImportResultVO.SkippedItem.builder()
                        .code(candidate.code())
                        .name(candidate.name())
                        .reason(reason)
                        .build());
                continue;
            }

            String url = candidate.endpointUrl().trim();
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                skipped.add(ExtensionImportResultVO.SkippedItem.builder()
                        .code(candidate.code())
                        .name(candidate.name())
                        .reason("Endpoint URL 必须以 http:// 或 https:// 开头")
                        .build());
                continue;
            }

            UserPluginSkill existing = extensionMapper.selectOne(
                    new LambdaQueryWrapper<UserPluginSkill>()
                            .eq(UserPluginSkill::getUserId, userId)
                            .eq(UserPluginSkill::getItemType, "MCP")
                            .eq(UserPluginSkill::getCode, candidate.code())
                            .last("LIMIT 1")
            );

            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("endpointUrl", url);
            if (!candidate.headers().isEmpty()) {
                cfg.put("headers", candidate.headers());
            }

            if (existing != null) {
                if (!req.isOverwrite()) {
                    skipped.add(ExtensionImportResultVO.SkippedItem.builder()
                            .code(candidate.code())
                            .name(candidate.name())
                            .reason("已存在同名标识码，未勾选覆盖已跳过")
                            .build());
                    continue;
                }
                existing.setName(candidate.name());
                existing.setDescription(candidate.description());
                existing.setConfigJson(writeJson(cfg));
                existing.setEnabled(1);
                existing.setUpdatedAt(LocalDateTime.now());
                extensionMapper.updateById(existing);
                imported.add(toVO(existing));
                notes.add("已覆盖更新 MCP：" + candidate.name());
            } else {
                UserPluginSkill entity = new UserPluginSkill();
                entity.setUserId(userId);
                entity.setItemType("MCP");
                entity.setCode(candidate.code());
                entity.setName(candidate.name());
                entity.setDescription(candidate.description());
                entity.setEnabled(1);
                entity.setIsBuiltin(0);
                entity.setConfigJson(writeJson(cfg));
                entity.setCreatedAt(LocalDateTime.now());
                entity.setUpdatedAt(LocalDateTime.now());
                extensionMapper.insert(entity);
                imported.add(toVO(entity));
            }
        }

        return ExtensionImportResultVO.builder()
                .imported(imported)
                .skipped(skipped)
                .notes(notes)
                .build();
    }

    public ExportedFile exportSkill(Long userId, Long id, String format) {
        UserPluginSkill row = extensionMapper.selectById(id);
        if (row == null || !userId.equals(row.getUserId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "未找到对应的技能，或无权导出");
        }
        if (!"SKILL".equals(row.getItemType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "仅支持导出 SKILL.md 类型技能");
        }

        String safeCode = sanitizeFileSlug(row.getCode());
        String body = row.getSkillMarkdown() != null ? row.getSkillMarkdown().trim() : "";

        if ("zip".equalsIgnoreCase(format)) {
            byte[] zipBytes = buildSkillZip(row, safeCode, body);
            return new ExportedFile(safeCode + "-skill.zip", "application/zip", zipBytes);
        }

        String markdownWithFrontmatter = buildFrontmatter(row) + "\n" + body + "\n";
        return new ExportedFile(
                safeCode + ".md",
                "text/markdown; charset=utf-8",
                markdownWithFrontmatter.getBytes(StandardCharsets.UTF_8)
        );
    }

    public ExportedFile exportMcpJson(Long userId) {
        List<UserPluginSkill> rows = extensionMapper.selectList(
                new LambdaQueryWrapper<UserPluginSkill>()
                        .eq(UserPluginSkill::getUserId, userId)
                        .eq(UserPluginSkill::getItemType, "MCP")
                        .orderByAsc(UserPluginSkill::getId)
        );

        Map<String, Object> servers = new LinkedHashMap<>();
        for (UserPluginSkill row : rows) {
            Map<String, Object> cfg = readJson(row.getConfigJson());
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", row.getName());
            if (cfg.get("endpointUrl") instanceof String url && !url.isBlank()) {
                entry.put("url", url);
            }
            if (cfg.get("headers") instanceof Map<?, ?> headers && !headers.isEmpty()) {
                entry.put("headers", headers);
            }
            if (row.getDescription() != null && !row.getDescription().isBlank()) {
                entry.put("description", row.getDescription());
            }
            servers.put(row.getCode(), entry);
        }

        Map<String, Object> payload = Map.of("mcpServers", servers);
        try {
            byte[] jsonBytes = objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(payload)
                    .getBytes(StandardCharsets.UTF_8);
            return new ExportedFile("yuuev-mcp-servers.json", "application/json; charset=utf-8", jsonBytes);
        } catch (JsonProcessingException ex) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "导出 MCP 配置失败");
        }
    }

    private ParsedSkill parseZipSkillPackage(byte[] zipBytes, String archiveName) {
        Map<String, String> textEntries = new LinkedHashMap<>();
        int entryCount = 0;
        int totalReadBytes = 0;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ZIP_ENTRIES) {
                    throw new BizException(ErrorCode.BAD_REQUEST, "压缩包内文件数超过上限（最多 80 项）");
                }
                if (entry.isDirectory()) {
                    continue;
                }
                String normalizedPath = normalizeZipPath(entry.getName());
                if (normalizedPath == null) {
                    continue;
                }
                if (!isSupportedTextEntry(normalizedPath)) {
                    continue;
                }

                byte[] contentBytes = readBounded(zis, MAX_ZIP_TEXT_BYTES - totalReadBytes);
                totalReadBytes += contentBytes.length;
                if (totalReadBytes > MAX_ZIP_TEXT_BYTES) {
                    throw new BizException(ErrorCode.BAD_REQUEST, "压缩包文本总大小超过 512 KB 限制");
                }
                String content = stripBom(new String(contentBytes, StandardCharsets.UTF_8)).trim();
                if (!content.isEmpty()) {
                    textEntries.put(normalizedPath, content);
                }
            }
        } catch (BizException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST, "无法解压 ZIP 文件，请确认压缩包完整有效");
        }

        if (textEntries.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "压缩包中未找到 SKILL.md 或 Markdown 技能文件");
        }

        // Locate primary SKILL.md (prefer exact skill.md at shallowest path, else first .md)
        String primaryKey = textEntries.keySet().stream()
                .filter(p -> fileNameOf(p).equalsIgnoreCase("skill.md"))
                .min(Comparator.comparingInt(this::pathDepth).thenComparing(String::length))
                .orElseGet(() -> textEntries.keySet().stream()
                        .filter(p -> p.toLowerCase(Locale.ROOT).endsWith(".md")
                                || p.toLowerCase(Locale.ROOT).endsWith(".markdown"))
                        .min(Comparator.comparingInt(this::pathDepth).thenComparing(String::length))
                        .orElse(textEntries.keySet().iterator().next()));

        String primaryDir = parentDirOf(primaryKey);
        List<ReferenceDoc> refs = new ArrayList<>();
        List<String> otherKeys = textEntries.keySet().stream()
                .filter(k -> !k.equals(primaryKey))
                .sorted()
                .toList();

        for (String key : otherKeys) {
            if (refs.size() >= MAX_REFERENCE_FILES) {
                break;
            }
            String relPath = key;
            if (!primaryDir.isEmpty() && key.startsWith(primaryDir + "/")) {
                relPath = key.substring(primaryDir.length() + 1);
            }
            refs.add(new ReferenceDoc(relPath, textEntries.get(key)));
        }

        String fallbackName = !primaryDir.isEmpty() ? fileNameOf(primaryDir) : stripExtension(archiveName);
        return parseMarkdownSkill(textEntries.get(primaryKey), fallbackName + ".md", refs);
    }

    private ParsedSkill parseMarkdownSkill(String rawContent, String fileName, List<ReferenceDoc> references) {
        String cleaned = stripBom(rawContent == null ? "" : rawContent).trim();
        if (cleaned.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "SKILL.md 内容不能为空");
        }

        Map<String, String> frontmatter = new LinkedHashMap<>();
        String body = cleaned;
        if (cleaned.startsWith("---")) {
            int endIdx = findFrontmatterEnd(cleaned);
            if (endIdx > 0) {
                String fmBlock = cleaned.substring(3, endIdx).trim();
                for (String line : fmBlock.split("\\R")) {
                    int colon = line.indexOf(':');
                    if (colon > 0) {
                        String key = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                        String val = unquoteYamlValue(line.substring(colon + 1).trim());
                        if (!key.isEmpty() && !val.isEmpty()) {
                            frontmatter.put(key, val);
                        }
                    }
                }
                body = cleaned.substring(endIdx + 3).trim();
                if (body.startsWith("-")) {
                    body = body.replaceFirst("^-+\\R?", "").trim();
                }
            }
        }

        if (body.isEmpty()) {
            body = cleaned;
        }

        String name = frontmatter.getOrDefault("name", "");
        if (name.isBlank()) {
            name = extractFirstHeading(body);
        }
        if (name.isBlank()) {
            name = stripExtension(fileName);
        }
        if (name.length() > 120) {
            name = name.substring(0, 120);
        }

        String rawCode = frontmatter.getOrDefault("code", "");
        String code = normalizeCode(rawCode.isBlank() ? name : rawCode, "skill");

        String description = frontmatter.getOrDefault("description", "");
        if (description.isBlank()) {
            description = extractBriefDescription(body);
        }
        if (description.length() > 250) {
            description = description.substring(0, 250);
        }

        List<String> notes = new ArrayList<>();
        List<String> includedRefPaths = new ArrayList<>();
        StringBuilder fullMd = new StringBuilder(body);

        if (!references.isEmpty()) {
            fullMd.append("\n\n").append(REF_SECTION_HEADER);
            for (ReferenceDoc ref : references) {
                String block = "\n\n<!-- yuuev-ref: " + ref.path() + " -->\n### " + ref.path() + "\n\n" + ref.content();
                if (fullMd.length() + block.length() > MAX_SKILL_MARKDOWN_CHARS) {
                    notes.add("部分附带参考资料超出长度限制已自动截断");
                    break;
                }
                fullMd.append(block);
                includedRefPaths.add(ref.path());
            }
            if (!includedRefPaths.isEmpty()) {
                notes.add("已解析并合并 " + includedRefPaths.size() + " 篇附带参考资料：" + String.join("、", includedRefPaths));
            }
        }

        String finalMarkdown = fullMd.toString();
        if (finalMarkdown.length() > MAX_SKILL_MARKDOWN_CHARS) {
            finalMarkdown = finalMarkdown.substring(0, MAX_SKILL_MARKDOWN_CHARS);
            notes.add("技能正文超过 40,000 字符已自动截断");
        }

        return new ParsedSkill(code, name, description, finalMarkdown, includedRefPaths, notes);
    }

    private byte[] buildSkillZip(UserPluginSkill row, String safeCode, String body) {
        String mainBody = body;
        List<ReferenceDoc> extractedRefs = new ArrayList<>();

        int sectionIdx = body.indexOf(REF_SECTION_HEADER);
        if (sectionIdx >= 0) {
            String refPart = body.substring(sectionIdx + REF_SECTION_HEADER.length()).trim();
            Matcher matcher = REF_MARKER_PATTERN.matcher(refPart);
            List<int[]> matches = new ArrayList<>();
            List<String> paths = new ArrayList<>();
            while (matcher.find()) {
                matches.add(new int[]{matcher.start(), matcher.end()});
                paths.add(matcher.group(1).trim());
            }
            if (!matches.isEmpty()) {
                mainBody = body.substring(0, sectionIdx).trim();
                for (int i = 0; i < matches.size(); i++) {
                    int start = matches.get(i)[1];
                    int end = (i + 1 < matches.size()) ? matches.get(i + 1)[0] : refPart.length();
                    String chunk = refPart.substring(start, end).trim();
                    String headingPrefix = "### " + paths.get(i);
                    if (chunk.startsWith(headingPrefix)) {
                        chunk = chunk.substring(headingPrefix.length()).trim();
                    }
                    extractedRefs.add(new ReferenceDoc(paths.get(i), chunk));
                }
            }
        }

        String skillMd = buildFrontmatter(row) + "\n" + mainBody + "\n";

        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry(safeCode + "/SKILL.md"));
            zos.write(skillMd.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            for (ReferenceDoc ref : extractedRefs) {
                String safeRefPath = normalizeZipPath(ref.path());
                if (safeRefPath == null || safeRefPath.equalsIgnoreCase("skill.md")) {
                    continue;
                }
                zos.putNextEntry(new ZipEntry(safeCode + "/" + safeRefPath));
                zos.write((ref.content() + "\n").getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            zos.finish();
            return baos.toByteArray();
        } catch (IOException ex) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "打包导出技能 ZIP 失败");
        }
    }

    private String buildFrontmatter(UserPluginSkill row) {
        StringBuilder sb = new StringBuilder("---\n");
        sb.append("name: ").append(escapeYamlScalar(row.getName())).append("\n");
        sb.append("code: ").append(escapeYamlScalar(row.getCode())).append("\n");
        if (row.getDescription() != null && !row.getDescription().isBlank()) {
            sb.append("description: ").append(escapeYamlScalar(row.getDescription())).append("\n");
        }
        sb.append("---\n");
        return sb.toString();
    }

    private List<McpCandidate> extractMcpCandidates(JsonNode root) {
        List<McpCandidate> out = new ArrayList<>();
        if (root == null || root.isNull()) {
            return out;
        }

        if (root.isArray()) {
            for (JsonNode node : root) {
                if (node.isObject()) {
                    out.add(parseMcpObject(null, node));
                }
            }
            return out;
        }

        if (!root.isObject()) {
            return out;
        }

        JsonNode mapNode = root.has("mcpServers") && root.get("mcpServers").isObject()
                ? root.get("mcpServers")
                : (root.has("servers") && root.get("servers").isObject() ? root.get("servers") : null);

        if (mapNode != null) {
            Iterator<Map.Entry<String, JsonNode>> fields = mapNode.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (entry.getValue() != null && entry.getValue().isObject()) {
                    out.add(parseMcpObject(entry.getKey(), entry.getValue()));
                }
            }
            return out;
        }

        // Single server object fallback
        if (hasAnyUrlField(root) || root.has("command")) {
            out.add(parseMcpObject(null, root));
        }
        return out;
    }

    private McpCandidate parseMcpObject(String mapKey, JsonNode node) {
        String rawName = textOf(node, "name");
        String rawCode = textOf(node, "code");
        String name = !rawName.isBlank() ? rawName : (mapKey != null && !mapKey.isBlank() ? mapKey : "自定义 MCP");
        String codeSeed = !rawCode.isBlank() ? rawCode : (mapKey != null && !mapKey.isBlank() ? mapKey : name);
        String code = normalizeCode(codeSeed, "mcp");

        String url = firstNonBlank(
                textOf(node, "url"),
                textOf(node, "endpointUrl"),
                textOf(node, "endpoint_url"),
                textOf(node, "serverUrl"),
                textOf(node, "httpUrl"),
                textOf(node, "sseUrl")
        );
        String command = textOf(node, "command");
        String description = textOf(node, "description");
        if (description.length() > 250) {
            description = description.substring(0, 250);
        }

        Map<String, String> headers = new LinkedHashMap<>();
        JsonNode headersNode = node.get("headers");
        if (headersNode != null && headersNode.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = headersNode.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> h = it.next();
                if (h.getKey() != null && !h.getKey().isBlank() && h.getValue() != null && !h.getValue().isNull()) {
                    headers.put(h.getKey().trim(), h.getValue().asText());
                }
            }
        }

        return new McpCandidate(code, name, description, url, command, headers);
    }

    private boolean hasAnyUrlField(JsonNode node) {
        return node.has("url") || node.has("endpointUrl") || node.has("endpoint_url")
                || node.has("serverUrl") || node.has("httpUrl") || node.has("sseUrl");
    }

    private String textOf(JsonNode node, String field) {
        JsonNode val = node.get(field);
        return (val != null && val.isValueNode() && !val.isNull()) ? val.asText().trim() : "";
    }

    private String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    private String normalizeZipPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return null;
        }
        String unified = rawPath.replace('\\', '/').replaceAll("^/+", "");
        if (unified.contains("..") || unified.startsWith("__MACOSX/") || unified.contains("/__MACOSX/")) {
            return null;
        }
        String fileName = fileNameOf(unified);
        if (fileName.isEmpty() || fileName.startsWith(".") || ".DS_Store".equalsIgnoreCase(fileName)) {
            return null;
        }
        return unified;
    }

    private boolean isSupportedTextEntry(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".md") || lower.endsWith(".markdown") || lower.endsWith(".txt");
    }

    private byte[] readBounded(ZipInputStream zis, int remainingBudget) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int read;
        int total = 0;
        while ((read = zis.read(buf)) != -1) {
            total += read;
            if (total > remainingBudget + 1) {
                throw new BizException(ErrorCode.BAD_REQUEST, "压缩包文本总大小超过 512 KB 限制");
            }
            out.write(buf, 0, read);
        }
        return out.toByteArray();
    }

    private int findFrontmatterEnd(String text) {
        String[] lines = text.split("\\R", -1);
        if (lines.length < 3 || !"---".equals(lines[0].trim())) {
            return -1;
        }
        int offset = lines[0].length() + 1;
        for (int i = 1; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if ("---".equals(trimmed)) {
                return text.indexOf(lines[i], Math.max(0, offset - 2));
            }
            offset += lines[i].length() + 1;
        }
        return -1;
    }

    private String unquoteYamlValue(String raw) {
        if (raw.length() >= 2 && ((raw.startsWith("\"") && raw.endsWith("\""))
                || (raw.startsWith("'") && raw.endsWith("'")))) {
            return raw.substring(1, raw.length() - 1).trim();
        }
        return raw;
    }

    private String escapeYamlScalar(String value) {
        String v = value == null ? "" : value.replace("\r", " ").replace("\n", " ").trim();
        if (v.contains(":") || v.contains("#") || v.contains("\"") || v.startsWith("-")) {
            return "\"" + v.replace("\"", "\\\"") + "\"";
        }
        return v;
    }

    private String extractFirstHeading(String markdown) {
        for (String line : markdown.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) {
                String title = trimmed.replaceFirst("^#+\\s*", "").trim();
                title = title.replaceFirst("(?i)^skill\\s*[:：]\\s*", "").trim();
                if (!title.isEmpty()) {
                    return title;
                }
            }
        }
        return "";
    }

    private String extractBriefDescription(String markdown) {
        for (String line : markdown.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("```") || trimmed.startsWith("---")) {
                continue;
            }
            String cleaned = trimmed.replaceFirst("^[-*+]\\s+", "").trim();
            if (!cleaned.isEmpty()) {
                return cleaned;
            }
        }
        return "";
    }

    private String stripBom(String text) {
        if (text != null && !text.isEmpty() && text.charAt(0) == '\uFEFF') {
            return text.substring(1);
        }
        return text;
    }

    private String stripExtension(String filename) {
        String base = fileNameOf(filename.replace('\\', '/'));
        int dot = base.lastIndexOf('.');
        return dot > 0 ? base.substring(0, dot) : base;
    }

    private String fileNameOf(String path) {
        int idx = path.lastIndexOf('/');
        return idx >= 0 ? path.substring(idx + 1) : path;
    }

    private String parentDirOf(String path) {
        int idx = path.lastIndexOf('/');
        return idx > 0 ? path.substring(0, idx) : "";
    }

    private int pathDepth(String path) {
        int depth = 0;
        for (int i = 0; i < path.length(); i++) {
            if (path.charAt(i) == '/') {
                depth++;
            }
        }
        return depth;
    }

    private String normalizeCode(String seed, String fallbackPrefix) {
        String slug = (seed == null ? "" : seed).trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_-]+", "_")
                .replaceAll("^_+|_+$", "");
        if (slug.isBlank()) {
            slug = fallbackPrefix + "_" + UUID.randomUUID().toString().substring(0, 6);
        }
        return slug.length() > 64 ? slug.substring(0, 64) : slug;
    }

    private String sanitizeFileSlug(String code) {
        String slug = normalizeCode(code, "skill");
        return slug.replaceAll("[^a-z0-9_-]", "_");
    }

    private String writeJson(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map);
        } catch (JsonProcessingException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST, "JSON 序列化失败");
        }
    }

    private Map<String, Object> readJson(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException ex) {
            return Map.of();
        }
    }

    private ExtensionVO toVO(UserPluginSkill row) {
        return ExtensionVO.builder()
                .id(row.getId())
                .itemType(row.getItemType())
                .code(row.getCode())
                .name(row.getName())
                .description(row.getDescription())
                .enabled(Integer.valueOf(1).equals(row.getEnabled()))
                .builtin(Integer.valueOf(1).equals(row.getIsBuiltin()))
                .config(readJson(row.getConfigJson()))
                .skillMarkdown(row.getSkillMarkdown())
                .createdAt(row.getCreatedAt())
                .updatedAt(row.getUpdatedAt())
                .build();
    }

    public record ExportedFile(String filename, String contentType, byte[] bytes) {
    }

    private record ReferenceDoc(String path, String content) {
    }

    private record ParsedSkill(
            String code,
            String name,
            String description,
            String fullMarkdown,
            List<String> referencePaths,
            List<String> notes
    ) {
    }

    private record McpCandidate(
            String code,
            String name,
            String description,
            String endpointUrl,
            String stdioCommand,
            Map<String, String> headers
    ) {
    }
}
