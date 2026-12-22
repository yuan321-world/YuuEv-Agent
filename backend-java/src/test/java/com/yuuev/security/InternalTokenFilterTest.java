package com.yuuev.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.config.AppProperties;
import com.yuuev.config.WebClientConfig;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class InternalTokenFilterTest {

    private InternalTokenFilter filter;

    @BeforeEach
    void setUp() {
        AppProperties properties = new AppProperties();
        properties.setInternalServiceToken("shared-internal-secret");
        filter = new InternalTokenFilter(properties, new ObjectMapper());
    }

    @Test
    void rejectsMissingOrWrongInternalTokenWith403() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/java/check");
        request.addHeader(WebClientConfig.INTERNAL_TOKEN_HEADER, "wrong-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("\"code\":40300");
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    void allowsValidInternalToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/java/check");
        request.addHeader(WebClientConfig.INTERNAL_TOKEN_HEADER, "shared-internal-secret");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        verify(chain).doFilter(request, response);
    }

    @Test
    void ignoresNonInternalPaths() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/health");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }
}
