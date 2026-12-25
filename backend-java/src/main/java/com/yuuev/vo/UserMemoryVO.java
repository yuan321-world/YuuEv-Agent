package com.yuuev.vo;

import com.yuuev.entity.UserMemory;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserMemoryVO {

    private Long id;
    private String category;
    private String content;
    private Long sourceSessionId;
    private boolean enabled;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static UserMemoryVO from(UserMemory row) {
        return UserMemoryVO.builder()
                .id(row.getId())
                .category(row.getCategory())
                .content(row.getContent())
                .sourceSessionId(row.getSourceSessionId())
                .enabled(Integer.valueOf(1).equals(row.getEnabled()))
                .createdAt(row.getCreatedAt())
                .updatedAt(row.getUpdatedAt())
                .build();
    }
}
