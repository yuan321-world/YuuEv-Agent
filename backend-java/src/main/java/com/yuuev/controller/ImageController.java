package com.yuuev.controller;

import com.yuuev.common.Result;
import com.yuuev.dto.GenerateImageRequest;
import com.yuuev.security.AuthUserPrincipal;
import com.yuuev.service.ImageService;
import com.yuuev.vo.GeneratedImageVO;
import com.yuuev.vo.ImageModelOptionVO;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;

@RestController
@RequestMapping("/api/images")
public class ImageController {

    private final ImageService imageService;

    public ImageController(ImageService imageService) {
        this.imageService = imageService;
    }

    @GetMapping("/models")
    public Result<List<ImageModelOptionVO>> listImageModels(
            @AuthenticationPrincipal AuthUserPrincipal principal
    ) {
        return Result.ok(imageService.listAvailableImageModels(principal.userId()));
    }

    @PostMapping("/generate")
    public Result<GeneratedImageVO> generateImage(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody GenerateImageRequest request
    ) {
        return Result.ok(imageService.generateAndSave(principal.userId(), request));
    }

    @GetMapping
    public Result<List<GeneratedImageVO>> listImages(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @RequestParam(value = "limit", defaultValue = "60") int limit
    ) {
        return Result.ok(imageService.listImages(principal.userId(), limit));
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> getImageFile(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id,
            @RequestParam(value = "uid", required = false) Long uid,
            @RequestParam(value = "exp", required = false) Long exp,
            @RequestParam(value = "sig", required = false) String sig
    ) {
        Long authUid = (principal != null) ? principal.userId() : null;
        ImageService.LoadedImageFile file = imageService.loadAuthorizedImageFile(authUid, id, uid, exp, sig);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.mimeType()))
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + file.filename() + "\"")
                .body(file.bytes());
    }

    @DeleteMapping("/{id}")
    public Result<Void> deleteImage(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id
    ) {
        imageService.deleteImage(principal.userId(), id);
        return Result.ok();
    }
}
