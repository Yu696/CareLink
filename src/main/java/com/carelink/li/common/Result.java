package com.carelink.li.common;

import java.time.Instant;

/**
 * 三组统一响应体：{ code, message, data, traceId, timestamp }。成功 code=200。
 * 与余组 Result 结构保持一致，李组服务独立部署，不跨服务共享类。
 */
public record Result<T>(int code, String message, T data, String traceId, Instant timestamp) {

    public static final int SUCCESS_CODE = 200;
    public static final String SUCCESS_MESSAGE = "操作成功";

    public static <T> Result<T> ok(T data) {
        return new Result<T>(SUCCESS_CODE, SUCCESS_MESSAGE, data, Trace.current(), Instant.now());
    }

    public static <T> Result<T> error(int code, String message) {
        return new Result<T>(code, message, null, Trace.current(), Instant.now());
    }
}
