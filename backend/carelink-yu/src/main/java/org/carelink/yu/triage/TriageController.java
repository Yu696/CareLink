package org.carelink.yu.triage;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.carelink.common.*;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.config.RequestReplay;
import org.carelink.yu.patient.service.PatientService;
import org.slf4j.MDC;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import static org.carelink.yu.triage.TriageStore.*;

@RestController
@RequestMapping("/api/v1/triage")
@RequiredArgsConstructor
public class TriageController {
    private final TriageStore store;
    private final TriageInputs inputs;
    private final TriageMessages messages;
    private final TriageResults results;
    private final RequestReplay replay;
    private final PatientService patients;

    public record Open(Long patientId,String title) {}
    public record Generate(Integer inputVersion) {}
    private Long actor() { return SecurityUtils.userId(); }
    private <T> Result<T> ok(T value) { return Result.ok(value,MDC.get("traceId")); }

    @PostMapping("/sessions")
    public Result<Session> open(@RequestHeader("Idempotency-Key") String key,@RequestBody Open input) {
        if (input.patientId==null || input.title!=null && input.title.length()>100) throw new BusinessException(ErrorCode.INVALID);
        var actor=actor();
        store.authorize(actor,input.patientId);
        var value=replay.once("T001:"+actor,key,input,Session.class,()->store.tx.execute(tx->{
            Long id=IdWorker.getId();
            store.db.update("INSERT INTO triage_session(id,session_no,user_id,patient_id,title) VALUES(?,?,?,?,?)",
                    id,"TR"+id,actor,input.patientId,input.title==null || input.title.isBlank()?"智能导诊":input.title.strip());
            return store.get(id,actor,false);
        }));
        return ok(value);
    }

    @GetMapping("/sessions")
    public Result<PageResult<Session>> list(@RequestParam(required=false) Long patientId,
            @RequestParam(required=false) String status,@RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="20") int size) {
        if (page<1 || size<1 || size>100) throw new BusinessException(ErrorCode.INVALID);
        var actor=actor();
        if (patientId!=null) store.authorize(actor,patientId);
        var ids=patients.activePatientIds(actor);
        if (ids.isEmpty()) return ok(new PageResult<>(List.of(),page,size,0));
        var params=new ArrayList<Object>(ids);
        String where=" FROM triage_session WHERE patient_id IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+
                ") AND user_id=? AND EXISTS (SELECT 1 FROM patient p WHERE p.id=patient_id AND p.deleted=0 AND p.status='ENABLED')";
        params.add(actor);
        if (patientId!=null) { where+=" AND patient_id=?"; params.add(patientId); }
        if (status!=null) { where+=" AND status=?"; params.add(status); }
        long total=store.db.queryForObject("SELECT COUNT(*)"+where,Long.class,params.toArray());
        params.add(size);
        params.add((page-1L)*size);
        var items=store.db.query("SELECT *"+where+" ORDER BY COALESCE(last_message_time,create_time) DESC,id DESC LIMIT ? OFFSET ?",
                store::session,params.toArray());
        return ok(new PageResult<>(items,page,size,total));
    }

    @GetMapping("/sessions/{id}")
    public Result<Session> get(@PathVariable Long id) { return ok(store.get(id,actor(),false)); }

    @PostMapping("/sessions/{id}/close")
    public Result<Session> close(@PathVariable Long id) {
        return ok(store.tx.execute(tx->{
            var s=store.get(id,actor(),true);
            if (!"CLOSED".equals(s.status())) messages.stop(id);
            return store.get(id,actor(),false);
        }));
    }

    @PostMapping("/sessions/{id}/messages")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Result<TriageMessages.Accepted> send(@PathVariable Long id,@RequestBody TriageMessages.Send input) {
        return ok(messages.send(id,actor(),input));
    }

    @GetMapping("/sessions/{id}/messages")
    public Result<?> page(@PathVariable Long id,@RequestParam(defaultValue="0") int afterSequenceNo,
                          @RequestParam(defaultValue="20") int size) {
        return ok(messages.page(id,actor(),afterSequenceNo,size));
    }

    @GetMapping(value="/messages/{id}/stream",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable Long id,@RequestHeader(value="Last-Event-ID",defaultValue="0") int last) {
        return messages.subscribe(id,actor(),last);
    }

    @GetMapping("/sessions/{id}/symptoms")
    public Result<TriageInputs.State> symptoms(@PathVariable Long id) { return ok(inputs.state(id,actor())); }

    @PostMapping("/sessions/{id}/symptoms")
    public Result<?> add(@PathVariable Long id,@RequestBody TriageInputs.Input input) {
        return ok(inputs.change(id,null,actor(),input.inputVersion(),input));
    }

    @PatchMapping("/symptoms/{id}")
    public Result<?> edit(@PathVariable Long id,@RequestBody TriageInputs.Input input) {
        return ok(inputs.change(store.parent("triage_symptom",id),id,actor(),input.inputVersion(),input));
    }

    @DeleteMapping("/symptoms/{id}")
    public Result<?> remove(@PathVariable Long id,@RequestParam int inputVersion) {
        return ok(inputs.change(store.parent("triage_symptom",id),id,actor(),inputVersion,null));
    }

    @PostMapping("/sessions/{id}/symptoms/confirm")
    public Result<?> confirm(@PathVariable Long id,@RequestBody TriageInputs.Confirmation input) {
        return ok(inputs.confirm(id,actor(),input));
    }

    @PostMapping("/sessions/{id}/results")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Result<TriageResults.Created> generate(@PathVariable Long id,@RequestBody Generate input,
                                                 @RequestHeader("Idempotency-Key") String key) {
        Long actor=actor();
        store.get(id,actor,false);
        if (input.inputVersion==null) throw new BusinessException(ErrorCode.INVALID);
        return ok(replay.once("T019:"+actor,key,List.of(id,input.inputVersion),TriageResults.Created.class,
                ()->results.start(id,actor,input.inputVersion)));
    }

    @GetMapping("/results/{id}")
    public Result<TriageResults.View> view(@PathVariable Long id) { return ok(results.view(id,actor())); }

    @PostMapping("/risks/{id}/acknowledge")
    public Result<?> acknowledge(@PathVariable Long id) { return ok(inputs.acknowledge(id,actor())); }
}
