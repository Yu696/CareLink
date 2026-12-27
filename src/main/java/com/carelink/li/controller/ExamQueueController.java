package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.dto.ExamLine.*;
import com.carelink.li.service.ExamQueueService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/li/v1/exam-queue")
public class ExamQueueController {
    private final ExamQueueService service;

    public ExamQueueController(ExamQueueService service) {
        this.service = service;
    }

    @PostMapping("/enqueue")
    public Result<Ticket> enqueue(@RequestHeader(value="Authorization", required=false) String auth,
                                  @RequestHeader(value="Idempotency-Key", required=false) String key,
                                  @RequestBody Enqueue body) {
        return Result.ok(service.enqueue(auth, key, body));
    }

    @PostMapping("/call")
    public Result<Ticket> call(@RequestHeader(value="Authorization", required=false) String auth,
                               @RequestHeader(value="Idempotency-Key", required=false) String key,
                               @RequestBody Call body) {
        return Result.ok(service.call(auth, key, body));
    }
}
