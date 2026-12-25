package com.yuuev.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GeneratedImageVO {
    private Long id;
    private Long sessionId;
    private String prompt;
    private String modelId;
    private String aspectRatio;
    private String url;
    private LocalDateTime createdAt;
}
