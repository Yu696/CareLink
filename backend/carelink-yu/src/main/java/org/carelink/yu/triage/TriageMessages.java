package org.carelink.yu.triage;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import lombok.RequiredArgsConstructor;
import org.carelink.common.*;
import org.carelink.yu.ai.*;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import static org.carelink.yu.triage.TriageStore.*;

@Service
@RequiredArgsConstructor
class TriageMessages {
    private final TriageStore store;
    private final TriageInputs inputs;
    private final TriageKnowledge knowledge;
    private final AiService ai;
    private static final Map<String,String> QUESTIONS=Map.of(
            "DURATION","这种不适从什么时候开始，持续多久了？",
            "LOCATION","最明显的不适具体在哪个部位？",
            "SEVERITY","目前的不适程度如何，是否影响日常活动？",
            "ASSOCIATED","还有哪些同时出现的不适？如果没有，请回复“没有”。");
    private static final int MAX_QUESTIONS=3;
    record Send(String clientMessageId,String content) {}
    record Accepted(Long sessionId,Long userMessageId,Long assistantMessageId,String status,int inputVersion,String streamUrl) {}
    private record Event(String name,Object value) {}
    private final ConcurrentMap<Long,List<Event>> events=new ConcurrentHashMap<>();

    Map<String,Object> page(Long session,Long actor,int after,int size) {
        store.get(session,actor,false);
        if (size<1 || size>100 || after<0) throw new BusinessException(ErrorCode.INVALID);
        var rows=store.db.query("SELECT * FROM triage_message WHERE session_id=? AND sequence_no>? ORDER BY sequence_no LIMIT ?",
                store::message,session,after,size+1);
        var items=rows.subList(0,Math.min(size,rows.size()));
        return Map.of("items",items,"nextSequenceNo",items.isEmpty()?after:items.getLast().sequenceNo(),"hasMore",rows.size()>size);
    }
    Accepted send(Long id,Long actor,Send input) {
        if (input.content==null || input.content.isBlank() || input.content.length()>2000 ||
                input.clientMessageId==null || input.clientMessageId.isBlank() || input.clientMessageId.length()>64)
            throw new BusinessException(ErrorCode.INVALID);
        Long reply=IdWorker.getId();
        var result=store.tx.execute(tx->{
            var s=store.get(id,actor,true);
            var existing=store.db.query("""
                SELECT a.id,a.content,a.extra_data,b.id AS reply FROM triage_message a
                JOIN triage_message b ON b.reply_to_id=a.id
                WHERE a.session_id=? AND a.client_message_id=?
                """,(r,n)->{
                    if (!input.content.equals(r.getString("content"))) throw new BusinessException(ErrorCode.COMMON_CONFLICT);
                    return accepted(id,r.getLong("id"),r.getLong("reply"),store.parse(r.getString("extra_data")).path("inputVersion").asInt());
                },id,input.clientMessageId);
            if (!existing.isEmpty()) return existing.getFirst();
            store.writable(s,s.inputVersion());
            var previous=store.risk(id,s.inputVersion());
            if (previous!=null && "HANDOFF".equals(previous.actionType()) && !"SERVICE_UNAVAILABLE".equals(previous.nextStep()))
                throw new BusinessException(ErrorCode.TRIAGE_STOP);
            int version=store.advance(s);
            int seq=s.currentRound()*2+1;
            Long user=IdWorker.getId();
            store.db.update("""
                INSERT INTO triage_message(id,session_id,client_message_id,sequence_no,role,message_type,content,status,extra_data)
                VALUES(?,?,?,?,'USER','TEXT',?,'COMPLETED',?)
                """,user,id,input.clientMessageId,seq,input.content,store.encode(Map.of("inputVersion",version)));
            store.db.update("""
                INSERT INTO triage_message(id,session_id,sequence_no,reply_to_id,role,message_type,ai_request_id)
                VALUES(?,?,?,?,'ASSISTANT','QUESTION',?)
                """,reply,id,seq+1,user,"follow-"+reply);
            store.db.update("UPDATE triage_session SET current_round=current_round+1,last_message_time=? WHERE id=?",now(),id);
            return accepted(id,user,reply,version);
        });
        if (reply.equals(result.assistantMessageId)) {
            List<Event> stream=Collections.synchronizedList(new ArrayList<>());
            events.put(reply,stream);
            Thread.startVirtualThread(()->generate(result,actor,input.content,stream));
        }
        return result;
    }
    private Accepted accepted(Long id,Long user,Long reply,int version) {
        return new Accepted(id,user,reply,"GENERATING",version,"/api/v1/triage/messages/"+reply+"/stream");
    }
    private void generate(Accepted job,Long actor,String content,List<Event> stream) {
        Long id=job.sessionId, reply=job.assistantMessageId;
        try {
            var history=store.db.query("""
                SELECT role,content FROM triage_message WHERE session_id=? AND status='COMPLETED'
                AND message_type<>'RISK_WARNING' ORDER BY sequence_no DESC LIMIT 12
                """,(r,n)->new DeepSeekClient.Message(r.getString(1).toLowerCase(Locale.ROOT),r.getString(2)),id);
            Collections.reverse(history);
            var statements=history.reversed().stream().filter(m->"user".equals(m.role())).map(DeepSeekClient.Message::content).toList();
            var evidence=RiskDetails.references(statements);
            var data=Map.of("text",content,"context",history,"priorSymptoms",inputs.projection(id),
                    "evidence",evidence,"screeningHints",knowledge.screeningHints(String.join("。",statements)));
            var extracted=ai.structured(new AiService.Structured("extract-"+reply,"TRIAGE_EXTRACT","1",store.json.valueToTree(data))).output();
            String level=extracted.path("riskLevel").asText();
            String field=extracted.path("followUp").asText("");
            String question="ROUTINE".equals(level)?QUESTIONS.get(field):null;
            var risk=store.tx.execute(tx->{
                active(job,actor);
                String screened=level;
                if ("ROUTINE".equals(level) && !"NONE".equals(field) && question==null) screened="UNKNOWN";
                if (question!=null && store.db.queryForObject("""
                        SELECT COUNT(*) FROM triage_risk_record WHERE session_id=? AND rule_code='NEED_MORE_INFO'
                        """,Integer.class,id)>=MAX_QUESTIONS) screened="UNKNOWN";
                boolean ask=question!=null && "ROUTINE".equals(screened);
                var outcome=inputs.recordRisk(id,job.inputVersion,job.userMessageId,screened,
                        ask?"NEED_MORE_INFO":null,extracted,evidence);
                if (ask || outcome.routine()) inputs.extract(id,job.userMessageId,extracted.path("symptoms"));
                if (ask) {
                    store.db.update("""
                        UPDATE triage_message SET status='COMPLETED',content=?,extra_data=?
                        WHERE id=? AND status='GENERATING'
                        """,question,store.encode(outcome),reply);
                    return outcome;
                }
                if (!outcome.routine()) {
                    store.db.update("""
                        UPDATE triage_message SET status='COMPLETED',message_type='RISK_WARNING',content=?,extra_data=?
                        WHERE id=? AND status='GENERATING'
                        """,outcome.warningContent(),store.encode(outcome),reply);
                }
                return outcome;
            });
            if ("NEED_MORE_INFO".equals(risk.nextStep()))
                stream.add(new Event("delta",Map.of("messageId",reply,"text",question)));
            else if (!risk.routine()) stream.add(new Event("risk",risk));
            else {
                var text=new StringBuilder();
                ai.stream(new AiService.Chat("follow-"+reply,"TRIAGE_FOLLOWUP",history,null),chunk->{
                    if (events.get(reply)!=stream) throw changed();
                    text.append(chunk);
                    stream.add(new Event("delta",Map.of("messageId",reply,"text",chunk)));
                });
                store.tx.executeWithoutResult(tx->{
                    active(job,actor);
                    store.db.update("UPDATE triage_message SET status='COMPLETED',content=? WHERE id=? AND status='GENERATING'",
                            text.toString(),reply);
                });
            }
            stream.add(new Event("done",Map.of("messageId",reply,"inputVersion",job.inputVersion)));
        } catch (RuntimeException e) {
            store.tx.executeWithoutResult(tx->{
                store.db.queryForList("SELECT id FROM triage_session WHERE id=? FOR UPDATE",id);
                int n=store.db.update("UPDATE triage_message SET status='FAILED',error_code='41008' WHERE id=? AND status='GENERATING'",reply);
                if (n==1) inputs.failure(id,job.inputVersion,job.userMessageId);
            });
            stream.add(error(reply));
        } finally {
            CompletableFuture.delayedExecutor(90,TimeUnit.SECONDS).execute(()->events.remove(reply,stream));
        }
    }

    private void active(Accepted job,Long actor) {
        var s=store.get(job.sessionId,actor,true);
        if (s.inputVersion()!=job.inputVersion || !"IN_PROGRESS".equals(s.status())) throw changed();
    }
    void stop(Long session) {
        for (Long id:store.db.queryForList("SELECT id FROM triage_message WHERE session_id=? AND status='GENERATING'",Long.class,session)) {
            var stream=events.remove(id);
            if (stream!=null) stream.add(error(id));
        }
        store.stop(session);
    }
    private Event error(Long id) { return new Event("error",Map.of("messageId",id,"code",41008,"recover","T009")); }

    SseEmitter subscribe(Long id,Long actor,int last) {
        store.get(store.parent("triage_message",id),actor,false);
        var msg=store.db.query("SELECT * FROM triage_message WHERE id=? AND role='ASSISTANT'",store::message,id)
                .stream().findFirst().orElseThrow(TriageStore::missing);
        if (last<0) throw new BusinessException(ErrorCode.INVALID);
        var emitter=new SseEmitter(195000L);
        var live=events.get(id);
        Thread.startVirtualThread(()->{
            try {
                int cursor=last;
                if (live==null) {
                    if (last!=0 || !msg.status().equals("COMPLETED")) push(emitter,1,error(id));
                    else {
                        push(emitter,1,msg.messageType().equals("RISK_WARNING")?new Event("risk",msg.extraData()):
                                new Event("delta",Map.of("messageId",id,"text",msg.content())));
                        push(emitter,2,new Event("done",Map.of("messageId",id)));
                    }
                } else {
                    long end=System.nanoTime()+185_000_000_000L;
                    while (System.nanoTime()<end) {
                        if (cursor<live.size()) {
                            Event event=live.get(cursor++);
                            push(emitter,cursor,event);
                            if (terminal(event)) return;
                        } else if (cursor>0 && (cursor>live.size() || terminal(live.get(cursor-1)))) {
                            push(emitter,cursor+1,error(id));
                            return;
                        } else Thread.sleep(80);
                    }
                    push(emitter,cursor+1,error(id));
                }
            } catch (IOException | InterruptedException | IllegalStateException ignored) {
                // Disconnecting a subscriber never restarts the model.
            } finally { emitter.complete(); }
        });
        return emitter;
    }
    private boolean terminal(Event event) { return event.name.equals("done") || event.name.equals("error"); }
    private void push(SseEmitter emitter,int n,Event event) throws IOException {
        emitter.send(SseEmitter.event().id(String.valueOf(n)).name(event.name).data(event.value,MediaType.APPLICATION_JSON));
    }
}
