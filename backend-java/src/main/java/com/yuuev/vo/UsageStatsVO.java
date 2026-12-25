package com.yuuev.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageStatsVO {

    private int days;
    private String trendGranularity;
    private long lifetimeTotalTokens;
    private Overview overview;
    private List<TrendPoint> trend;
    private List<ModelUsageItem> chatModels;
    private List<ImageModelUsageItem> imageModels;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Overview {
        private long totalTokens;
        private long promptTokens;
        private long completionTokens;
        private long archivedTokens;
        private long sessionCount;
        private long assistantReplyCount;
        private long userMessageCount;
        private long imageCount;
        private long chatImageCount;
        private long studioImageCount;
        private long savedPlaceCount;
        private long itineraryCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TrendPoint {
        private String label;
        private String fullDate;
        private long promptTokens;
        private long completionTokens;
        private long totalTokens;
        private long replyCount;
        private long imageCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ModelUsageItem {
        private String modelId;
        private long promptTokens;
        private long completionTokens;
        private long totalTokens;
        private long replyCount;
        private double sharePercent;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ImageModelUsageItem {
        private String modelId;
        private long imageCount;
        private double sharePercent;
    }
}
