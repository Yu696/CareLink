package org.carelink.yu.schedule.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.carelink.yu.schedule.dto.EnableStatusRequest;
import org.carelink.yu.schedule.dto.ShiftSaveRequest;
import org.carelink.yu.schedule.dto.ShiftView;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.service.ShiftPeriodService;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 班次模板管理 Web 入口（S005～S008，仅 ADMIN）。
 */
@RestController
@RequestMapping("/api/v1/scheduling/shift-periods")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class ShiftPeriodController {

    private final ShiftPeriodService shiftPeriodService;

    /** S005：查询班次模板列表。 */
    @GetMapping
    @SecurityRequirement(name = "bearer")
    public Result<List<ShiftView>> list(@RequestParam(required = false) String status) {
        return Result.ok(shiftPeriodService.list(parseStatus(status, false)), MDC.get("traceId"));
    }

    /** S006：新增班次模板。 */
    @PostMapping
    @SecurityRequirement(name = "bearer")
    public Result<ShiftView> create(@RequestBody ShiftSaveRequest request) {
        return Result.ok(shiftPeriodService.create(request), MDC.get("traceId"));
    }

    /** S007：更新班次模板。 */
    @PutMapping("/{id}")
    @SecurityRequirement(name = "bearer")
    public Result<ShiftView> update(@PathVariable Long id, @RequestBody ShiftSaveRequest request) {
        return Result.ok(shiftPeriodService.update(id, request), MDC.get("traceId"));
    }

    /** S008：启停班次模板。 */
    @PatchMapping("/{id}/status")
    @SecurityRequirement(name = "bearer")
    public Result<ShiftView> changeStatus(@PathVariable Long id, @RequestBody EnableStatusRequest request) {
        if (request == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "请求体不能为空");
        }
        return Result.ok(shiftPeriodService.updateStatus(id, parseStatus(request.status(), true)), MDC.get("traceId"));
    }

    private static EnableStatus parseStatus(String raw, boolean required) {
        if (raw == null || raw.isBlank()) {
            if (required) {
                throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "status 不能为空");
            }
            return null;
        }
        try {
            return EnableStatus.valueOf(raw.strip());
        } catch (IllegalArgumentException e) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "status 须为 ENABLED 或 DISABLED");
        }
    }
}
