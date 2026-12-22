package com.yuuev.controller;

import com.yuuev.common.Result;
import com.yuuev.dto.CaptchaVerifyRequest;
import com.yuuev.dto.EmailCodeRequest;
import com.yuuev.dto.LoginRequest;
import com.yuuev.dto.RegisterRequest;
import com.yuuev.dto.ResetPasswordRequest;
import com.yuuev.service.AuthService;
import com.yuuev.service.CaptchaService;
import com.yuuev.service.EmailCodeService;
import com.yuuev.service.GithubOAuthService;
import com.yuuev.vo.AuthTokenVO;
import com.yuuev.vo.CaptchaInitVO;
import com.yuuev.vo.CaptchaVerifyVO;
import com.yuuev.vo.EmailCodeVO;
import com.yuuev.vo.GithubOAuthUrlVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final CaptchaService captchaService;
    private final EmailCodeService emailCodeService;
    private final AuthService authService;
    private final GithubOAuthService githubOAuthService;

    public AuthController(
            CaptchaService captchaService,
            EmailCodeService emailCodeService,
            AuthService authService,
            GithubOAuthService githubOAuthService
    ) {
        this.captchaService = captchaService;
        this.emailCodeService = emailCodeService;
        this.authService = authService;
        this.githubOAuthService = githubOAuthService;
    }

    @GetMapping("/captcha/init")
    public Result<CaptchaInitVO> initCaptcha() {
        return Result.ok(captchaService.initChallenge());
    }

    @PostMapping("/captcha/verify")
    public Result<CaptchaVerifyVO> verifyCaptcha(@Valid @RequestBody CaptchaVerifyRequest request) {
        return Result.ok(captchaService.verifyChallenge(request));
    }

    @PostMapping("/email-code")
    public Result<EmailCodeVO> sendEmailCode(@Valid @RequestBody EmailCodeRequest request) {
        return Result.ok(emailCodeService.sendEmailCode(request));
    }

    @PostMapping("/register")
    public Result<AuthTokenVO> register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletResponse response
    ) {
        return Result.ok(authService.register(request, response));
    }

    @PostMapping("/login")
    public Result<AuthTokenVO> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletResponse response
    ) {
        return Result.ok(authService.login(request, response));
    }

    @PostMapping("/refresh")
    public Result<AuthTokenVO> refresh(HttpServletRequest request, HttpServletResponse response) {
        return Result.ok(authService.refresh(request, response));
    }

    @PostMapping("/logout")
    public Result<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        authService.logout(request, response);
        return Result.ok();
    }

    @PostMapping("/reset-password")
    public Result<Void> resetPassword(
            @Valid @RequestBody ResetPasswordRequest request,
            HttpServletResponse response
    ) {
        authService.resetPassword(request, response);
        return Result.ok();
    }

    @GetMapping("/oauth/github/url")
    public Result<GithubOAuthUrlVO> githubAuthorizeUrl() {
        return Result.ok(githubOAuthService.buildAuthorizeUrl());
    }

    @GetMapping("/oauth/github/callback")
    public void githubCallback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            HttpServletResponse response
    ) throws IOException {
        String redirectUrl = githubOAuthService.handleCallback(code, state, response);
        response.sendRedirect(redirectUrl);
    }
}
