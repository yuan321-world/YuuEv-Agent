package com.yuuev.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
public class WebClientConfig {

    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    private static final int PYTHON_MAX_IN_MEMORY_BYTES = 20 * 1024 * 1024;
    private static final int AMAP_MAX_IN_MEMORY_BYTES = 4 * 1024 * 1024;

    @Bean
    public WebClient pythonEngineWebClient(WebClient.Builder builder, AppProperties properties) {
        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(PYTHON_MAX_IN_MEMORY_BYTES))
                .build();
        return builder.clone()
                .baseUrl(properties.getPythonEngineUrl())
                .defaultHeader(INTERNAL_TOKEN_HEADER, properties.getInternalServiceToken())
                .exchangeStrategies(strategies)
                .build();
    }

    @Bean
    public WebClient amapWebClient(WebClient.Builder builder, AppProperties properties) {
        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(AMAP_MAX_IN_MEMORY_BYTES))
                .build();
        return builder.clone()
                .baseUrl(properties.getAmap().getBaseUrl())
                .exchangeStrategies(strategies)
                .build();
    }
}
