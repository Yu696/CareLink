package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.dto.EquipmentAdmin.*;
import com.carelink.li.port.ExamWorkstationClient;
import com.carelink.li.service.EquipmentAdminService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static com.carelink.li.dto.ExamLine.id;

@RestController
@RequestMapping("/api/li/v1/admin/medical-equipments")
public class EquipmentAdminController {
    private final EquipmentAdminService service;
    private final ExamWorkstationClient yu;

    public EquipmentAdminController(EquipmentAdminService service, ExamWorkstationClient yu) {
        this.service = service;
        this.yu = yu;
    }

    @GetMapping
    public Result<List<State>> list(@RequestHeader(value="Authorization",required=false) String auth,
                                    @ModelAttribute Filter filter) {
        yu.equipmentAdmin(auth);
        return Result.ok(service.list(filter));
    }

    @GetMapping("/{equipment}")
    public Result<Detail> detail(@RequestHeader(value="Authorization",required=false) String auth,
                                 @PathVariable String equipment) {
        yu.equipmentAdmin(auth);
        return Result.ok(service.detail(id(equipment)));
    }

    @PostMapping
    public Result<Detail> create(@RequestHeader(value="Authorization",required=false) String auth,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody Form body) {
        return Result.ok(service.save(auth,key,null,body));
    }

    @PutMapping("/{equipment}")
    public Result<Detail> edit(@RequestHeader(value="Authorization",required=false) String auth,
            @RequestHeader(value="Idempotency-Key",required=false) String key,
            @PathVariable String equipment,@RequestBody Form body) {
        return Result.ok(service.save(auth,key,id(equipment),body));
    }

    @PutMapping("/{equipment}/enabled")
    public Result<Detail> enable(@RequestHeader(value="Authorization",required=false) String auth,
            @RequestHeader(value="Idempotency-Key",required=false) String key,
            @PathVariable String equipment,@RequestBody Switch body) {
        return Result.ok(service.enable(auth,key,id(equipment),body.enabled()));
    }

    @PutMapping("/{equipment}/doctor/{doctor}")
    public Result<Detail> bind(@RequestHeader(value="Authorization",required=false) String auth,
            @RequestHeader(value="Idempotency-Key",required=false) String key,
            @PathVariable String equipment,@PathVariable String doctor) {
        return Result.ok(service.bind(auth,key,id(equipment),id(doctor)));
    }

    @DeleteMapping("/{equipment}/doctor")
    public Result<Detail> unbind(@RequestHeader(value="Authorization",required=false) String auth,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@PathVariable String equipment) {
        return Result.ok(service.bind(auth,key,id(equipment),null));
    }

    @PutMapping("/{equipment}/projects/{project}")
    public Result<Detail> link(@RequestHeader(value="Authorization",required=false) String auth,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@PathVariable String equipment,
            @PathVariable String project,@RequestBody Switch body) {
        return Result.ok(service.associate(auth,key,id(equipment),id(project),body.enabled()));
    }
}
