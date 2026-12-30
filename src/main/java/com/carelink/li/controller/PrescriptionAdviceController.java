package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.dto.PrescriptionAdviceRequest;
import com.carelink.li.dto.PrescriptionAdviceResponse;
import com.carelink.li.service.PrescriptionAdviceService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 沈组门诊开方前审核。保存前调用，只返回建议，不保存处方。
 */
@RestController
@RequestMapping("/internal/li/v1")
public class PrescriptionAdviceController {

    private final PrescriptionAdviceService prescriptionAdviceService;
    private final InternalServiceAuth serviceAuth;

    public PrescriptionAdviceController(PrescriptionAdviceService prescriptionAdviceService,
                                        InternalServiceAuth serviceAuth) {
        this.prescriptionAdviceService = prescriptionAdviceService;
        this.serviceAuth = serviceAuth;
    }

    @PostMapping("/prescription-advice")
    public Result<PrescriptionAdviceResponse> advise(
            HttpServletRequest httpRequest,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) PrescriptionAdviceRequest request) {
        serviceAuth.require(httpRequest);
        return Result.ok(prescriptionAdviceService.advise(idempotencyKey, request));
    }
}
