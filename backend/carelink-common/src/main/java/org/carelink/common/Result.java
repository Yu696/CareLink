package org.carelink.common;

import java.time.Instant;

public record Result<T>(int code, String message, T data, String traceId, Instant timestamp) {
    public static <T> Result<T> ok(T data, String traceId) {
        return new Result<>(200, "操作成功", data, traceId, Instant.now());
    }

    public static Result<Void> error(ErrorCode code, String traceId) {
        return error(code, code.message(), traceId);
    }

    public static Result<Void> error(ErrorCode code, String message, String traceId) {
        return new Result<>(code.code(), message == null ? code.message() : message, null, traceId, Instant.now());
    }
}
