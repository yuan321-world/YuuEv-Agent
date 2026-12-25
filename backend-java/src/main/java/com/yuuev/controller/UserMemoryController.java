package com.yuuev.controller;

import com.yuuev.common.Result;
import com.yuuev.dto.CreateMemoryRequest;
import com.yuuev.dto.UpdateMemoryRequest;
import com.yuuev.security.AuthUserPrincipal;
import com.yuuev.service.UserMemoryService;
import com.yuuev.vo.UserMemoryVO;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/user/memories")
public class UserMemoryController {

    private final UserMemoryService userMemoryService;

    public UserMemoryController(UserMemoryService userMemoryService) {
        this.userMemoryService = userMemoryService;
    }

    @GetMapping
    public Result<List<UserMemoryVO>> listMemories(
            @AuthenticationPrincipal AuthUserPrincipal principal
    ) {
        return Result.ok(userMemoryService.listMemories(principal.userId()));
    }

    @PostMapping
    public Result<UserMemoryVO> createMemory(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody CreateMemoryRequest request
    ) {
        return Result.ok(userMemoryService.createMemory(principal.userId(), request));
    }

    @PatchMapping("/{id}")
    public Result<UserMemoryVO> updateMemory(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id,
            @Valid @RequestBody UpdateMemoryRequest request
    ) {
        return Result.ok(userMemoryService.updateMemory(principal.userId(), id, request));
    }

    @DeleteMapping("/{id}")
    public Result<Void> deleteMemory(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id
    ) {
        userMemoryService.deleteMemory(principal.userId(), id);
        return Result.ok();
    }

    @DeleteMapping
    public Result<Void> clearAllMemories(
            @AuthenticationPrincipal AuthUserPrincipal principal
    ) {
        userMemoryService.clearAllMemories(principal.userId());
        return Result.ok();
    }
}
