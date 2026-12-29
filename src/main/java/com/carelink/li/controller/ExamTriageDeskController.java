package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.service.ExamDeskService;
import com.carelink.li.service.ExamTriageService.ResultItem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/li/v1/exam-station/desk")
public class ExamTriageDeskController {
    private final ExamDeskService desk;
    public ExamTriageDeskController(ExamDeskService desk) { this.desk = desk; }

    @ModelAttribute
    public void noCache(HttpServletResponse response) { response.setHeader("Cache-Control","no-store"); }

    @PostMapping("/sync")
    public Result<ExamDeskService.Sync> sync(@RequestHeader("Authorization") String auth) {
        return Result.ok(desk.sync(auth));
    }

    @GetMapping
    public Result<ExamDeskService.Board> page(@RequestHeader("Authorization") String auth,
            @RequestParam(required=false) String patientId, @RequestParam(required=false) String payOrderNo,
            @RequestParam(required=false) String submission, @RequestParam(defaultValue="true") boolean pending, @RequestParam(defaultValue="1") int page) {
        return Result.ok(desk.page(auth,patientId,payOrderNo,submission,pending,page));
    }

    @PostMapping("/{ticket}/assign")
    public Result<List<ResultItem>> assign(@RequestHeader("Authorization") String auth,
            @PathVariable String ticket, @RequestParam long version) {
        return Result.ok(desk.dispatch(auth,ticket,version));
    }

    @PostMapping("/{ticket}/submit")
    public Result<String> submit(@RequestHeader("Authorization") String auth, @PathVariable String ticket,
            @RequestParam long version, HttpServletRequest request) {
        return Result.ok(desk.submit(auth,ticket,version,request));
    }
}
