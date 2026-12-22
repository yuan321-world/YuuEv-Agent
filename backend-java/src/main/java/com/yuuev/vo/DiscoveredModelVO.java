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
public class DiscoveredModelVO {
    private String id;
    private List<String> caps;
    private boolean supportsReasoning;
    private boolean supportsVision;
    private boolean supportsImage;
}
