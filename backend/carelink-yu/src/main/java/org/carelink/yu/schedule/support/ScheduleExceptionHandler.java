package org.carelink.yu.schedule.support;

import org.carelink.common.Result;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;

/**
 * 排班模块异常处理：只处理 ScheduleException，优先于组长 GlobalExceptionHandler 的兜底 Exception 处理器。
 * 使用组长 Result record 直接构造响应体（不改动公共模块），data 可携带冲突列表/导入错误行等。
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ScheduleExceptionHandler {

    @ExceptionHandler(ScheduleException.class)
    public ResponseEntity<Result<Object>> handle(ScheduleException e) {
        Result<Object> body = new Result<>(e.getCode(), e.getMessage(), e.getData(), MDC.get("traceId"), Instant.now());
        return ResponseEntity.status(e.getHttpStatus()).body(body);
    }
}
