package com.yuuev.vo;

import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Builder
public class ChatSessionVO {
    private final Long id;
    private final String title;
    private final String modelId;
    private final String reasoningEffort;
    private final boolean pinned;
    private final boolean archived;
    private final String contextSummary;
    private final Long summaryUntilMsgId;
    private final LocalDateTime createdAt;
    private final LocalDateTime updatedAt;
}
