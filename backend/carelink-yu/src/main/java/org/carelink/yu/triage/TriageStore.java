package org.carelink.yu.triage;

import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import java.sql.*;
import lombok.RequiredArgsConstructor;
import org.carelink.common.*;
import org.carelink.yu.patient.service.PatientService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@RequiredArgsConstructor
class TriageStore {
    final JdbcTemplate db;
    final TransactionTemplate tx;
    final ObjectMapper json;
    private final PatientService patients;

    record Session(Long sessionId,String sessionNo,Long patientId,String title,String status,int currentRound,
                   int inputVersion,Integer confirmedVersion,Long latestResultId,Instant lastMessageTime,Instant createTime) {}
    record Symptom(Long symptomId,String symptomCode,String symptomName,String presenceStatus,String bodyPart,
                   String duration,String severity,String frequency,String description,boolean isPrimary,
                   String sourceType,boolean confirmed) {}
    record Message(Long messageId,int sequenceNo,String role,String messageType,String content,
                   JsonNode extraData,String status,String errorCode,Instant createTime) {}
    record Risk(Long riskRecordId,String riskLevel,String actionType,String warningContent,Instant acknowledgedAt,String nextStep,
                @com.fasterxml.jackson.annotation.JsonUnwrapped RiskDetails details) {
        boolean routine() { return "ROUTINE".equals(riskLevel) && "CONTINUE".equals(actionType); }
    }
    static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }
    static Instant instant(ResultSet rs,String field) throws SQLException {
        var time=rs.getObject(field,LocalDateTime.class);
        return time==null?null:time.toInstant(ZoneOffset.UTC);
    }
    static BusinessException missing() { return new BusinessException(ErrorCode.COMMON_NOT_FOUND); }
    static BusinessException changed() { return new BusinessException(ErrorCode.TRIAGE_CHANGED); }
    String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception e) { throw new BusinessException(ErrorCode.INTERNAL); }
    }
    JsonNode parse(String value) {
        if (value==null) return null;
        try { return json.readTree(value); }
        catch (Exception e) { throw new BusinessException(ErrorCode.INTERNAL); }
    }
    Session session(ResultSet r,int n) throws SQLException {
        return new Session(r.getLong("id"),r.getString("session_no"),r.getLong("patient_id"),
                r.getString("title"),r.getString("status"),r.getInt("current_round"),r.getInt("input_version"),
                r.getObject("confirmed_version",Integer.class),r.getObject("latest_result_id",Long.class),
                instant(r,"last_message_time"),instant(r,"create_time"));
    }
    void authorize(Long actor,Long patient) {
        if (!patients.verifyAccess(actor,patient,"TRIAGE").allowed()) throw new BusinessException(ErrorCode.PATIENT_NOT_RELATED);
    }
    Session get(Long id,Long actor,boolean lock) {
        var s=db.query("SELECT * FROM triage_session WHERE id=? AND user_id=?"+(lock?" FOR UPDATE":""),
                this::session,id,actor).stream().findFirst().orElseThrow(TriageStore::missing);
        authorize(actor,s.patientId);
        return s;
    }
    Long parent(String table,Long id) {
        return db.query("SELECT session_id FROM "+table+" WHERE id=?",(r,n)->r.getLong(1),id)
                .stream().findFirst().orElseThrow(TriageStore::missing);
    }
    void writable(Session s,Integer version) {
        if (version==null || s.inputVersion!=version) throw changed();
        if (Set.of("CLOSED","EXPIRED","ESCALATED").contains(s.status)) throw new BusinessException(ErrorCode.TRIAGE_STOP);
        if (s.status.equals("ANALYZING") || db.queryForObject(
                "SELECT COUNT(*) FROM triage_message WHERE session_id=? AND status='GENERATING'",Integer.class,s.sessionId)>0)
            throw changed();
    }
    List<Symptom> symptoms(Long id) {
        return db.query("""
            SELECT * FROM triage_symptom WHERE session_id=? AND deleted=0 ORDER BY id
            """,(r,n)->new Symptom(r.getLong("id"),r.getString("symptom_code"),r.getString("symptom_name"),
                r.getString("presence_status"),r.getString("body_part"),r.getString("duration"),r.getString("severity"),
                r.getString("frequency"),r.getString("description"),r.getBoolean("is_primary"),r.getString("source_type"),
                r.getBoolean("confirmed")),id);
    }
    Message message(ResultSet r,int n) throws SQLException {
        return new Message(r.getLong("id"),r.getInt("sequence_no"),r.getString("role"),r.getString("message_type"),
                r.getString("content"),parse(r.getString("extra_data")),r.getString("status"),r.getString("error_code"),
                instant(r,"create_time"));
    }
    Risk risk(Long session,int version) {
        return db.query("""
            SELECT * FROM triage_risk_record WHERE session_id=? AND input_version=? ORDER BY id DESC LIMIT 1
            """,(r,n)->new Risk(r.getLong("id"),r.getString("risk_level"),r.getString("action_type"),
                r.getString("warning_content"),instant(r,"acknowledged_at"),r.getString("rule_code"),
                json.convertValue(parse(r.getString("risk_details")),RiskDetails.class)),session,version).stream().findFirst().orElse(null);
    }
    int advance(Session s) {
        db.update("UPDATE triage_symptom SET confirmed=0,confirmed_at=NULL WHERE session_id=? AND deleted=0",s.sessionId);
        db.update("UPDATE triage_result SET result_status='SUPERSEDED' WHERE session_id=? AND result_status='READY'",s.sessionId);
        db.update("""
            UPDATE triage_session SET input_version=input_version+1, confirmed_version=NULL, status='IN_PROGRESS',
            latest_result_id=NULL, version=version+1 WHERE id=?
            """,s.sessionId);
        return s.inputVersion+1;
    }
    void stop(Long id) {
        db.update("UPDATE triage_message SET status='STOPPED' WHERE session_id=? AND status='GENERATING'",id);
        db.update("UPDATE triage_result SET result_status='SUPERSEDED' WHERE session_id=? AND result_status='GENERATING'",id);
        db.update("UPDATE triage_session SET status='CLOSED',end_time=?,version=version+1 WHERE id=?",now(),id);
    }
}
