package com.yuuev.vo;

import lombok.Builder;
import lombok.Getter;

import java.util.Map;

@Getter
@Builder
public class HealthVO {
    private final String status;
    private final String service;
    private final Map<String, Object> mysql;
    private final Map<String, Object> redis;
    private final Map<String, Object> pythonEngine;
}
