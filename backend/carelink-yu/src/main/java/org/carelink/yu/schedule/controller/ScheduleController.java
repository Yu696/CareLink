package org.carelink.yu.schedule.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.PageResult;
import org.carelink.common.Result;
import org.carelink.yu.schedule.dto.ScheduleUpdateRequest;
import org.carelink.yu.schedule.dto.ScheduleView;
import org.carelink.yu.schedule.dto.SlotView;
import org.carelink.yu.schedule.enums.ScheduleStatus;
import org.carelink.yu.schedule.service.ScheduleManageService;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.slf4j.MDC;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 排班查询与草稿维护 Web 入口（S024～S028）。
 * S024、S025、S028 允许 ADMIN 与 DOCTOR（限本人），S026、S027 仅 ADMIN。
 */
@RestController
@RequestMapping("/api/v1/scheduling/schedules")
@RequiredArgsConstructor
public class ScheduleController {

    private final ScheduleManageService scheduleManageService;

    /** S024：分页查询排班（兼原 S019）。 */
    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR')")
    @SecurityRequirement(name = "bearer")
    public Result<PageResult<ScheduleView>> list(
            @RequestParam(required = false) Long weekPlanId,
            @RequestParam(required = false) Long doctorId,
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return Result.ok(
                scheduleManageService.listSchedules(weekPlanId, doctorId, departmentId,
                        fromDate, toDate, parseStatus(status), page, size),
                MDC.get("traceId"));
    }

    /** S025：查询单个排班详情。 */
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR')")
    @SecurityRequirement(name = "bearer")
    public Result<ScheduleView> detail(@PathVariable Long id) {
        return Result.ok(scheduleManageService.getSchedule(id), MDC.get("traceId"));
    }

    /** S026：修改草稿排班并重建时段（仅 ADMIN）。 */
    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<ScheduleView> update(@PathVariable Long id, @RequestBody ScheduleUpdateRequest request) {
        return Result.ok(scheduleManageService.updateDraftSchedule(id, request), MDC.get("traceId"));
    }

    /** S027：删除草稿排班并清理对应时段（仅 ADMIN）。 */
    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<Void> delete(@PathVariable Long id) {
        scheduleManageService.deleteDraftSchedule(id);
        return Result.ok(null, MDC.get("traceId"));
    }

    /** S028：查询排班下的所有预约时段。 */
    @GetMapping("/{id}/slots")
    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR')")
    @SecurityRequirement(name = "bearer")
    public Result<List<SlotView>> slots(@PathVariable Long id) {
        return Result.ok(scheduleManageService.listSlots(id), MDC.get("traceId"));
    }

    private static ScheduleStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ScheduleStatus.valueOf(raw.strip());
        } catch (IllegalArgumentException e) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "无效的排班状态：" + raw);
        }
    }
}
