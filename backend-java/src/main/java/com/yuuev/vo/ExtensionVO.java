package com.yuuev.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExtensionVO {
    private Long id;
    private String itemType;
    private String code;
    private String name;
    private String description;
    private boolean enabled;
    private boolean builtin;
    private Map<String, Object> config;
    private String skillMarkdown;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
