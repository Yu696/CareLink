package org.carelink.yu.schedule.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.carelink.yu.schedule.dto.ImportView;
import org.carelink.yu.schedule.dto.WeekPlanView;
import org.carelink.yu.schedule.service.ScheduleImportService;
import org.slf4j.MDC;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;

/**
 * 排班批量导入 Web 入口（S032、S033、S035、S037、S038，仅 ADMIN）。
 */
@RestController
@RequestMapping("/api/v1/scheduling/imports")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class ScheduleImportController {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final ScheduleImportService scheduleImportService;

    /** S032：下载固定表头的 xlsx 导入模板。 */
    @GetMapping("/template")
    @SecurityRequirement(name = "bearer")
    public ResponseEntity<byte[]> downloadTemplate() {
        byte[] xlsx = scheduleImportService.generateTemplate();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("schedule-import-template.xlsx", StandardCharsets.UTF_8)
                .build());
        return ResponseEntity.ok().headers(headers).body(xlsx);
    }

    /** S033：上传 xlsx 或 UTF-8 CSV 文件（multipart + Idempotency-Key 去重）。 */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @SecurityRequirement(name = "bearer")
    public Result<ImportView> upload(
            @RequestParam("weekPlanId") Long weekPlanId,
            @RequestParam("file") MultipartFile file,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return Result.ok(scheduleImportService.upload(weekPlanId, file, idempotencyKey), MDC.get("traceId"));
    }

    /** S035：查询导入记录与逐行错误。 */
    @GetMapping("/{id}")
    @SecurityRequirement(name = "bearer")
    public Result<ImportView> detail(@PathVariable("id") Long importId) {
        return Result.ok(scheduleImportService.getImport(importId), MDC.get("traceId"));
    }

    /** S037：校验预览导入文件（只校验，不写排班）。 */
    @PostMapping("/{id}/preview")
    @SecurityRequirement(name = "bearer")
    public Result<ImportView> preview(@PathVariable("id") Long importId) {
        return Result.ok(scheduleImportService.preview(importId), MDC.get("traceId"));
    }

    /** S038：提交导入，仅 VALID 允许整体替换周计划草稿（Idempotency-Key 去重）。 */
    @PostMapping("/{id}/commit")
    @SecurityRequirement(name = "bearer")
    public Result<WeekPlanView> commit(
            @PathVariable("id") Long importId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return Result.ok(scheduleImportService.commit(importId, idempotencyKey), MDC.get("traceId"));
    }
}
