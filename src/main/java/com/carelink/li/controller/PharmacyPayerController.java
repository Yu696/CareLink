package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.dto.PayerAccountView;
import com.carelink.li.service.PharmacyPayerService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 药费付款账号自动匹配查询；不创建缴费单、不修改付款账号。
 * 真正的付款权限仍由余组在 PAY-C01 创建缴费单时校验。
 */
@RestController
@RequestMapping("/api/li/v1/pharmacy-payments")
public class PharmacyPayerController {

    private final PharmacyPayerService pharmacyPayerService;

    public PharmacyPayerController(PharmacyPayerService pharmacyPayerService) {
        this.pharmacyPayerService = pharmacyPayerService;
    }

    @GetMapping("/payer-account")
    public Result<PayerAccountView> payerAccount(
            @RequestParam(value = "prescriptionNo", required = false) String prescriptionNo) {
        return Result.ok(pharmacyPayerService.resolve(prescriptionNo));
    }
}
