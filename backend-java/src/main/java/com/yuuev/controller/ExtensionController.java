package com.yuuev.controller;

import com.yuuev.common.Result;
import com.yuuev.dto.ImportMcpRequest;
import com.yuuev.dto.ProbeMcpRequest;
import com.yuuev.dto.SaveExtensionRequest;
import com.yuuev.dto.ToggleExtensionRequest;
import com.yuuev.security.AuthUserPrincipal;
import com.yuuev.service.ExtensionPackageService;
import com.yuuev.service.ExtensionService;
import com.yuuev.vo.ExtensionImportResultVO;
import com.yuuev.vo.ExtensionVO;
import com.yuuev.vo.McpProbeVO;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/extensions")
public class ExtensionController {

    private final ExtensionService extensionService;
    private final ExtensionPackageService extensionPackageService;

    public ExtensionController(
            ExtensionService extensionService,
            ExtensionPackageService extensionPackageService
    ) {
        this.extensionService = extensionService;
        this.extensionPackageService = extensionPackageService;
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

    @PostMapping(value = "/import/skill", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<ExtensionImportResultVO> importSkill(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @RequestParam("file") MultipartFile file,
            @RequestParam(name = "overwrite", defaultValue = "false") boolean overwrite
    ) {
        return Result.ok(extensionPackageService.importSkillPackage(principal.userId(), file, overwrite));
    }

    @PostMapping("/import/mcp")
    public Result<ExtensionImportResultVO> importMcp(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody ImportMcpRequest request
    ) {
        return Result.ok(extensionPackageService.importMcpJson(principal.userId(), request));
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> exportSkill(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id,
            @RequestParam(name = "format", defaultValue = "md") String format
    ) {
        ExtensionPackageService.ExportedFile exported =
                extensionPackageService.exportSkill(principal.userId(), id, format);
        return buildDownloadResponse(exported);
    }

    @GetMapping("/export/mcp")
    public ResponseEntity<byte[]> exportMcp(
            @AuthenticationPrincipal AuthUserPrincipal principal
    ) {
        ExtensionPackageService.ExportedFile exported =
                extensionPackageService.exportMcpJson(principal.userId());
        return buildDownloadResponse(exported);
    }

    private ResponseEntity<byte[]> buildDownloadResponse(ExtensionPackageService.ExportedFile exported) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(exported.contentType()));
        headers.setContentDisposition(
                ContentDisposition.attachment()
                        .filename(exported.filename(), StandardCharsets.UTF_8)
                        .build()
        );
        return ResponseEntity.ok().headers(headers).body(exported.bytes());
    }
}
