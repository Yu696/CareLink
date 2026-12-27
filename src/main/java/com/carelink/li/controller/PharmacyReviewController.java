package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.config.SiteApiAuthInterceptor;
import com.carelink.li.dto.AiReviewRequest;
import com.carelink.li.dto.AiReviewResponse;
import com.carelink.li.dto.ReviewDecisionRequest;
import com.carelink.li.dto.ReviewDecisionResponse;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.service.PharmacyReviewService;
import com.carelink.li.service.SiteAuthService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 药房工作站审方接口：LI-WS-08（AI 审方意见）与 LI-WS-09（药师最终决定）。
 */
@RestController
@RequestMapping("/api/li/v1/pharmacy-reviews")
public class PharmacyReviewController {

    private final PharmacyReviewService pharmacyReviewService;

    public PharmacyReviewController(PharmacyReviewService pharmacyReviewService) {
        this.pharmacyReviewService = pharmacyReviewService;
    }

    /** LI-WS-08：生成 AI 审方意见（只写审方记录与 AI 留痕，不改处方/收费/库存）。 */
    @PostMapping("/ai")
    public Result<AiReviewResponse> aiReview(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) AiReviewRequest request) {
        return Result.ok(pharmacyReviewService.generateAiReview(idempotencyKey, request));
    }

    /** LI-WS-09：药师最终决定 PASS / REJECT。 */
    @PostMapping("/decision")
    public Result<ReviewDecisionResponse> decision(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestAttribute(name = SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE, required = false)
            SiteAuthDtos.AccountView actor,
            @RequestBody(required = false) ReviewDecisionRequest request) {
        SiteAuthService.requireSubmittedDoctor(actor, request == null ? null : request.pharmacistId());
        return Result.ok(pharmacyReviewService.decide(idempotencyKey, request));
    }
}
