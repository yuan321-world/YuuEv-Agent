package com.yuuev.controller;

import com.yuuev.common.Result;
import com.yuuev.dto.PetChatRequest;
import com.yuuev.security.AuthUserPrincipal;
import com.yuuev.service.PetChatService;
import com.yuuev.vo.PetChatVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/pet")
public class PetController {

    private final PetChatService petChatService;

    public PetController(PetChatService petChatService) {
        this.petChatService = petChatService;
    }

    @PostMapping("/chat")
    public Result<PetChatVO> chat(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody PetChatRequest request,
            HttpServletRequest httpRequest
    ) {
        Long userId = (principal != null) ? principal.userId() : null;
        String clientIp = extractClientIp(httpRequest);
        return Result.ok(petChatService.chat(userId, clientIp, request));
    }

    private String extractClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
