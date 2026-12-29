package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.service.ExamTriageService;
import com.carelink.li.service.ExamTriageService.*;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 站内检查端入口，按现有 EXAM_DOCTOR 岗位及科室授权。 */
@RestController
@RequestMapping("/api/li/v1/exam-station/triage")
public class ExamTriageController {
    private final ExamTriageService triage;

    public ExamTriageController(ExamTriageService triage) {
        this.triage = triage;
    }

    @GetMapping
    public Result<Page> list(@RequestHeader("Authorization") String auth,
            @RequestParam(required=false) String patientId, @RequestParam(defaultValue="true") boolean pending,
            @RequestParam(defaultValue="1") int page) {
        return Result.ok(triage.list(auth, patientId, pending, page));
    }

    @PostMapping("/dispatch")
    public Result<List<ResultItem>> dispatch(@RequestHeader("Authorization") String auth,
            @RequestHeader("Idempotency-Key") String key, @RequestBody Batch batch) {
        return Result.ok(triage.dispatch(auth, key, batch));
    }
}
