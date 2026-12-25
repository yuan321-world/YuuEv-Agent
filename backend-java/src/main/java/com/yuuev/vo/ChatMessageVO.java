package com.yuuev.vo;

import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@Builder
public class ChatMessageVO {
    private final Long id;
    private final Long sessionId;
    private final String role;
    private final String content;
    private final String reasoningContent;
    private final List<ChatAttachmentVO> attachments;
    private final List<ChatSourceVO> sources;
    private final List<GeneratedImageVO> images;
    private final Integer promptTokens;
    private final Integer completionTokens;
    private final LocalDateTime createdAt;
}
