package com.yuuev.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Configuration
public class CorsConfig {

    private final AppProperties properties;

    public CorsConfig(AppProperties properties) {
        this.properties = properties;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(resolveAllowedOrigins(properties.getFrontendOrigin()));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "X-Requested-With", "Cache-Control"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    private List<String> resolveAllowedOrigins(String rawOrigin) {
        Set<String> origins = new LinkedHashSet<>();
        if (rawOrigin != null && !rawOrigin.isBlank()) {
            for (String item : rawOrigin.split(",")) {
                String trimmed = item.trim().replaceAll("/+$", "");
                if (trimmed.isEmpty()) {
                    continue;
                }
                origins.add(trimmed);
                if (trimmed.contains("://localhost")) {
                    origins.add(trimmed.replace("://localhost", "://127.0.0.1"));
                } else if (trimmed.contains("://127.0.0.1")) {
                    origins.add(trimmed.replace("://127.0.0.1", "://localhost"));
                }
            }
        }
        if (origins.isEmpty()) {
            origins.add("http://localhost:5173");
            origins.add("http://127.0.0.1:5173");
        }
        return List.copyOf(origins);
    }
}
