package com.carelink.li.controller;

import com.carelink.li.common.*;
import com.carelink.li.dto.EquipmentAdmin.*;
import com.carelink.li.mapper.ExamLineMapper.Staff;
import com.carelink.li.service.*;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Objects;

import static com.carelink.li.dto.ExamLine.id;

@RestController
public class EquipmentStateController {
    private static final String WEB = "/api/li/v1/medical-equipments";
    private static final String INTERNAL = "/internal/li/v1/medical-equipments";
    private final EquipmentAdminService service;
    private final ExamStationService station;
    private final ExamQueueService queue;

    public EquipmentStateController(EquipmentAdminService service,ExamStationService station,ExamQueueService queue) {
        this.service = service;
        this.station = station;
        this.queue = queue;
    }

    @GetMapping(WEB)
    public Result<List<State>> list(@RequestHeader(value="Authorization",required=false) String auth,
                                    @ModelAttribute Filter filter) {
        var doctor = queue.viewer(auth);
        if (filter.departmentId()!=null && filter.departmentId()!=doctor.departmentId())
            throw new BizException(ErrorCode.FORBIDDEN);
        return Result.ok(service.list(new Filter(doctor.departmentId(),filter.equipType(),filter.onDuty(),
                filter.enabled(),filter.medicalTechnologyId(),filter.assignableOnly(),filter.keyword())));
    }

    @GetMapping({WEB+"/{equipment}", WEB+"/{equipment}/state"})
    public Result<State> one(@RequestHeader(value="Authorization",required=false) String auth,
                             @PathVariable String equipment) {
        return Result.ok(scoped(queue.viewer(auth),id(equipment)));
    }

    private State scoped(Staff doctor,long equipment) {
        var state = service.state(equipment);
        if (id(state.departmentId())!=doctor.departmentId()) throw new BizException(ErrorCode.FORBIDDEN);
        return state;
    }

    @PutMapping(WEB+"/{equipment}/state")
    public Result<State> duty(@RequestHeader(value="Authorization",required=false) String auth,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@PathVariable String equipment,
            @RequestBody Duty body) {
        if (body.onDuty()==null) throw new BizException(ErrorCode.INVALID);
        var doctor = queue.viewer(auth);
        if (body.dutyDoctorId()!=null && id(body.dutyDoctorId())!=doctor.doctorId())
            throw new BizException(ErrorCode.FORBIDDEN);
        var change = new ExamStationService.Change(equipment,body.onDuty()
                ? ExamStationService.Event.RETURN : ExamStationService.Event.LEAVE);
        var result = station.change(auth,key,change);
        if (result.tasks().stream().anyMatch(t -> !Objects.equals("REASSIGNED",t.status())))
            throw new BizException(ErrorCode.CONFLICT,"在岗状态已更新，部分任务待处理，请核对重派及待撤销清单");
        return Result.ok(scoped(doctor,id(equipment)));
    }

    @GetMapping(INTERNAL)
    public Result<List<State>> internal(@RequestHeader(value="X-Service-Token",required=false) String serviceToken,
                                        @ModelAttribute Filter filter) {
        service.requireInternal(serviceToken);
        return Result.ok(service.list(filter));
    }

    @GetMapping(INTERNAL+"/{equipment}/state")
    public Result<State> state(@RequestHeader(value="X-Service-Token",required=false) String serviceToken,
                               @PathVariable String equipment) {
        service.requireInternal(serviceToken);
        return Result.ok(service.state(id(equipment)));
    }

    @GetMapping(INTERNAL+"/assignable")
    public Result<List<State>> assignable(@RequestHeader(value="X-Service-Token",required=false) String serviceToken,
                                          @ModelAttribute Filter f) {
        service.requireInternal(serviceToken);
        return Result.ok(service.list(new Filter(f.departmentId(),f.equipType(),true,true,
                f.medicalTechnologyId(),true,f.keyword())));
    }
}
