package com.yuuev.service;

import com.yuuev.client.PythonEngineClient;
import com.yuuev.mapper.HealthMapper;
import com.yuuev.vo.HealthVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Service
public class HealthService {

    private final HealthMapper healthMapper;
    private final StringRedisTemplate redisTemplate;
    private final PythonEngineClient pythonEngineClient;

    public HealthService(
            HealthMapper healthMapper,
            StringRedisTemplate redisTemplate,
            PythonEngineClient pythonEngineClient
    ) {
        this.healthMapper = healthMapper;
        this.redisTemplate = redisTemplate;
        this.pythonEngineClient = pythonEngineClient;
    }

    public HealthVO inspectHealth() {
        Map<String, Object> mysqlStatus = probeMysql();
        Map<String, Object> redisStatus = probeRedis();
        Map<String, Object> pythonStatus = pythonEngineClient.checkHealth();

        boolean allUp = "UP".equals(mysqlStatus.get("status"))
                && "UP".equals(redisStatus.get("status"))
                && "UP".equals(pythonStatus.get("status"));

        return HealthVO.builder()
                .status(allUp ? "UP" : "DEGRADED")
                .service("backend-java")
                .mysql(mysqlStatus)
                .redis(redisStatus)
                .pythonEngine(pythonStatus)
                .build();
    }

    private Map<String, Object> probeMysql() {
        Map<String, Object> map = new LinkedHashMap<>();
        try {
            int tableCount = healthMapper.countCurrentDatabaseTables();
            map.put("status", "UP");
            map.put("tables", tableCount);
        } catch (Exception ex) {
            log.warn("MySQL health probe failed: {}", ex.getMessage());
            map.put("status", "DOWN");
            map.put("detail", ex.getMessage());
        }
        return map;
    }

    private Map<String, Object> probeRedis() {
        Map<String, Object> map = new LinkedHashMap<>();
        try {
            String pong = redisTemplate.execute(RedisConnection::ping);
            map.put("status", "PONG".equalsIgnoreCase(pong) ? "UP" : "DOWN");
            map.put("ping", pong != null ? pong : "null");
        } catch (Exception ex) {
            log.warn("Redis health probe failed: {}", ex.getMessage());
            map.put("status", "DOWN");
            map.put("detail", ex.getMessage());
        }
        return map;
    }
}
