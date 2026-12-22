package com.yuuev.common;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

class ResultTest {

    @Test
    void okResultMatchesApiContract() {
        Result<String> result = Result.ok("ready");
        assertThat(result.getCode()).isEqualTo(0);
        assertThat(result.getMessage()).isEqualTo("ok");
        assertThat(result.getData()).isEqualTo("ready");
        assertThat(result.getTimestamp()).isPositive();
    }

    @Test
    void errorCodesMatchHttpStatusAndApiSpec() {
        assertThat(ErrorCode.BAD_REQUEST.getCode()).isEqualTo(40001);
        assertThat(ErrorCode.UNAUTHORIZED.getCode()).isEqualTo(40100);
        assertThat(ErrorCode.FORBIDDEN.getCode()).isEqualTo(40300);
        assertThat(ErrorCode.TOO_MANY_REQUESTS.getCode()).isEqualTo(42901);
        assertThat(ErrorCode.INTERNAL_ERROR.getCode()).isEqualTo(50001);
        assertThat(ErrorCode.UPSTREAM_ERROR.getCode()).isEqualTo(50201);
        assertThat(ErrorCode.FORBIDDEN.getHttpStatus()).isEqualTo(HttpStatus.FORBIDDEN);
    }
}
