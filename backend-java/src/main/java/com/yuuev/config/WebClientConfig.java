package com.yuuev.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
public class WebClientConfig {

    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";

    @Bean
    public WebClient pythonEngineWebClient(WebClient.Builder builder, AppProperties properties) {
        return builder
                .baseUrl(properties.getPythonEngineUrl())
                .defaultHeader(INTERNAL_TOKEN_HEADER, properties.getInternalServiceToken())
                .build();
    }

    @Bean
    public WebClient amapWebClient(WebClient.Builder builder, AppProperties properties) {
        return builder
                .baseUrl(properties.getAmap().getBaseUrl())
                .build();
    }
}
