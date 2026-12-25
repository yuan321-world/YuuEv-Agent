package com.yuuev.controller;

import com.yuuev.common.Result;
import com.yuuev.security.AuthUserPrincipal;
import com.yuuev.service.UserUsageService;
import com.yuuev.vo.UsageStatsVO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/usage")
public class UserUsageController {

    private final UserUsageService userUsageService;

    public UserUsageController(UserUsageService userUsageService) {
        this.userUsageService = userUsageService;
    }

    @GetMapping
    public Result<UsageStatsVO> getUsage(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @RequestParam(name = "days", defaultValue = "7") Integer days
    ) {
        return Result.ok(userUsageService.getUsageStats(principal.userId(), days));
    }
}
