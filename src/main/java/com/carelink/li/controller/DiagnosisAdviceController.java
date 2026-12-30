package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.common.Result;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.dto.DiagnosisAdviceResponse;
import com.carelink.li.dto.ExamReport.ReadScope;
import com.carelink.li.mapper.ExamLineMapper;
import com.carelink.li.service.DiagnosisAdviceService;
import com.carelink.li.service.ExamReadGrant;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.carelink.li.dto.ExamLine.id;

/**
 * LI-AI-01 查询 AI 诊断建议。
 * 与检查报告读取相同：先校验服务令牌，再解析 {@code X-CareLink-Grant}，并核对总单属于该挂号与患者。
 */
@RestController
@RequestMapping("/internal/li/v1/exam-orders")
public class DiagnosisAdviceController {

    private final DiagnosisAdviceService diagnosisAdviceService;
    private final InternalServiceAuth serviceAuth;
    private final ExamReadGrant grants;
    private final ExamLineMapper line;

    public DiagnosisAdviceController(DiagnosisAdviceService diagnosisAdviceService,
                                     InternalServiceAuth serviceAuth,
                                     ExamReadGrant grants,
                                     ExamLineMapper line) {
        this.diagnosisAdviceService = diagnosisAdviceService;
        this.serviceAuth = serviceAuth;
        this.grants = grants;
        this.line = line;
    }

    @GetMapping("/{examOrderId}/diagnosis-advice")
    public Result<DiagnosisAdviceResponse> diagnosisAdvice(
            @RequestHeader(value = InternalServiceAuth.HEADER, required = false) String serviceToken,
            HttpServletRequest request,
            @PathVariable String examOrderId) {
        serviceAuth.require(serviceToken);
        ReadScope scope = grants.authorize(request);
        if (!line.authorizedOrder(id(examOrderId), scope.registrationId(), scope.patientId())) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return Result.ok(diagnosisAdviceService.getOrGenerate(examOrderId));
    }
}
