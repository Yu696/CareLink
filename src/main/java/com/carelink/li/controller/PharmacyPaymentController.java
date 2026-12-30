package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.dto.PharmacyPaymentRequest;
import com.carelink.li.dto.PharmacyPaymentResponse;
import com.carelink.li.service.PharmacyPaymentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 药房工作站 LI-WS-10：药师同意后向余组创建药费单。
 * 注意：该接口只创建缴费单并回写 WAIT_PAY，不代表已支付，也不扣库存。
 */
@RestController
@RequestMapping("/api/li/v1/pharmacy-payments")
public class PharmacyPaymentController {

    private final PharmacyPaymentService pharmacyPaymentService;

    public PharmacyPaymentController(PharmacyPaymentService pharmacyPaymentService) {
        this.pharmacyPaymentService = pharmacyPaymentService;
    }

    @PostMapping
    public Result<PharmacyPaymentResponse> create(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) PharmacyPaymentRequest request) {
        return Result.ok(pharmacyPaymentService.createPayment(idempotencyKey, request));
    }

    /** 读取余组缴费单的最新状态，不修改处方、缴费单或库存。 */
    @GetMapping("/status")
    public Result<PharmacyPaymentResponse> status(
            @RequestParam(required = false) String prescriptionNo,
            @RequestParam(required = false) String payOrderNo) {
        return Result.ok(pharmacyPaymentService.getPaymentStatus(prescriptionNo, payOrderNo));
    }
}
