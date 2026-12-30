package org.carelink.yu.schedule.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.Result;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.schedule.dto.EnableStatusRequest;
import org.carelink.yu.schedule.dto.LevelSaveRequest;
import org.carelink.yu.schedule.dto.LevelStatusView;
import org.carelink.yu.schedule.dto.LevelView;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.service.LevelService;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * C07 号别 Web 入口（LEVEL-01～05）。
 */
@RestController
@RequestMapping("/api/v1/registration-levels")
@RequiredArgsConstructor
public class RegistrationLevelController {

    private final LevelService levelService;

    /** LEVEL-01：查询号别列表。已登录可访问，非 ADMIN 仅可见 ENABLED 项。 */
    @GetMapping
    @SecurityRequirement(name = "bearer")
    public Result<List<LevelView>> list(@RequestParam(required = false) String status) {
        EnableStatus filterStatus = parseStatus(status, false);
        if (!SecurityUtils.currentUser().hasRole("ADMIN")) {
            if (filterStatus == EnableStatus.DISABLED) {
                return Result.ok(List.of(), MDC.get("traceId"));
            }
            filterStatus = EnableStatus.ENABLED;
        }
        return Result.ok(levelService.listByStatus(filterStatus), MDC.get("traceId"));
    }

    /** LEVEL-02：查询单个号别详情。非 ADMIN 不可见停用项。 */
    @GetMapping("/{id}")
    @SecurityRequirement(name = "bearer")
    public Result<LevelView> detail(@PathVariable Long id) {
        LevelView view = levelService.getById(id);
        if (!SecurityUtils.currentUser().hasRole("ADMIN") && view.status() != EnableStatus.ENABLED) {
            throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        }
        return Result.ok(view, MDC.get("traceId"));
    }

    /** LEVEL-03：新增号别（仅 ADMIN）。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<LevelView> create(@RequestBody LevelSaveRequest request) {
        return Result.ok(levelService.create(request), MDC.get("traceId"));
    }

    /** LEVEL-04：更新号别与标准挂号费（仅 ADMIN，历史排班与订单金额不变）。 */
    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<LevelView> update(@PathVariable Long id, @RequestBody LevelSaveRequest request) {
        return Result.ok(levelService.update(id, request), MDC.get("traceId"));
    }

    /** LEVEL-05：启停号别（仅 ADMIN）。 */
    @PatchMapping("/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<LevelStatusView> changeStatus(@PathVariable Long id, @RequestBody EnableStatusRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        EnableStatus status = parseStatus(request.status(), true);
        return Result.ok(levelService.updateStatus(id, status), MDC.get("traceId"));
    }

    private static EnableStatus parseStatus(String raw, boolean required) {
        if (raw == null || raw.isBlank()) {
            if (required) {
                throw new BusinessException(ErrorCode.COMMON_INVALID);
            }
            return null;
        }
        try {
            return EnableStatus.valueOf(raw.strip());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
    }
}
