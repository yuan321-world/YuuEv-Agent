package com.yuuev.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AudioTranscribeVO {
    private String text;
    private String language;
    private Integer durationMs;
    private Integer elapsedMs;
    private String engine;
}
