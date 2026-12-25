package org.carelink.yu.schedule.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.carelink.yu.schedule.dto.GenerateRequest;
import org.carelink.yu.schedule.dto.TaskView;
import org.carelink.yu.schedule.service.ScheduleGenerationService;
import org.carelink.yu.schedule.support.ScheduleResults;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 智能排班生成与任务轮询 Web 入口（S021、S031，仅 ADMIN）。
 */
@RestController
@RequestMapping("/api/v1/scheduling")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class ScheduleTaskController {

    private final ScheduleGenerationService scheduleGenerationService;

    /** S021：提交智能排班生成任务（HTTP 202 + Idempotency-Key 去重）。 */
    @PostMapping("/week-plans/{id}/generate")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @SecurityRequirement(name = "bearer")
    public Result<TaskView> generate(
            @PathVariable("id") Long weekPlanId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody GenerateRequest request) {
        return ScheduleResults.accepted(scheduleGenerationService.generate(weekPlanId, request, idempotencyKey));
    }

    /** S031：轮询智能排班任务状态与结果摘要。 */
    @GetMapping("/tasks/{id}")
    @SecurityRequirement(name = "bearer")
    public Result<TaskView> getTask(@PathVariable("id") Long taskId) {
        return Result.ok(scheduleGenerationService.getTask(taskId), MDC.get("traceId"));
    }
}
