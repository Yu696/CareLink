package org.carelink.yu.schedule.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.carelink.yu.schedule.dto.EnableStatusRequest;
import org.carelink.yu.schedule.dto.RoomSaveRequest;
import org.carelink.yu.schedule.dto.RoomView;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.service.ClinicRoomService;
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
 * 诊室管理 Web 入口（S001～S004，仅 ADMIN）。
 */
@RestController
@RequestMapping("/api/v1/scheduling/clinic-rooms")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class ClinicRoomController {

    private final ClinicRoomService clinicRoomService;

    /** S001：查询诊室列表。 */
    @GetMapping
    @SecurityRequirement(name = "bearer")
    public Result<List<RoomView>> list(
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword) {
        return Result.ok(clinicRoomService.list(departmentId, parseStatus(status, false), keyword), MDC.get("traceId"));
    }

    /** S002：新增诊室。 */
    @PostMapping
    @SecurityRequirement(name = "bearer")
    public Result<RoomView> create(@RequestBody RoomSaveRequest request) {
        return Result.ok(clinicRoomService.create(request), MDC.get("traceId"));
    }

    /** S003：更新诊室（已引用诊室不可换科室）。 */
    @PutMapping("/{id}")
    @SecurityRequirement(name = "bearer")
    public Result<RoomView> update(@PathVariable Long id, @RequestBody RoomSaveRequest request) {
        return Result.ok(clinicRoomService.update(id, request), MDC.get("traceId"));
    }

    /** S004：启停诊室。 */
    @PatchMapping("/{id}/status")
    @SecurityRequirement(name = "bearer")
    public Result<RoomView> changeStatus(@PathVariable Long id, @RequestBody EnableStatusRequest request) {
        if (request == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "请求体不能为空");
        }
        return Result.ok(clinicRoomService.updateStatus(id, parseStatus(request.status(), true)), MDC.get("traceId"));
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
