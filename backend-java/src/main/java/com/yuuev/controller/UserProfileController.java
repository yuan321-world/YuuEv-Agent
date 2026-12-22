package com.yuuev.controller;

import com.yuuev.common.Result;
import com.yuuev.dto.UpdateProfileRequest;
import com.yuuev.security.AuthUserPrincipal;
import com.yuuev.service.UserProfileService;
import com.yuuev.vo.UserProfileVO;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/profile")
public class UserProfileController {

    private final UserProfileService userProfileService;

    public UserProfileController(UserProfileService userProfileService) {
        this.userProfileService = userProfileService;
    }

    @GetMapping
    public Result<UserProfileVO> getProfile(@AuthenticationPrincipal AuthUserPrincipal principal) {
        return Result.ok(userProfileService.getProfile(principal.userId()));
    }

    @PutMapping
    public Result<UserProfileVO> updateProfile(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody UpdateProfileRequest request
    ) {
        return Result.ok(userProfileService.updateProfile(principal.userId(), request));
    }
}
