package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.common.Result;
import com.carelink.li.dto.ExamTask.*;
import com.carelink.li.service.ExamExecutionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@RestController
@RequestMapping("/internal/li/v1/exam-executions")
public class ExamExecutionController {
    private final ExamExecutionService service;
    private final String shenToken;

    public ExamExecutionController(ExamExecutionService service,
            @Value("${CARELINK_SHEN_EXAM_SERVICE_TOKEN:}") String shenToken) {
        this.service = service;
        this.shenToken = shenToken;
    }

    @PostMapping
    public Result<Accepted> receive(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody Receive body) {
        requireShen(authorization);
        return Result.ok(service.receive(key, body));
    }

    @PostMapping("/{examOrderId}/cancel")
    public Result<Stopped> cancel(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @PathVariable String examOrderId, @RequestBody Cancel body) {
        requireShen(authorization);
        return Result.ok(service.cancel(key, examOrderId, body));
    }

    private void requireShen(String authorization) {
        if (shenToken.isBlank()) throw new BizException(ErrorCode.UNAVAILABLE, "沈组检查服务凭据未配置");
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)
                || !MessageDigest.isEqual(shenToken.getBytes(StandardCharsets.UTF_8),
                        authorization.substring(7).getBytes(StandardCharsets.UTF_8))) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "沈组服务身份验证失败");
        }
    }
}
