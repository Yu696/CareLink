package org.carelink.yu.triage;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.carelink.common.*;
import org.carelink.yu.ai.AiService;
import org.springframework.stereotype.Service;
import static org.carelink.yu.triage.TriageStore.*;

@Service
@RequiredArgsConstructor
class TriageInputs {
    private final TriageStore store;
    private final AiService ai;
    private final TriageKnowledge knowledge;

    record Input(Integer inputVersion,String symptomName,String presenceStatus,String bodyPart,String duration,
                 String severity,String frequency,String description,Boolean isPrimary) {
        private String check(String field,int max,boolean required) {
            if (field==null && required || field!=null && (field.length()>max || required && field.isBlank()))
                throw new BusinessException(ErrorCode.INVALID);
            return field;
        }
        Input validate() {
            check(symptomName,100,true);
            if (presenceStatus==null || !Set.of("PRESENT","DENIED","UNKNOWN").contains(presenceStatus))
                throw new BusinessException(ErrorCode.INVALID);
            check(bodyPart,100,false);
            check(duration,100,false);
            check(severity,50,false);
            check(frequency,50,false);
            check(description,500,false);
            return this;
        }
        Input merge(Symptom s) {
            if (symptomName==null && presenceStatus==null && bodyPart==null && duration==null &&
                    severity==null && frequency==null && description==null && isPrimary==null)
                throw new BusinessException(ErrorCode.INVALID);
            return new Input(inputVersion,Objects.requireNonNullElse(symptomName,s.symptomName()),
                    Objects.requireNonNullElse(presenceStatus,s.presenceStatus()),
                    bodyPart==null?s.bodyPart():bodyPart,duration==null?s.duration():duration,
                    severity==null?s.severity():severity,frequency==null?s.frequency():frequency,
                    description==null?s.description():description,isPrimary==null?s.isPrimary():isPrimary);
        }
    }
    record Confirmation(Integer inputVersion,List<Long> symptomIds) {}
    record State(int inputVersion,Integer confirmedVersion,List<Symptom> items,Risk risk) {}

    State state(Long session,Long actor) {
        var s=store.get(session,actor,false);
        return new State(s.inputVersion(),s.confirmedVersion(),store.symptoms(session),store.risk(session,s.inputVersion()));
    }

    private Long insert(Long session,Long message,Input data) {
        data.validate();
        Long id=IdWorker.getId();
        store.db.update("""
            INSERT INTO triage_symptom(id,session_id,message_id,symptom_name,presence_status,body_part,duration,
                severity,frequency,description,is_primary,source_type) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
            """,id,session,message,data.symptomName,data.presenceStatus,data.bodyPart,data.duration,data.severity,
                data.frequency,data.description,Boolean.TRUE.equals(data.isPrimary),message==null?"USER_INPUT":"AI_EXTRACTED");
        return id;
    }

    void extract(Long session,Long message,JsonNode items) {
        if (!items.isArray() || items.size()>25) throw new BusinessException(ErrorCode.AI_UNAVAILABLE);
        for (var item:items) {
            var data=store.json.convertValue(item,Input.class).validate();
            String name=data.symptomName();
            var prior=store.symptoms(session).stream().filter(s->s.symptomName().equals(name)).findFirst();
            if (prior.isPresent()) {
                var old=prior.get();
                if (!"AI_EXTRACTED".equals(old.sourceType())) continue;
                data=data.merge(old).validate();
                store.db.update("UPDATE triage_symptom SET deleted=1 WHERE id=?",old.symptomId());
            }
            insert(session,message,data);
        }
    }

    Map<String,Object> change(Long session,Long symptom,Long actor,Integer version,Input input) {
        var result=store.tx.<Map<String,Object>>execute(tx->{
            var s=store.get(session,actor,true);
            store.writable(s,version);
            var current=store.risk(session,s.inputVersion());
            if (current!=null && !current.routine())
                throw new BusinessException(ErrorCode.TRIAGE_STOP);
            int next=store.advance(s);
            if (input==null) {
                if (store.db.update("UPDATE triage_symptom SET deleted=1 WHERE id=? AND session_id=? AND deleted=0",
                        symptom,session)!=1) throw missing();
                return Map.of("deleted",true,"inputVersion",next);
            }
            Long id;
            if (symptom==null) id=insert(session,null,input);
            else {
                id=symptom;
                var old=store.symptoms(session).stream().filter(x->x.symptomId().equals(id)).findFirst().orElseThrow(TriageStore::missing);
                var v=input.merge(old).validate();
                store.db.update("""
                    UPDATE triage_symptom SET symptom_name=?,presence_status=?,body_part=?,duration=?,severity=?,
                    frequency=?,description=?,is_primary=?,source_type='USER_EDITED' WHERE id=?
                    """,v.symptomName,v.presenceStatus,v.bodyPart,v.duration,v.severity,v.frequency,v.description,v.isPrimary,id);
            }
            var row=store.symptoms(session).stream().filter(x->x.symptomId().equals(id)).findFirst().orElseThrow();
            return Map.of("symptom",row,"inputVersion",next);
        });
        if (!store.symptoms(session).isEmpty()) Thread.startVirtualThread(()->screen(session,actor,version+1));
        return result;
    }

    // No real identifiers, patient records or contact fields are sent to the provider.
    List<JsonNode> projection(Long session) {
        return store.symptoms(session).stream().map(row->{
            var node=store.json.valueToTree(row);
            ((com.fasterxml.jackson.databind.node.ObjectNode)node).remove(List.of("symptomId","sourceType","confirmed","symptomCode"));
            return node;
        }).toList();
    }
    private void screen(Long session,Long actor,int version) {
        JsonNode output=null;
        var evidence=RiskDetails.references(store.symptoms(session).stream()
                .filter(s->"PRESENT".equals(s.presenceStatus()) && !"AI_EXTRACTED".equals(s.sourceType()))
                .map(Symptom::symptomName).toList());
        try {
            var symptoms=projection(session);
            if (symptoms.isEmpty()) return;
            output=ai.structured(new AiService.Structured(UUID.randomUUID().toString(),
                    "TRIAGE_RISK","1",store.json.valueToTree(Map.of("symptoms",symptoms,"evidence",evidence,
                    "screeningHints",knowledge.screeningHints(symptoms.toString()))))).output();
        } catch (RuntimeException ignored) { /* null 表示筛查服务不可用 */ }
        JsonNode outcome=output;
        store.tx.executeWithoutResult(tx->{
            var current=store.get(session,actor,true);
            if (current.inputVersion()!=version || !current.status().equals("IN_PROGRESS")) return;
            if (outcome==null) failure(session,version,null);
            else recordRisk(session,version,null,outcome.path("riskLevel").asText(),null,outcome,evidence);
        });
    }
    Risk failure(Long id,int version,Long message) {
        return recordRisk(id,version,message,"UNKNOWN","SERVICE_UNAVAILABLE",null,List.of());
    }
    Risk recordRisk(Long id,int version,Long message,String level,String step,JsonNode output,List<RiskDetails.Evidence> evidence) {
        if (!Set.of("ROUTINE","UNKNOWN","URGENT","EMERGENCY").contains(level)) level="UNKNOWN";
        boolean ok=level.equals("ROUTINE");
        boolean urgent=level.equals("URGENT") || level.equals("EMERGENCY");
        String action=ok?"CONTINUE":urgent?"STOP_ROUTINE":"HANDOFF";
        String warning=switch(level) {
            case "ROUTINE" -> null;
            case "URGENT" -> "建议尽快到就近医院急诊分诊台接受现场评估，请勿等待普通门诊号源。";
            case "EMERGENCY" -> "请停止在线导诊，立即寻求现场急救或联系当地急救服务。";
            default -> "暂无法确认风险，请联系人工导诊。";
        };
        if (ok && "NEED_MORE_INFO".equals(step)) action="SHOW_WARNING";
        if ("SERVICE_UNAVAILABLE".equals(step)) warning="智能服务暂不可用，未完成风险筛查。请稍后重试或联系人工导诊。";
        Long riskId=IdWorker.getId();
        var details=RiskDetails.explain(level,step,output,evidence);
        store.db.update("""
            INSERT INTO triage_risk_record(id,session_id,input_version,message_id,risk_level,detection_source,warning_content,action_type,rule_code,risk_details)
            VALUES(?,?,?,?,?,?,?,?,?,?)
            """,riskId,id,version,message,level,level.equals("UNKNOWN")?"FALLBACK":"MODEL",warning,action,step,store.encode(details));
        if (urgent) store.db.update("UPDATE triage_session SET status='ESCALATED' WHERE id=?",id);
        return new Risk(riskId,level,action,warning,null,step,details);
    }
    Map<String,Object> confirm(Long id,Long actor,Confirmation input) {
        return store.tx.execute(tx->{
            var s=store.get(id,actor,true);
            store.writable(s,input.inputVersion);
            var rows=store.symptoms(id);
            if (rows.isEmpty() || input.symptomIds==null || rows.size()!=input.symptomIds.size() ||
                    !new HashSet<>(input.symptomIds).equals(new HashSet<>(rows.stream().map(Symptom::symptomId).toList())))
                throw changed();
            var risk=store.risk(id,s.inputVersion());
            if (risk==null) throw changed();
            if (!risk.routine()) throw new BusinessException(ErrorCode.TRIAGE_STOP);
            store.db.update("UPDATE triage_symptom SET confirmed=1,confirmed_at=? WHERE session_id=? AND deleted=0",now(),id);
            store.db.update("UPDATE triage_session SET confirmed_version=input_version WHERE id=?",id);
            return Map.of("confirmedVersion",s.inputVersion(),"confirmedCount",rows.size());
        });
    }
    Map<String,Object> acknowledge(Long id,Long actor) {
        store.get(store.parent("triage_risk_record",id),actor,false);
        store.db.update("UPDATE triage_risk_record SET acknowledged_at=? WHERE id=? AND acknowledged_at IS NULL",now(),id);
        var when=store.db.queryForObject("SELECT acknowledged_at FROM triage_risk_record WHERE id=?",
                java.time.LocalDateTime.class,id);
        return Map.of("riskRecordId",id,"acknowledgedAt",when.toInstant(java.time.ZoneOffset.UTC));
    }
}
