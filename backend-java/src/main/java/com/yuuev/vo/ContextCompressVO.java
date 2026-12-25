package com.yuuev.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ContextCompressVO {

    private Long sessionId;
    private boolean compressed;
    private String contextSummary;
    private Long summaryUntilMsgId;
    private int compressedCount;
    private int keptRecentCount;
    private String message;
}
