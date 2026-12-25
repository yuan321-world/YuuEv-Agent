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
public class McpProbeVO {
    private boolean reachable;
    private String serverName;
    private List<McpToolItem> tools;
    private String error;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class McpToolItem {
        private String name;
        private String description;
    }
}
