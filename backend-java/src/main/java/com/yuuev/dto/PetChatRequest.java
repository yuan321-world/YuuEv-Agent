package com.yuuev.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class PetChatRequest {

    @NotBlank(message = "想对 Yuu 酱说点什么呀")
    @Size(max = 1000, message = "单条消息不能超过 1000 字")
    private String message;

    @Valid
    @Size(max = 24, message = "对话历史最多保留 24 条")
    private List<HistoryItem> history;

    @Size(max = 32, message = "性格人设标识过长")
    private String persona;

    @Data
    public static class HistoryItem {
        @NotBlank(message = "历史消息角色不能为空")
        private String role;

        @NotBlank(message = "历史消息内容不能为空")
        @Size(max = 1000, message = "历史消息过长")
        private String content;
    }
}
