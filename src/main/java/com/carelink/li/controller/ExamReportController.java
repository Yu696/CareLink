package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.dto.ExamReport.*;
import com.carelink.li.service.ExamReportService;
import com.carelink.li.service.ExamReadGrant;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static com.carelink.li.dto.ExamLine.id;

@RestController
public class ExamReportController {
    private final ExamReportService service;
    private final InternalServiceAuth serviceAuth;
    private final ExamReadGrant grants;

    public ExamReportController(ExamReportService service, ExamReadGrant grants,
                                InternalServiceAuth serviceAuth) {
        this.service = service;
        this.serviceAuth = serviceAuth;
        this.grants = grants;
    }

    @PostMapping("/api/li/v1/exam-results")
    public Result<View> submit(@RequestHeader(value="Authorization", required=false) String auth,
                               @RequestHeader(value="Idempotency-Key", required=false) String key,
                               @RequestBody Submit body) {
        return Result.ok(service.submit(auth, key, body));
    }

    @GetMapping("/internal/li/v1/exam-reports")
    public Result<List<View>> reports(@RequestHeader(value="X-Service-Token", required=false) String serviceToken,
            HttpServletRequest request,
            @RequestParam String registrationId) {
        return Result.ok(service.list(authorized(serviceToken, request), id(registrationId), "CHECK"));
    }

    @GetMapping("/internal/li/v1/lis-results")
    public Result<List<View>> labs(@RequestHeader(value="X-Service-Token", required=false) String serviceToken,
            HttpServletRequest request,
            @RequestParam String registrationId) {
        return Result.ok(service.list(authorized(serviceToken, request), id(registrationId), "INSPECTION"));
    }

    @GetMapping("/internal/li/v1/exam-requests/{examRequestId}/result")
    public Result<View> one(@RequestHeader(value="X-Service-Token", required=false) String serviceToken,
            HttpServletRequest request,
            @PathVariable String examRequestId) {
        return Result.ok(service.result(authorized(serviceToken, request), id(examRequestId)));
    }

    private ReadScope authorized(String serviceToken, HttpServletRequest request) {
        serviceAuth.require(serviceToken);
        return grants.authorize(request);
    }
}
