package com.yuuev.controller;

import com.yuuev.common.Result;
import com.yuuev.service.HealthService;
import com.yuuev.vo.HealthVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/health")
public class HealthController {

    private final HealthService healthService;

    public HealthController(HealthService healthService) {
        this.healthService = healthService;
    }

    @GetMapping
    public Result<HealthVO> health() {
        return Result.ok(healthService.inspectHealth());
    }
}
