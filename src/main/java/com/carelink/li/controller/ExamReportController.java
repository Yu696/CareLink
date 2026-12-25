package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.common.Result;
import com.carelink.li.dto.ExamReport.*;
import com.carelink.li.service.ExamReportService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import static com.carelink.li.dto.ExamLine.id;

@RestController
public class ExamReportController {
    private final ExamReportService service;
    private final String token;

    public ExamReportController(ExamReportService service,
                                @Value("${CARELINK_SHEN_EXAM_SERVICE_TOKEN:}") String token) {
        this.service = service;
        this.token = token;
    }

    @PostMapping("/api/li/v1/exam-results")
    public Result<View> submit(@RequestHeader(value="Authorization", required=false) String auth,
                               @RequestHeader(value="Idempotency-Key", required=false) String key,
                               @RequestBody Submit body) {
        return Result.ok(service.submit(auth, key, body));
    }

    @GetMapping("/internal/li/v1/exam-reports")
    public Result<List<View>> reports(@RequestHeader(value="Authorization", required=false) String auth,
            @RequestAttribute(value="examReadScope", required=false) ReadScope scope,
            @RequestParam String registrationId) {
        return Result.ok(service.list(authorized(auth, scope), id(registrationId), "CHECK"));
    }

    @GetMapping("/internal/li/v1/lis-results")
    public Result<List<View>> labs(@RequestHeader(value="Authorization", required=false) String auth,
            @RequestAttribute(value="examReadScope", required=false) ReadScope scope,
            @RequestParam String registrationId) {
        return Result.ok(service.list(authorized(auth, scope), id(registrationId), "INSPECTION"));
    }

    @GetMapping("/internal/li/v1/exam-requests/{examRequestId}/result")
    public Result<View> one(@RequestHeader(value="Authorization", required=false) String auth,
            @RequestAttribute(value="examReadScope", required=false) ReadScope scope,
            @PathVariable String examRequestId) {
        return Result.ok(service.result(authorized(auth, scope), id(examRequestId)));
    }

    private ReadScope authorized(String auth, ReadScope scope) {
        if (token.isBlank()) throw new BizException(ErrorCode.UNAVAILABLE, "沈组服务凭据未配置");
        if (auth == null || !auth.regionMatches(true, 0, "Bearer ", 0, 7)
                || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                        auth.substring(7).getBytes(StandardCharsets.UTF_8))) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        if (scope == null) throw new BizException(ErrorCode.FORBIDDEN, "缺少可信的患者与挂号授权范围");
        return scope;
    }
}
