package com.yuuev.controller;

import com.yuuev.common.Result;
import com.yuuev.dto.ChatStreamRequest;
import com.yuuev.dto.CompressContextRequest;
import com.yuuev.dto.CreateSessionRequest;
import com.yuuev.dto.UpdateSessionRequest;
import com.yuuev.security.AuthUserPrincipal;
import com.yuuev.service.AudioTranscribeService;
import com.yuuev.service.ChatSessionService;
import com.yuuev.service.ChatStreamService;
import com.yuuev.service.ContextCompressionService;
import com.yuuev.vo.AudioTranscribeVO;
import com.yuuev.vo.ChatAttachmentVO;
import com.yuuev.vo.ChatMessageVO;
import com.yuuev.vo.ChatSessionVO;
import com.yuuev.vo.ContextCompressVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final ChatSessionService chatSessionService;
    private final ChatStreamService chatStreamService;
    private final ContextCompressionService contextCompressionService;
    private final AudioTranscribeService audioTranscribeService;

    public ChatController(
            ChatSessionService chatSessionService,
            ChatStreamService chatStreamService,
            ContextCompressionService contextCompressionService,
            AudioTranscribeService audioTranscribeService
    ) {
        this.chatSessionService = chatSessionService;
        this.chatStreamService = chatStreamService;
        this.contextCompressionService = contextCompressionService;
        this.audioTranscribeService = audioTranscribeService;
    }

    @GetMapping("/sessions")
    public Result<List<ChatSessionVO>> listSessions(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "archived", required = false, defaultValue = "false") Boolean archived
    ) {
        return Result.ok(chatSessionService.listSessions(principal.userId(), q, archived));
    }

    @PostMapping("/sessions")
    public Result<ChatSessionVO> createSession(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody(required = false) CreateSessionRequest request
    ) {
        return Result.ok(chatSessionService.createSession(principal.userId(), request));
    }

    @PatchMapping("/sessions/{id}")
    public Result<ChatSessionVO> updateSession(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id,
            @Valid @RequestBody UpdateSessionRequest request
    ) {
        return Result.ok(chatSessionService.updateSession(principal.userId(), id, request));
    }

    @DeleteMapping("/sessions/{id}")
    public Result<Void> deleteSession(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id
    ) {
        chatSessionService.deleteSession(principal.userId(), id);
        return Result.ok();
    }

    @GetMapping("/sessions/{id}/messages")
    public Result<List<ChatMessageVO>> listMessages(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id
    ) {
        return Result.ok(chatSessionService.listMessages(principal.userId(), id));
    }

    @PostMapping("/sessions/{id}/compress")
    public Result<ContextCompressVO> compressSession(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @PathVariable("id") Long id,
            @Valid @RequestBody(required = false) CompressContextRequest request
    ) {
        String focus = (request != null) ? request.getFocus() : null;
        return Result.ok(contextCompressionService.compressSessionForUser(principal.userId(), id, focus));
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<ChatAttachmentVO> uploadAttachment(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @RequestParam("file") MultipartFile file
    ) {
        return Result.ok(chatSessionService.uploadAttachment(principal.userId(), file));
    }

    @PostMapping(value = "/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<AudioTranscribeVO> transcribeAudio(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "language", required = false, defaultValue = "auto") String language,
            HttpServletRequest httpRequest
    ) {
        Long userId = (principal != null) ? principal.userId() : null;
        String clientIp = extractClientIp(httpRequest);
        return Result.ok(audioTranscribeService.transcribe(userId, clientIp, file, language));
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamChat(
            @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody ChatStreamRequest request,
            HttpServletRequest httpRequest
    ) {
        Long userId = (principal != null) ? principal.userId() : null;
        String clientIp = extractClientIp(httpRequest);
        return chatStreamService.startStream(userId, clientIp, request);
    }

    @PostMapping("/stop/{requestId}")
    public Result<Void> stopChat(@PathVariable("requestId") String requestId) {
        chatStreamService.stopStream(requestId);
        return Result.ok();
    }

    private String extractClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
