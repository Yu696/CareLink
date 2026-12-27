package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.config.SiteApiAuthInterceptor;
import com.carelink.li.dto.PharmacyDispenseRequest;
import com.carelink.li.dto.PharmacyDispenseResponse;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.service.PharmacyDispenseService;
import com.carelink.li.service.SiteAuthService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 药房工作站 LI-WS-11：确认余组已缴费后发药扣库存；缺药走 RETURNED / 退款 / 关单分支。
 */
@RestController
@RequestMapping("/api/li/v1/pharmacy-dispenses")
public class PharmacyDispenseController {

    private final PharmacyDispenseService pharmacyDispenseService;

    public PharmacyDispenseController(PharmacyDispenseService pharmacyDispenseService) {
        this.pharmacyDispenseService = pharmacyDispenseService;
    }

    @PostMapping
    public Result<PharmacyDispenseResponse> dispense(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestAttribute(name = SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE, required = false)
            SiteAuthDtos.AccountView actor,
            @RequestBody(required = false) PharmacyDispenseRequest request) {
        SiteAuthService.requireSubmittedDoctor(actor, request == null ? null : request.pharmacistId());
        return Result.ok(pharmacyDispenseService.dispense(idempotencyKey, request));
    }
}
