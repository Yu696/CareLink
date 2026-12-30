package org.carelink.yu.schedule.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.PageResult;
import org.carelink.common.Result;
import org.carelink.yu.schedule.dto.RuleCreateRequest;
import org.carelink.yu.schedule.dto.RuleStatusRequest;
import org.carelink.yu.schedule.dto.RuleUpdateRequest;
import org.carelink.yu.schedule.dto.RuleView;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.service.ScheduleRuleService;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 排班规则与 AI 解析 Web 入口（S009～S014，仅 ADMIN）。
 */
@RestController
@RequestMapping("/api/v1/scheduling/rules")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class ScheduleRuleController {

    private final ScheduleRuleService scheduleRuleService;

    /** S009：分页查询排班规则。 */
    @GetMapping
    @SecurityRequirement(name = "bearer")
    public Result<PageResult<RuleView>> list(
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false) String weekCode,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return Result.ok(
                scheduleRuleService.list(departmentId, weekCode, parseStatus(status), keyword, page, size),
                MDC.get("traceId"));
    }

    /** S010：查询规则详情（含 parsedRule）。 */
    @GetMapping("/{id}")
    @SecurityRequirement(name = "bearer")
    public Result<RuleView> detail(@PathVariable Long id) {
        return Result.ok(scheduleRuleService.get(id), MDC.get("traceId"));
    }

    /** S011：新增排班规则（Idempotency-Key 去重）。 */
    @PostMapping
    @SecurityRequirement(name = "bearer")
    public Result<RuleView> create(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody RuleCreateRequest request) {
        return Result.ok(scheduleRuleService.create(request, idempotencyKey), MDC.get("traceId"));
    }

    /** S012：更新排班规则（改原文清旧解析）。 */
    @PutMapping("/{id}")
    @SecurityRequirement(name = "bearer")
    public Result<RuleView> update(@PathVariable Long id, @RequestBody RuleUpdateRequest request) {
        return Result.ok(scheduleRuleService.update(id, request), MDC.get("traceId"));
    }

    /** S013：启停排班规则。 */
    @PatchMapping("/{id}/status")
    @SecurityRequirement(name = "bearer")
    public Result<RuleView> changeStatus(@PathVariable Long id, @RequestBody RuleStatusRequest request) {
        return Result.ok(scheduleRuleService.updateStatus(id, request), MDC.get("traceId"));
    }

    /** S014：调用公共 AI（AI-002）解析排班规则并校验落库（Idempotency-Key 去重）。 */
    @PostMapping("/{id}/parse")
    @SecurityRequirement(name = "bearer")
    public Result<RuleView> parse(
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return Result.ok(scheduleRuleService.parse(id, idempotencyKey), MDC.get("traceId"));
    }

    private static EnableStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return EnableStatus.valueOf(raw.strip());
        } catch (IllegalArgumentException e) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "status 须为 ENABLED 或 DISABLED");
        }
    }
}
