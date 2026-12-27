package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.dto.ExamAssignRequest;
import com.carelink.li.dto.ExamAssignResponse;
import com.carelink.li.service.ExamAssignService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * LI-WS-02 检查分诊。AI 失败时本地兜底。
 */
@RestController
@RequestMapping("/api/li/v1/exam-queue")
public class ExamAssignController {

    private final ExamAssignService examAssignService;

    public ExamAssignController(ExamAssignService examAssignService) {
        this.examAssignService = examAssignService;
    }

    @PostMapping("/assign")
    public Result<ExamAssignResponse> assign(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) ExamAssignRequest request) {
        return Result.ok(examAssignService.assign(idempotencyKey, request));
    }
}
