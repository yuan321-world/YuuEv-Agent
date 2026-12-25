package com.yuuev.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CompressContextRequest {

    @Size(max = 300, message = "压缩重点说明不能超过 300 个字符")
    private String focus;
}
