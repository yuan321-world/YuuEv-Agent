package com.yuuev.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class PetChatVO {

    private String reply;
    private String mood;
    private String modelId;
}
