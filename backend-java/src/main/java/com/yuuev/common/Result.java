package com.yuuev.common;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class Result<T> {

    private final int code;
    private final String message;
    private final T data;
    private final long timestamp;

    public static <T> Result<T> ok(T data) {
        return new Result<>(ErrorCode.OK.getCode(), ErrorCode.OK.getDefaultMessage(), data, System.currentTimeMillis());
    }

    public static Result<Void> ok() {
        return ok(null);
    }

    public static <T> Result<T> fail(ErrorCode errorCode) {
        return new Result<>(errorCode.getCode(), errorCode.getDefaultMessage(), null, System.currentTimeMillis());
    }

    public static <T> Result<T> fail(ErrorCode errorCode, String message) {
        String resolved = (message == null || message.isBlank()) ? errorCode.getDefaultMessage() : message;
        return new Result<>(errorCode.getCode(), resolved, null, System.currentTimeMillis());
    }
}
