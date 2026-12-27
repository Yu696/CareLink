package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.dto.ExamLine.*;
import com.carelink.li.mapper.ExamStationMapper;
import com.carelink.li.service.ExamReportService;
import com.carelink.li.service.ExamStationService;
import com.carelink.li.service.ExamStationService.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** 李组工作站扩展，不占用联合接口编号。 */
@RestController
@RequestMapping("/api/li/v1/exam-station")
public class ExamStationController {
    private final ExamStationService station;
    private final ExamReportService reports;

    public ExamStationController(ExamStationService station, ExamReportService reports) {
        this.station = station;
        this.reports = reports;
    }

    @GetMapping("/equipment")
    public Result<List<ExamStationMapper.Machine>> machines(@RequestHeader("Authorization") String auth) {
        return Result.ok(station.machines(auth));
    }

    @GetMapping("/tasks")
    public Result<List<ExamStationMapper.Entry>> tasks(@RequestHeader("Authorization") String auth,
            @RequestParam View view, @RequestParam(required=false) String equipmentId,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size) {
        return Result.ok(station.entries(auth, view, equipmentId, page, size));
    }

    @GetMapping("/pending-cancellations")
    public Result<List<ExamStationMapper.Pending>> pending(@RequestHeader("Authorization") String auth) {
        return Result.ok(station.pending(auth));
    }

    @PostMapping("/equipment/state")
    public Result<Batch> change(@RequestHeader("Authorization") String auth,
            @RequestHeader("Idempotency-Key") String key, @RequestBody Change body) {
        return Result.ok(station.change(auth, key, body));
    }

    @PostMapping("/arrival")
    public Result<Outcome> arrival(@RequestHeader("Authorization") String auth,
            @RequestHeader("Idempotency-Key") String key, @RequestBody Enqueue body) {
        return Result.ok(station.arrival(auth, key, body));
    }

    @PostMapping("/{request}/start")
    public Result<Boolean> start(@RequestHeader("Authorization") String auth,
            @RequestHeader("Idempotency-Key") String key, @PathVariable String request) {
        reports.start(auth, key, request);
        return Result.ok(true);
    }

    @PostMapping("/{request}/report")
    public Result<Map<String,String>> upload(@RequestHeader("Authorization") String auth,
            @RequestHeader("Idempotency-Key") String key, @PathVariable String request,
            @RequestPart("file") MultipartFile file) throws IOException {
        return Result.ok(Map.of("examRequestId", request, "resultFileId",
                reports.upload(auth, key, request, file.getBytes())));
    }

    @PostMapping("/{request}/recall")
    public Result<Ticket> recall(@RequestHeader("Authorization") String auth,
            @RequestHeader("Idempotency-Key") String key, @PathVariable String request) {
        return Result.ok(station.respond(auth, key, request, false));
    }

    @PostMapping("/{request}/skip")
    public Result<Ticket> skip(@RequestHeader("Authorization") String auth,
            @RequestHeader("Idempotency-Key") String key, @PathVariable String request) {
        return Result.ok(station.respond(auth, key, request, true));
    }
}
