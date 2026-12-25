package com.yuuev.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.common.BizException;
import com.yuuev.dto.ImportMcpRequest;
import com.yuuev.entity.UserPluginSkill;
import com.yuuev.mapper.UserPluginSkillMapper;
import com.yuuev.vo.ExtensionImportResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExtensionPackageServiceTest {

    private UserPluginSkillMapper extensionMapper;
    private BuiltinExtensionService builtinExtensionService;
    private ExtensionPackageService packageService;

    @BeforeEach
    void setUp() {
        extensionMapper = mock(UserPluginSkillMapper.class);
        builtinExtensionService = mock(BuiltinExtensionService.class);
        packageService = new ExtensionPackageService(
                extensionMapper,
                builtinExtensionService,
                new ObjectMapper()
        );
    }

    @Test
    void importsZipSkillWithFrontmatterAndReferencesThenRoundTripExportsZip() throws Exception {
        byte[] zipBytes = buildZip(Map.of(
                "code-review/SKILL.md", """
                        ---
                        name: 代码审查专家
                        code: code_reviewer
                        description: 逐行检查安全、边界与性能隐患
                        ---
                        # Skill: 代码审查专家
                        - 优先排查注入、越权与空指针问题
                        """,
                "code-review/references/checklist.md", "## 安全核对表\n- SQL 必须参数化",
                "__MACOSX/code-review/._SKILL.md", "junk"
        ));

        when(extensionMapper.selectOne(any())).thenReturn(null);
        final UserPluginSkill[] inserted = new UserPluginSkill[1];
        when(extensionMapper.insert(any(UserPluginSkill.class))).thenAnswer(inv -> {
            UserPluginSkill row = inv.getArgument(0, UserPluginSkill.class);
            row.setId(88L);
            inserted[0] = row;
            return 1;
        });

        MockMultipartFile upload = new MockMultipartFile(
                "file",
                "code-review.zip",
                "application/zip",
                zipBytes
        );

        ExtensionImportResultVO result = packageService.importSkillPackage(10L, upload, false);
        assertThat(result.getImported()).hasSize(1);
        assertThat(result.getImported().get(0).getCode()).isEqualTo("code_reviewer");
        assertThat(result.getImported().get(0).getName()).isEqualTo("代码审查专家");
        assertThat(result.getImported().get(0).getSkillMarkdown()).contains("## 附带参考资料");
        assertThat(result.getImported().get(0).getSkillMarkdown()).contains("references/checklist.md");
        assertThat(result.getImported().get(0).getConfig()).containsEntry("referenceCount", 1);
        assertThat(result.getNotes()).anyMatch(n -> n.contains("1 篇附带参考资料"));

        // Verify ZIP round-trip export extracts SKILL.md and references/checklist.md cleanly
        when(extensionMapper.selectById(88L)).thenReturn(inserted[0]);
        ExtensionPackageService.ExportedFile exportedZip = packageService.exportSkill(10L, 88L, "zip");
        assertThat(exportedZip.filename()).isEqualTo("code_reviewer-skill.zip");

        Map<String, String> exportedEntries = readZip(exportedZip.bytes());
        assertThat(exportedEntries).containsKeys(
                "code_reviewer/SKILL.md",
                "code_reviewer/references/checklist.md"
        );
        assertThat(exportedEntries.get("code_reviewer/SKILL.md")).contains("name: 代码审查专家");
        assertThat(exportedEntries.get("code_reviewer/references/checklist.md")).contains("SQL 必须参数化");
    }

    @Test
    void importsMcpServersJsonAndGracefullySkipsLocalStdioCommand() {
        String json = """
                {
                  "mcpServers": {
                    "context7": {
                      "url": "https://mcp.context7.com/mcp",
                      "description": "实时开发文档检索"
                    },
                    "filesystem": {
                      "command": "npx",
                      "args": ["-y", "@modelcontextprotocol/server-filesystem", "/tmp"]
                    }
                  }
                }
                """;
        when(extensionMapper.selectOne(any())).thenReturn(null);
        when(extensionMapper.insert(any(UserPluginSkill.class))).thenAnswer(inv -> {
            UserPluginSkill row = inv.getArgument(0, UserPluginSkill.class);
            row.setId(91L);
            return 1;
        });

        ImportMcpRequest req = new ImportMcpRequest();
        req.setJson(json);
        req.setOverwrite(false);

        ExtensionImportResultVO result = packageService.importMcpJson(12L, req);
        assertThat(result.getImported()).hasSize(1);
        assertThat(result.getImported().get(0).getCode()).isEqualTo("context7");
        assertThat(result.getImported().get(0).getConfig()).containsEntry("endpointUrl", "https://mcp.context7.com/mcp");

        assertThat(result.getSkipped()).hasSize(1);
        assertThat(result.getSkipped().get(0).getCode()).isEqualTo("filesystem");
        assertThat(result.getSkipped().get(0).getReason()).contains("stdio").contains("npx");
    }

    @Test
    void rejectsDuplicateSkillImportWhenOverwriteIsFalse() {
        UserPluginSkill existing = new UserPluginSkill();
        existing.setId(5L);
        existing.setUserId(10L);
        existing.setItemType("SKILL");
        existing.setCode("my_skill");
        when(extensionMapper.selectOne(any())).thenReturn(existing);

        MockMultipartFile mdFile = new MockMultipartFile(
                "file",
                "my_skill.md",
                "text/markdown",
                "---\ncode: my_skill\nname: 测试\n---\n# Body".getBytes(StandardCharsets.UTF_8)
        );

        assertThatThrownBy(() -> packageService.importSkillPackage(10L, mdFile, false))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("覆盖同名已有项");
    }

    private byte[] buildZip(Map<String, String> files) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> entry : files.entrySet()) {
                zos.putNextEntry(new ZipEntry(entry.getKey()));
                zos.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    private Map<String, String> readZip(byte[] bytes) throws Exception {
        Map<String, String> out = new HashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!entry.isDirectory()) {
                    out.put(entry.getName(), new String(zis.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return out;
    }
}
