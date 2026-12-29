package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.dto.ExamTask.*;
import com.carelink.li.service.ExamExecutionService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/li/v1/exam-executions")
public class ExamExecutionController {
    private final ExamExecutionService service;
    private final InternalServiceAuth serviceAuth;

    public ExamExecutionController(ExamExecutionService service,
            InternalServiceAuth serviceAuth) {
        this.service = service;
        this.serviceAuth = serviceAuth;
    }

    @PostMapping
    public Result<Accepted> receive(
            @RequestHeader(value = "X-Service-Token", required = false) String serviceToken,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody Receive body) {
        serviceAuth.require(serviceToken);
        return Result.ok(service.receive(key, body));
    }

    @PostMapping("/{examOrderId}/cancel")
    public Result<Stopped> cancel(
            @RequestHeader(value = "X-Service-Token", required = false) String serviceToken,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @PathVariable String examOrderId, @RequestBody Cancel body) {
        serviceAuth.require(serviceToken);
        return Result.ok(service.cancel(key, examOrderId, body));
    }
}
