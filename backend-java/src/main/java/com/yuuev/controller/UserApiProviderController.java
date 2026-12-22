package com.yuuev.controller;

import com.yuuev.common.Result;
import com.yuuev.dto.DiscoverModelsRequest;
import com.yuuev.dto.SaveApiProviderRequest;
import com.yuuev.security.AuthUserPrincipal;
import com.yuuev.service.FreeDefaultProviderService;
import com.yuuev.service.UserApiProviderService;
import com.yuuev.vo.ApiProviderVO;
import com.yuuev.vo.DefaultFreeProviderVO;
import com.yuuev.vo.DiscoverModelsVO;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/user/api-providers")
public class UserApiProviderController {

    private final UserApiProviderService apiProviderService;
    private final FreeDefaultProviderService freeDefaultProviderService;

    public UserApiProviderController(
            UserApiProviderService apiProviderService,
            FreeDefaultProviderService freeDefaultProviderService
    ) {
        this.apiProviderService = apiProviderService;
        this.freeDefaultProviderService = freeDefaultProviderService;
    }

    @GetMapping("/defaults")
    public Result<List<DefaultFreeProviderVO>> listDefaultFreeProviders() {
        return Result.ok(freeDefaultProviderService.listAvailableDefaults());
    }

    @GetMapping
    public Result<List<ApiProviderVO>> listProviders(
            @AuthenticationPrincipal AuthUserPrincipal principal
    ) {
        return Result.ok(apiProviderService.listForUser(principal.userId()));
    }

    @PostMapping
    public Result<ApiProviderVO> saveProvider(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody SaveApiProviderRequest request
    ) {
        return Result.ok(apiProviderService.saveProvider(principal.userId(), request));
    }

    @PutMapping("/{id}/activate")
    public Result<ApiProviderVO> activateProvider(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id
    ) {
        return Result.ok(apiProviderService.activateProvider(principal.userId(), id));
    }

    @DeleteMapping("/{id}")
    public Result<Void> deleteProvider(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id
    ) {
        apiProviderService.deleteProvider(principal.userId(), id);
        return Result.ok();
    }

    @PostMapping("/discover-models")
    public Result<DiscoverModelsVO> discoverModels(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody DiscoverModelsRequest request
    ) {
        Long userId = (principal != null) ? principal.userId() : null;
        return Result.ok(apiProviderService.discoverModels(userId, request));
    }
}
