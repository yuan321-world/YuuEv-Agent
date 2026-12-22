package com.yuuev.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatAttachmentVO {
    private String fileId;
    private String name;
    private String mimeType;
    private long sizeBytes;
    @JsonProperty("isImage")
    private boolean isImage;
}
