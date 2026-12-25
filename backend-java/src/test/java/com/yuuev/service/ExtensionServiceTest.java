package com.yuuev.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.SaveExtensionRequest;
import com.yuuev.entity.UserPluginSkill;
import com.yuuev.mapper.UserPluginSkillMapper;
import com.yuuev.vo.ExtensionVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ExtensionServiceTest {

    private UserPluginSkillMapper extensionMapper;
    private BuiltinExtensionService builtinExtensionService;
    private PythonEngineClient pythonEngineClient;
    private ExtensionService extensionService;

    @BeforeEach
    void setUp() {
        extensionMapper = mock(UserPluginSkillMapper.class);
        builtinExtensionService = new BuiltinExtensionService(extensionMapper);
        pythonEngineClient = mock(PythonEngineClient.class);
        extensionService = new ExtensionService(
                extensionMapper,
                builtinExtensionService,
                pythonEngineClient,
                new ObjectMapper()
        );
    }

    @Test
    void guestListReturnsElevenBuiltinsWithoutTouchingDatabase() {
        List<ExtensionVO> catalog = extensionService.listExtensions(null);
        assertThat(catalog).hasSize(11);
        assertThat(catalog.stream().filter(e -> "PLUGIN".equals(e.getItemType())).count()).isEqualTo(8);
        assertThat(catalog.stream().filter(e -> "SKILL".equals(e.getItemType())).count()).isEqualTo(3);
        verifyNoInteractions(extensionMapper);
    }

    @Test
    void createsCustomSkillAndRejectsDeletingBuiltin() {
        when(extensionMapper.selectCount(any())).thenReturn(0L);
        when(extensionMapper.insert(any(UserPluginSkill.class))).thenAnswer(inv -> {
            UserPluginSkill row = inv.getArgument(0, UserPluginSkill.class);
            row.setId(55L);
            return 1;
        });

        SaveExtensionRequest req = new SaveExtensionRequest();
        req.setItemType("SKILL");
        req.setCode("paper_reviewer");
        req.setName("论文审稿助手");
        req.setDescription("按顶会审稿标准逐段点评");
        req.setSkillMarkdown("# Skill: 论文审稿\n- 指出创新点与实验漏洞");

        ExtensionVO created = extensionService.createExtension(10L, req);
        assertThat(created.getId()).isEqualTo(55L);
        assertThat(created.getCode()).isEqualTo("paper_reviewer");
        assertThat(created.isBuiltin()).isFalse();
        assertThat(created.isEnabled()).isTrue();

        // Deleting builtin item must be rejected
        UserPluginSkill builtin = new UserPluginSkill();
        builtin.setId(1L);
        builtin.setUserId(10L);
        builtin.setIsBuiltin(1);
        when(extensionMapper.selectById(1L)).thenReturn(builtin);

        assertThatThrownBy(() -> extensionService.deleteExtension(10L, 1L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);

        // Other user cannot toggle
        assertThatThrownBy(() -> extensionService.toggleExtension(99L, 1L, false))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        // Owner toggles cleanly
        ExtensionVO toggled = extensionService.toggleExtension(10L, 1L, false);
        assertThat(toggled.isEnabled()).isFalse();
        verify(extensionMapper).updateById(builtin);
    }

    @Test
    void mcpCreationValidatesEndpointUrl() {
        SaveExtensionRequest bad = new SaveExtensionRequest();
        bad.setItemType("MCP");
        bad.setName("Bad MCP");
        bad.setConfig(Map.of("endpointUrl", "ftp://invalid.local"));

        assertThatThrownBy(() -> extensionService.createExtension(10L, bad))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
    }
}
