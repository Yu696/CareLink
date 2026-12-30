package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.config.SiteApiAuthInterceptor;
import com.carelink.li.dto.PharmacyQueueCallRequest;
import com.carelink.li.dto.PharmacyQueueEnqueueRequest;
import com.carelink.li.dto.PharmacyQueueEntryView;
import com.carelink.li.dto.PharmacyQueueListResponse;
import com.carelink.li.dto.PharmacyWaitingCandidatePage;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.service.PharmacyQueueService;
import com.carelink.li.service.PharmacyWaitingListService;
import com.carelink.li.service.SiteAuthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 李组药房工作站内部接口（/api/li/v1）：药房队列 LI-WS-05 ~ LI-WS-07。
 */
@RestController
@RequestMapping("/api/li/v1/pharmacy-queue")
public class PharmacyQueueController {

    private final PharmacyQueueService pharmacyQueueService;
    private final PharmacyWaitingListService pharmacyWaitingListService;

    public PharmacyQueueController(PharmacyQueueService pharmacyQueueService,
                                   PharmacyWaitingListService pharmacyWaitingListService) {
        this.pharmacyQueueService = pharmacyQueueService;
        this.pharmacyWaitingListService = pharmacyWaitingListService;
    }

    /**
     * 药房签到后的待入队处方列表（补充接口）。页面从列表选择后仍调用 LI-WS-05 入队，
     * 不再让药师从其他系统复制处方号。
     */
    @GetMapping("/candidates")
    public Result<PharmacyWaitingCandidatePage> waitingCandidates(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return Result.ok(pharmacyWaitingListService.list(page, size));
    }

    /** LI-WS-05：确认沈组药房签到后入队。 */
    @PostMapping("/enqueue")
    public Result<PharmacyQueueEntryView> enqueue(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) PharmacyQueueEnqueueRequest request) {
        return Result.ok(pharmacyQueueService.enqueue(idempotencyKey, request));
    }

    /** LI-WS-06：候药队列，按签到时间先到先得；queueState 可选过滤。 */
    @GetMapping
    public Result<PharmacyQueueListResponse> list(@RequestParam(required = false) String queueState) {
        return Result.ok(pharmacyQueueService.list(queueState));
    }

    /** LI-WS-07：药师叫号（doctorId 为余组 doctor.id）。 */
    @PostMapping("/call")
    public Result<PharmacyQueueEntryView> call(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestAttribute(name = SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE, required = false)
            SiteAuthDtos.AccountView actor,
            @RequestBody(required = false) PharmacyQueueCallRequest request) {
        SiteAuthService.requireSubmittedDoctor(actor, request == null ? null : request.doctorId());
        return Result.ok(pharmacyQueueService.call(idempotencyKey, request));
    }
}
