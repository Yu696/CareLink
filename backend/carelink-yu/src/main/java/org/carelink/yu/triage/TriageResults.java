package org.carelink.yu.triage;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.carelink.common.*;
import org.carelink.yu.ai.AiService;
import org.carelink.yu.medicalstaff.*;
import org.carelink.yu.registration.support.TriageGateway;
import org.springframework.stereotype.Service;
import static org.carelink.yu.triage.TriageStore.*;

@Service
@RequiredArgsConstructor
public class TriageResults implements TriageGateway {
    private final TriageStore store;
    private final TriageInputs inputs;
    private final AiService ai;
    private final DepartmentService departments;
    private final DoctorService doctors;
    private final TriageKnowledge knowledge;

    record Created(Long resultId,int resultVersion,String resultStatus) {}
    record Dept(Long departmentId,String departmentName,int recommendRank,String recommendReason) {}
    record Doctor(Long departmentId,Long doctorId,String doctorName,String doctorTitle,int recommendRank,String recommendReason) {}
    record View(Long resultId,Long sessionId,int resultVersion,String resultStatus,boolean appointmentEnabled,
                Instant expiresAt,String chiefComplaint,String symptomSummary,String triageSummary,String urgencyLevel,
                String visitAdvice,String precautions,List<Dept> departments,List<Doctor> doctors,JsonNode directions) {}

    Created start(Long session,Long actor,Integer version) {
        var job=store.tx.execute(tx->{
            var s=store.get(session,actor,true);
            store.writable(s,version);
            if (!version.equals(s.confirmedVersion())) throw changed();
            var risk=store.risk(session,version);
            if (risk==null || !risk.routine()) throw new BusinessException(ErrorCode.TRIAGE_STOP);
            int sequence=store.db.queryForObject("SELECT COALESCE(MAX(result_version),0)+1 FROM triage_result WHERE session_id=?",
                    Integer.class,session);
            Long id=IdWorker.getId();
            store.db.update("UPDATE triage_result SET result_status='SUPERSEDED' WHERE session_id=? AND result_status='READY'",session);
            store.db.update("""
                INSERT INTO triage_result(id,session_id,result_version,input_version,symptom_snapshot,urgency_level,risk_record_id,ai_request_id)
                VALUES(?,?,?,?,?,'ROUTINE',?,?)
                """,id,session,sequence,version,store.encode(store.symptoms(session)),risk.riskRecordId(),"rank-"+id);
            store.db.update("UPDATE triage_session SET status='ANALYZING',latest_result_id=? WHERE id=?",id,session);
            return new Created(id,sequence,"GENERATING");
        });
        Thread.startVirtualThread(()->generate(job.resultId,session,actor));
        return job;
    }

    private record Candidate(Long departmentId,Long doctorId) {}
    private void generate(Long id,Long session,Long actor) {
        try {
            var depts=new LinkedHashMap<String,DepartmentService.EnabledDepartment>();
            var staff=new LinkedHashMap<String,Candidate>();
            var deptData=new ArrayList<Object>();
            var doctorData=new ArrayList<Object>();
            var codes=new LinkedHashMap<Long,String>();
            var eligible=doctors.searchBrief(new DoctorService.DoctorFilter(null,null,true,"DOCTOR",true,1,100));
            var outpatient=new HashSet<Long>();
            for (var doctor:eligible.items()) for (var relation:doctor.departments())
                if (Boolean.TRUE.equals(relation.outpatientEnabled())) outpatient.add(relation.departmentId());
            for (var d:departments.listEnabled()) {
                if (!outpatient.contains(d.departmentId())) continue;
                String code="K"+(depts.size()+1);
                depts.put(code,d);
                codes.put(d.departmentId(),code);
                deptData.add(Map.of("deptId",code,"name",d.departmentName(),"keywords",d.keywords(),
                        "serviceScope",Objects.toString(d.serviceScope(),"")));
            }
            if (depts.isEmpty()) { fail(id,session,"REVIEW_NEEDED"); return; }
            for (var d:eligible.items()) for (var relation:d.departments()) {
                var deptCode=codes.get(relation.departmentId());
                if (deptCode==null || !Boolean.TRUE.equals(relation.outpatientEnabled())) continue;
                String code="D"+(staff.size()+1);
                staff.put(code,new Candidate(relation.departmentId(),d.doctorId()));
                doctorData.add(Map.of("deptId",deptCode,"doctorId",code,"specialty",Objects.toString(d.specialty(),""),
                        "tags",d.specialtyTags()==null?List.of():d.specialtyTags()));
            }
            var symptoms=inputs.projection(session);
            var names=store.symptoms(session).stream().filter(v->"PRESENT".equals(v.presenceStatus()))
                    .map(Symptom::symptomName).distinct().toList();
            if (names.isEmpty()) { fail(id,session,"REVIEW_NEEDED"); return; }
            var hits=knowledge.retrieve(session,codes);
            var body=Map.of("symptoms",symptoms,"departments",deptData,"doctors",doctorData,"knowledge",
                    hits.stream().map(h->Map.of("ref",h.ref(),"name",h.direction().name(),
                            "matches",h.direction().matched(),"departments",h.departments())).toList());
            var response=ai.structured(new AiService.Structured("rank-"+id,"TRIAGE_ANALYSIS","1",store.json.valueToTree(body)));
            if (response.output().path("departments").isEmpty()) { fail(id,session,"REVIEW_NEEDED"); return; }
            store.tx.executeWithoutResult(tx->{
                var s=store.get(session,actor,true);
                if (!"ANALYZING".equals(s.status()) || !id.equals(s.latestResultId())) return;
                var out=response.output();
                var included=new HashSet<Long>();
                var selectedCodes=new HashSet<String>();
                var staffed=new HashSet<Long>();
                if (out.path("departments").size()>2 || out.path("doctors").size()>4) throw changed();
                var enabled=enabled();
                for (var row:out.path("departments")) {
                    var dept=depts.get(row.path("deptId").asText());
                    if (dept==null || !included.add(dept.departmentId()) || !enabled.contains(dept.departmentId())) throw changed();
                    selectedCodes.add(codes.get(dept.departmentId()));
                    store.db.update("""
                        INSERT INTO triage_department_recommend(id,result_id,department_id,department_name,recommend_rank,recommend_reason)
                        VALUES(?,?,?,?,?,?)
                        """,IdWorker.getId(),id,dept.departmentId(),dept.departmentName(),rank(row),
                            Objects.toString(dept.serviceScope(),dept.departmentName()+"门诊"));
                }
                if (included.isEmpty()) throw changed();
                for (var row:out.path("doctors")) {
                    var pair=staff.get(row.path("doctorId").asText());
                    var dept=depts.get(row.path("deptId").asText());
                    if (pair==null || dept==null || !dept.departmentId().equals(pair.departmentId) || !included.contains(pair.departmentId))
                        throw changed();
                    var doctor=doctors.getInDepartment(pair.doctorId,pair.departmentId);
                    staffed.add(pair.departmentId);
                    store.db.update("""
                        INSERT INTO triage_doctor_recommend(id,result_id,department_id,doctor_id,doctor_name,doctor_title,
                        recommend_rank,recommend_reason) VALUES(?,?,?,?,?,?,?,?)
                        """,IdWorker.getId(),id,pair.departmentId,pair.doctorId,doctor.doctorName(),doctor.title(),rank(row),
                            Objects.toString(doctor.specialty(),dept.departmentName()+"门诊"));
                }
                if (!staffed.equals(included)) throw changed();
                var directions=TriageKnowledge.select(hits,out.path("directionIds"),selectedCodes);
                store.db.update("""
                    UPDATE triage_result SET result_status='READY',expires_at=?,symptom_summary=?,direction_snapshot=?,
                    model_version=?,prompt_version=? WHERE id=? AND result_status='GENERATING'
                    """,now().plusHours(24),String.join("、",names),store.encode(directions),
                        response.modelVersion(),response.promptVersion(),id);
                store.db.update("UPDATE triage_session SET status='COMPLETED' WHERE id=?",session);
            });
        } catch (RuntimeException e) { fail(id,session,"FAILED"); }
    }

    private int rank(JsonNode node) {
        if (!node.path("rank").isIntegralNumber() || node.path("rank").asInt()<1) throw changed();
        return node.path("rank").asInt();
    }
    private void fail(Long id,Long session,String state) {
        store.tx.executeWithoutResult(tx->{
            store.db.update("UPDATE triage_session SET status='IN_PROGRESS' WHERE id=? AND latest_result_id=? AND status='ANALYZING'",session,id);
            store.db.update("UPDATE triage_result SET result_status=? WHERE id=? AND result_status='GENERATING'",state,id);
        });
    }
    private Set<Long> enabled() {
        var set=new HashSet<Long>();
        for (var d:departments.listEnabled()) set.add(d.departmentId());
        return set;
    }
    private boolean qualified(Doctor d) {
        try { doctors.getInDepartment(d.doctorId,d.departmentId); return true; }
        catch (BusinessException e) { return false; }
    }
    View view(Long id,Long actor) {
        Long session=store.parent("triage_result",id);
        // 与生成任务锁定同一会话，避免轮询同时读到旧会话和已完成的新结果。
        return store.tx.execute(tx->readView(id,store.get(session,actor,true)));
    }

    private View readView(Long id,Session s) {
        var risk=store.risk(s.sessionId(),s.inputVersion());
        var deps=new ArrayList<Dept>();
        var staff=new ArrayList<Doctor>();
        if ("COMPLETED".equals(s.status()) && id.equals(s.latestResultId()) && risk!=null && risk.routine()
                && Objects.equals(s.inputVersion(),s.confirmedVersion())) {
            var active=enabled();
            store.db.query("SELECT * FROM triage_department_recommend WHERE result_id=? ORDER BY recommend_rank",
                    (r,n)->new Dept(r.getLong("department_id"),r.getString("department_name"),r.getInt("recommend_rank"),
                            r.getString("recommend_reason")),id).stream().filter(d->active.contains(d.departmentId)).forEach(deps::add);
            store.db.query("SELECT * FROM triage_doctor_recommend WHERE result_id=? ORDER BY department_id,recommend_rank",
                    (r,n)->new Doctor(r.getLong("department_id"),r.getLong("doctor_id"),r.getString("doctor_name"),
                            r.getString("doctor_title"),r.getInt("recommend_rank"),r.getString("recommend_reason")),id)
                    .stream().filter(d->active.contains(d.departmentId) && qualified(d)).forEach(staff::add);
        }
        return store.db.queryForObject("SELECT * FROM triage_result WHERE id=?",(r,n)->{
            var expires=instant(r,"expires_at");
            var state=r.getString("result_status");
            boolean ok="READY".equals(state) && expires!=null && expires.isAfter(Instant.now()) && !deps.isEmpty()
                    && s.inputVersion()==r.getInt("input_version") && risk.riskRecordId()==r.getLong("risk_record_id");
            return new View(id,s.sessionId(),r.getInt("result_version"),state,ok,expires,
                    ok?r.getString("chief_complaint"):null,ok?r.getString("symptom_summary"):null,
                    ok?r.getString("triage_summary"):null,r.getString("urgency_level"),ok?r.getString("visit_advice"):null,
                    ok?r.getString("precautions"):null,ok?deps:List.of(),ok?staff:List.of(),
                    ok?store.parse(r.getString("direction_snapshot")):null);
        },id);
    }

    @Override
    public Validation validateRecommendation(Long resultId,Long patientId,Long departmentId,Long recommendedDoctorId,Long actor) {
        try {
            var session=store.get(store.parent("triage_result",resultId),actor,true);
            if (!session.patientId().equals(patientId)) return new Validation(false,"NOT_ELIGIBLE");
            if (!resultId.equals(session.latestResultId())) return new Validation(false,"SUPERSEDED");
            var v=readView(resultId,session);
            if (v.expiresAt!=null && !v.expiresAt.isAfter(Instant.now())) return new Validation(false,"EXPIRED");
            if (!v.appointmentEnabled) return new Validation(false,"NOT_ELIGIBLE");
            if (v.departments.stream().noneMatch(d->d.departmentId.equals(departmentId)) ||
                    recommendedDoctorId!=null && v.doctors.stream().noneMatch(d->d.departmentId.equals(departmentId)
                            && d.doctorId.equals(recommendedDoctorId))) return new Validation(false,"SELECTION_MISMATCH");
            return new Validation(true,null,resultId,v.expiresAt);
        } catch (BusinessException e) { return new Validation(false,"NOT_ELIGIBLE"); }
    }
}
