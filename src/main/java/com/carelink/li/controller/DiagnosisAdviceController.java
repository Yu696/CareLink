package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.dto.DiagnosisAdviceResponse;
import com.carelink.li.service.DiagnosisAdviceService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * LI-AI-01 查询 AI 诊断建议。
 */
@RestController
@RequestMapping("/internal/li/v1/exam-orders")
public class DiagnosisAdviceController {

    private final DiagnosisAdviceService diagnosisAdviceService;

    public DiagnosisAdviceController(DiagnosisAdviceService diagnosisAdviceService) {
        this.diagnosisAdviceService = diagnosisAdviceService;
    }

    @GetMapping("/{examOrderId}/diagnosis-advice")
    public Result<DiagnosisAdviceResponse> diagnosisAdvice(@PathVariable String examOrderId) {
        return Result.ok(diagnosisAdviceService.getOrGenerate(examOrderId));
    }
}
