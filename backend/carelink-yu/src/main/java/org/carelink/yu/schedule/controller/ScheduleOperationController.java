package org.carelink.yu.schedule.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.carelink.yu.schedule.dto.ReasonVersionRequest;
import org.carelink.yu.schedule.dto.SlotStatusRequest;
import org.carelink.yu.schedule.dto.SlotView;
import org.carelink.yu.schedule.dto.SuspensionView;
import org.carelink.yu.schedule.dto.WeekPlanView;
import org.carelink.yu.schedule.service.ScheduleOperationService;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 发布后排班运维 Web 入口（S029 时段停约/恢复、S039 单班停诊、S023 整周下架，仅 ADMIN）。
 */
@RestController
@RequestMapping("/api/v1/scheduling")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class ScheduleOperationController {

    private final ScheduleOperationService scheduleOperationService;

    /** S029：单个时段停止新约或恢复开放。 */
    @PatchMapping("/schedule-slots/{id}/status")
    @SecurityRequirement(name = "bearer")
    public Result<SlotView> updateSlotStatus(
            @PathVariable("id") Long slotId,
            @RequestBody SlotStatusRequest request) {
        return Result.ok(scheduleOperationService.updateSlotStatus(slotId, request), MDC.get("traceId"));
    }

    /** S039：单班停诊。 */
    @PostMapping("/schedules/{id}/suspend")
    @SecurityRequirement(name = "bearer")
    public Result<SuspensionView> suspendSchedule(
            @PathVariable("id") Long scheduleId,
            @RequestBody ReasonVersionRequest request) {
        return Result.ok(scheduleOperationService.suspendSchedule(scheduleId, request), MDC.get("traceId"));
    }

    /** S023：整周下架。 */
    @PostMapping("/week-plans/{id}/cancel")
    @SecurityRequirement(name = "bearer")
    public Result<WeekPlanView> cancelWeekPlan(
            @PathVariable("id") Long weekPlanId,
            @RequestBody ReasonVersionRequest request) {
        return Result.ok(scheduleOperationService.cancelWeekPlan(weekPlanId, request), MDC.get("traceId"));
    }
}
