package com.yuuev.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.common.ErrorCode;
import com.yuuev.common.Result;
import com.yuuev.config.AppProperties;
import com.yuuev.config.WebClientConfig;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
public class InternalTokenFilter extends OncePerRequestFilter {

    private static final String INTERNAL_PREFIX = "/internal/java/";

    private final AppProperties properties;
    private final ObjectMapper objectMapper;

    public InternalTokenFilter(AppProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(INTERNAL_PREFIX);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String expected = properties.getInternalServiceToken();
        String actual = request.getHeader(WebClientConfig.INTERNAL_TOKEN_HEADER);
        boolean valid = expected != null && !expected.isBlank()
                && actual != null
                && MessageDigest.isEqual(
                        expected.getBytes(StandardCharsets.UTF_8),
                        actual.getBytes(StandardCharsets.UTF_8)
                );

        if (!valid) {
            response.setStatus(ErrorCode.FORBIDDEN.getHttpStatus().value());
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(
                    response.getWriter(),
                    Result.fail(ErrorCode.FORBIDDEN, "Invalid or missing X-Internal-Token")
            );
            return;
        }
        filterChain.doFilter(request, response);
    }
}
