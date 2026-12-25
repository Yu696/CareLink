package org.carelink.yu.schedule.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.PageResult;
import org.carelink.common.Result;
import org.carelink.yu.schedule.dto.ScheduleSaveRequest;
import org.carelink.yu.schedule.dto.ScheduleView;
import org.carelink.yu.schedule.dto.WeekPlanCreateRequest;
import org.carelink.yu.schedule.dto.WeekPlanPublishRequest;
import org.carelink.yu.schedule.dto.WeekPlanView;
import org.carelink.yu.schedule.enums.WeekPlanStatus;
import org.carelink.yu.schedule.service.WeekPlanService;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 周计划管理 Web 入口（首批实现 S017、S020、S022；均仅 ADMIN 可访问）。
 */
@RestController
@RequestMapping("/api/v1/scheduling/week-plans")
@RequiredArgsConstructor
public class WeekPlanController {

    private final WeekPlanService weekPlanService;

    /** S015：分页查询周计划。 */
    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<PageResult<WeekPlanView>> list(
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false) String weekCode,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return Result.ok(
                weekPlanService.listWeekPlans(departmentId, weekCode, parseStatus(status), page, size),
                MDC.get("traceId"));
    }

    /** S016：查询单个周计划详情。 */
    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<WeekPlanView> detail(@PathVariable("id") Long weekPlanId) {
        return Result.ok(weekPlanService.getWeekPlan(weekPlanId), MDC.get("traceId"));
    }

    /** S017：创建周计划草稿（使用 Idempotency-Key 去重）。 */
    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<WeekPlanView> create(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody WeekPlanCreateRequest request) {
        return Result.ok(weekPlanService.createWeekPlan(request, idempotencyKey), MDC.get("traceId"));
    }

    /** S018：删除未发布且无任务或导入记录的草稿周计划。 */
    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<Void> delete(@PathVariable("id") Long weekPlanId) {
        weekPlanService.deleteDraftWeekPlan(weekPlanId);
        return Result.ok(null, MDC.get("traceId"));
    }

    /** S020：在草稿周计划下手工新增排班并切分时段。 */
    @PostMapping("/{id}/schedules")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<ScheduleView> addSchedule(
            @PathVariable("id") Long weekPlanId,
            @RequestBody ScheduleSaveRequest request) {
        return Result.ok(weekPlanService.addManualSchedule(weekPlanId, request), MDC.get("traceId"));
    }

    /** S022：复核并整周发布周计划。 */
    @PostMapping("/{id}/publish")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<WeekPlanView> publish(
            @PathVariable("id") Long weekPlanId,
            @RequestBody WeekPlanPublishRequest request) {
        return Result.ok(weekPlanService.publishWeekPlan(weekPlanId, request), MDC.get("traceId"));
    }

    private static WeekPlanStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return WeekPlanStatus.valueOf(raw.strip());
        } catch (IllegalArgumentException e) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "无效的周计划状态：" + raw);
        }
    }
}
