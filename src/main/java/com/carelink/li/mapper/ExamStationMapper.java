package com.carelink.li.mapper;

import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.util.List;

@Mapper
public interface ExamStationMapper {
    record Machine(String equipmentId, String name, String state, boolean onDuty, String location, long waitingCount) {}
    record Entry(String examRequestId, String registrationId, String itemName, String equipmentId,
                 int queueNumber, String queueState, String examState, Instant checkInTime, Instant callTime) {}

    @Select("""
            SELECT CAST(m.id AS CHAR) equipment_id,m.equip_name name,m.equip_state state,m.on_duty,m.location,
              (SELECT COUNT(*) FROM exam_queue q WHERE q.equipment_id=m.id AND q.queue_state='WAITING' AND
            """ + ExamLineMapper.ACTIVE + """
              ) waiting_count
            FROM medical_equipment m WHERE m.enabled=1 AND m.duty_doctor_id=#{doctor}
              AND m.department_id=#{dept} ORDER BY m.id
            """)
    List<Machine> machines(@Param("doctor") long doctor, @Param("dept") long dept);

    @Select("""
            SELECT CAST(x.exam_request_id AS CHAR) exam_request_id,CAST(x.registration_id AS CHAR) registration_id,
                   x.item_name,CAST(q.equipment_id AS CHAR) equipment_id,q.queue_number,q.queue_state,
                   x.exam_state,q.check_in_time,q.call_time
            FROM exam_queue q JOIN exam_execution x ON x.exam_request_id=q.exam_request_id
            JOIN medical_equipment m ON m.id=q.equipment_id AND x.equipment_id=m.id
            JOIN medical_technology t ON t.id=x.medical_technology_id AND t.department_id=m.department_id
            WHERE m.department_id=#{dept} AND x.cancelled=0
              AND (#{equipment} IS NULL OR m.id=#{equipment})
              AND
            """ + ExamLineMapper.ACTIVE + """
              AND ((#{view}='HISTORY' AND q.queue_state='DONE' AND x.executor_doctor_id=#{doctor})
                OR (m.duty_doctor_id=#{doctor} AND (
                    (#{view}='WAITING' AND q.queue_state='WAITING')
                    OR (#{view}='CURRENT' AND q.queue_state IN ('CALLING','SERVING') AND q.caller_doctor_id=#{doctor}))))
            ORDER BY q.finish_time DESC,COALESCE(q.call_time,q.check_in_time),q.queue_number,q.id LIMIT #{size} OFFSET #{offset}
            """)
    List<Entry> entries(@Param("doctor") long doctor, @Param("dept") long dept,
                        @Param("equipment") Long equipment, @Param("view") String view,
                        @Param("size") int size, @Param("offset") long offset);

    @Update("""
            UPDATE exam_queue SET queue_state=IF(#{skip},'WAITING','CALLING'),
              call_time=CURRENT_TIMESTAMP(3),caller_doctor_id=IF(#{skip},NULL,caller_doctor_id)
            WHERE exam_request_id=#{request} AND queue_state='CALLING' AND caller_doctor_id=#{doctor}
            """)
    int respond(@Param("request") long request, @Param("doctor") long doctor, @Param("skip") boolean skip);

    @Select("""
            SELECT id FROM medical_equipment WHERE id=#{equipment} AND enabled=1
            AND duty_doctor_id=#{doctor} AND department_id=#{dept} FOR UPDATE
            """)
    Long owned(@Param("equipment") long equipment, @Param("doctor") long doctor, @Param("dept") long dept);

    @Update("""
            UPDATE medical_equipment SET
              equip_state=CASE WHEN #{event}='REPAIR' THEN 'MAINTENANCE'
                               WHEN #{event}='RESTORE' AND equip_state='MAINTENANCE' THEN 'IDLE'
                               ELSE equip_state END,
              on_duty=CASE WHEN #{event}='LEAVE' THEN 0 WHEN #{event}='RETURN' THEN 1 ELSE on_duty END
            WHERE id=#{equipment}
            """)
    int event(@Param("equipment") long equipment, @Param("event") String event);

    @Select("""
            SELECT exam_request_id FROM exam_queue q WHERE equipment_id=#{equipment}
              AND queue_state IN ('WAITING','CALLING') AND
            """ + ExamLineMapper.ACTIVE + """
              ORDER BY COALESCE(call_time,check_in_time),queue_number,id
            """)
    List<Long> affected(long equipment);

    record Pending(String examOrderId, String examRequestId, String reason, boolean started) {}

    @Select("""
            SELECT CAST(x.exam_order_id AS CHAR) exam_order_id,CAST(x.exam_request_id AS CHAR) exam_request_id,
                SUBSTRING(v.request_hash,3) reason,
                EXISTS(SELECT 1 FROM exam_execution a WHERE a.exam_order_id=x.exam_order_id
                       AND a.exam_state IN ('EXECUTING','DONE')) started
            FROM exam_execution x JOIN medical_technology t ON t.id=x.medical_technology_id
            JOIN idempotency_record v ON v.caller='LI-EXAM' AND v.action='MOVE-VERSION'
                AND v.idempotency_key=CAST(x.exam_request_id AS CHAR) AND v.request_hash LIKE 'H:%'
            WHERE t.department_id=#{dept} AND x.cancelled=0 ORDER BY x.exam_request_id
            """)
    List<Pending> pending(long dept);

    @Select("SELECT COUNT(*) FROM exam_queue WHERE equipment_id=#{equipment} AND queue_state='SERVING'")
    int serving(long equipment);

    @Update("""
            UPDATE exam_execution SET equipment_id=NULL,assign_reason=NULL,exam_state='CHECKED_IN'
            WHERE exam_request_id=#{request} AND exam_state='ASSIGNED' AND cancelled=0 AND pay_status='PAID'
            """)
    int resetTask(@Param("request") long request);

    @Update("""
            UPDATE exam_queue SET equipment_id=NULL,caller_doctor_id=NULL,
              call_time=IF(queue_state='CALLING',NULL,call_time),queue_state='WAITING'
            WHERE exam_request_id=#{request} AND queue_state IN ('WAITING','CALLING')
            """)
    int resetQueue(@Param("request") long request);

    // 复用现有持久化幂等记录。即使 A → B → A，第三次分配也必须重新获确认。
    @Insert("""
            INSERT INTO idempotency_record(id,caller,action,idempotency_key,request_hash)
            VALUES(#{id},'LI-EXAM','MOVE-VERSION',#{request},#{version})
            ON DUPLICATE KEY UPDATE request_hash=#{version}
            """)
    void revision(@Param("id") long id, @Param("request") String request, @Param("version") String version);

    @Select("""
            SELECT COUNT(*) FROM exam_execution WHERE exam_order_id=#{order}
              AND exam_state IN ('EXECUTING','DONE')
            """)
    int started(long order);
}
