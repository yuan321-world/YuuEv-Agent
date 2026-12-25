package com.yuuev.controller;

import com.yuuev.common.Result;
import com.yuuev.dto.ProbeMcpRequest;
import com.yuuev.dto.SaveExtensionRequest;
import com.yuuev.dto.ToggleExtensionRequest;
import com.yuuev.security.AuthUserPrincipal;
import com.yuuev.service.ExtensionService;
import com.yuuev.vo.ExtensionVO;
import com.yuuev.vo.McpProbeVO;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/extensions")
public class ExtensionController {

    private final ExtensionService extensionService;

    public ExtensionController(ExtensionService extensionService) {
        this.extensionService = extensionService;
    }

    @GetMapping
    public Result<List<ExtensionVO>> listExtensions(
            @AuthenticationPrincipal AuthUserPrincipal principal
    ) {
        Long userId = (principal != null) ? principal.userId() : null;
        return Result.ok(extensionService.listExtensions(userId));
    }

    @PatchMapping("/{id}/toggle")
    public Result<ExtensionVO> toggleExtension(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id,
            @RequestBody(required = false) ToggleExtensionRequest request
    ) {
        Boolean target = (request != null) ? request.getEnabled() : null;
        return Result.ok(extensionService.toggleExtension(principal.userId(), id, target));
    }

    @PostMapping
    public Result<ExtensionVO> createExtension(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody SaveExtensionRequest request
    ) {
        return Result.ok(extensionService.createExtension(principal.userId(), request));
    }

    @PutMapping("/{id}")
    public Result<ExtensionVO> updateExtension(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id,
            @Valid @RequestBody SaveExtensionRequest request
    ) {
        return Result.ok(extensionService.updateExtension(principal.userId(), id, request));
    }

    @DeleteMapping("/{id}")
    public Result<Void> deleteExtension(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id
    ) {
        extensionService.deleteExtension(principal.userId(), id);
        return Result.ok();
    }

    @PostMapping("/mcp/probe")
    public Result<McpProbeVO> probeMcp(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody ProbeMcpRequest request
    ) {
        return Result.ok(extensionService.probeMcpEndpoint(request));
    }
}
