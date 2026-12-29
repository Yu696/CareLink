package com.carelink.li.mapper;

import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface ExamLineMapper {
    record Device(long equipmentId, long doctorId, long departmentId, String state, String location) {}
    sealed interface Operator permits Staff, TriageOperator {
        long departmentId();
        Object identity();
        String caller();
        default boolean authorized(ExamLineMapper line) {
            return this instanceof Staff s ? s.equals(line.lockStaff(s.doctorId())) :
                    this instanceof TriageOperator t && Long.valueOf(t.doctorId()).equals(line.lockAllScope(t.doctorId()));
        }
    }
    record Staff(long doctorId, long departmentId) implements Operator {
        public Long identity() { return doctorId; }
        public String caller() { return "EXAM:" + doctorId; }
    }
    record TriageOperator(long item, long departmentId, long doctorId) implements Operator {
        public String caller() { return "TRIAGE:" + doctorId; }
        public String identity() { return caller(); }
    }

    String ALL_SCOPE = "SELECT doctor_id FROM exam_doctor WHERE doctor_id=#{id} AND on_duty=1 AND triage_scope='ALL'";
    @Select(ALL_SCOPE)
    Long allScope(long id);

    @Select(ALL_SCOPE + " FOR SHARE")
    Long lockAllScope(long id);

    @Select("SELECT doctor_id, department_id FROM exam_doctor WHERE doctor_id=#{id} AND on_duty=1")
    Staff staff(long id);

    @Select("SELECT doctor_id, department_id FROM exam_doctor WHERE doctor_id=#{id} AND on_duty=1 FOR SHARE")
    Staff lockStaff(long id);

    @Select("""
            SELECT t.department_id FROM medical_technology t JOIN exam_execution x ON t.id=x.medical_technology_id
            WHERE x.exam_request_id=#{id}
            """)
    Long department(long id);

    String CANDIDATES = """
            SELECT m.id AS equipment_id, m.duty_doctor_id AS doctor_id, m.department_id,
                   m.equip_state AS state, m.location
            FROM medical_technology t JOIN tech_equipment_rel r ON r.medical_technology_id=t.id
            JOIN medical_equipment m ON m.id=r.equipment_id
            JOIN exam_doctor d ON d.doctor_id=m.duty_doctor_id AND d.department_id=m.department_id
            WHERE t.id=#{tech} AND t.enabled=1 AND r.enabled=1 AND m.enabled=1
              AND t.department_id=m.department_id AND t.required_equip_type=m.equip_type
              AND m.on_duty=1 AND d.on_duty=1 AND m.equip_state IN ('IDLE','BUSY')
            ORDER BY m.id
            """;

    @Select(CANDIDATES)
    List<Device> candidates(long tech);

    @Select(CANDIDATES + " FOR UPDATE")
    List<Device> lockCandidates(long tech);

    @Select("""
            SELECT id AS equipment_id, duty_doctor_id AS doctor_id, department_id, equip_state AS state, location
            FROM medical_equipment WHERE id=#{id} AND enabled=1 AND on_duty=1 AND duty_doctor_id IS NOT NULL
            FOR UPDATE
            """)
    Device lockDevice(long id);

    // 待撤销的任务保留现场供沈组核对，不占用设备或阻塞正常队首。
    String ACTIVE = """
            NOT EXISTS (SELECT 1 FROM idempotency_record v WHERE v.caller='LI-EXAM'
            AND v.action='MOVE-VERSION' AND v.idempotency_key=CAST(q.exam_request_id AS CHAR)
            AND v.request_hash LIKE 'H%')
            """;

    @Select("SELECT COUNT(*) FROM exam_queue q WHERE equipment_id=#{id} "
            + "AND queue_state IN ('WAITING','CALLING','SERVING') AND " + ACTIVE)
    int load(long id);

    @Select("SELECT COUNT(*) FROM exam_queue q WHERE equipment_id=#{id} "
            + "AND queue_state IN ('CALLING','SERVING') AND " + ACTIVE)
    int occupied(long id);

    @Select("SELECT exam_request_id FROM exam_queue q WHERE equipment_id=#{id} AND queue_state='WAITING' AND "
            + ACTIVE + """
             AND NOT EXISTS (SELECT 1 FROM exam_queue busy WHERE busy.patient_id=q.patient_id
                 AND busy.queue_state IN ('CALLING','SERVING'))
             ORDER BY COALESCE(call_time,check_in_time),queue_number,id LIMIT 1
            """)
    Long next(long id);

    @Select("""
            SELECT COUNT(*) FROM exam_queue WHERE patient_id=#{patient}
              AND exam_request_id != #{request} AND queue_state IN ('CALLING','SERVING')
            """)
    int busyElsewhere(@Param("patient") long patient, @Param("request") long request);

    // 以稳定的现有目录行作为事务互斥点，不改目录数据。
    @Select("SELECT id FROM medical_technology ORDER BY id LIMIT 1 FOR UPDATE")
    Long lockNumberSource();

    @Select("SELECT id FROM medical_technology WHERE department_id=#{dept} ORDER BY id LIMIT 1 FOR UPDATE")
    Long lockDepartment(long dept);

    @Select("""
            SELECT COALESCE(MAX(q.queue_number),0)+1 FROM exam_queue q
            JOIN exam_execution x ON x.exam_request_id=q.exam_request_id
            WHERE x.medical_technology_id=#{tech} AND q.check_in_time >= #{start} AND q.check_in_time < #{end}
            """)
    int nextNumber(@Param("tech") long tech, @Param("start") java.time.Instant start,
                   @Param("end") java.time.Instant end);

    @Select("""
            SELECT request_hash FROM idempotency_record WHERE caller='LI-EXAM'
            AND action='MOVE-VERSION' AND idempotency_key=#{request}
            """)
    String revision(String request);

    static String syncKey(long request, String revision) {
        return "ASSIGNED-" + request + (revision == null ? "" : "-" + revision);
    }

    @Update("""
            UPDATE exam_execution SET exam_state='CHECKED_IN'
            WHERE exam_request_id=#{id} AND exam_state='PAID' AND cancelled=0 AND pay_status='PAID'
            """)
    int checkIn(long id);

    @Update("""
            UPDATE exam_queue SET queue_state='CALLING',call_time=CURRENT_TIMESTAMP(3),caller_doctor_id=#{doctor}
            WHERE exam_request_id=#{id} AND queue_state='WAITING' AND equipment_id=#{equipment}
            """)
    int call(@Param("id") long id, @Param("equipment") long equipment, @Param("doctor") long doctor);

    @Select("""
            SELECT COUNT(*) FROM idempotency_record WHERE caller='LI-EXAM'
            AND action='SH-EXAM-05-ASSIGNED' AND idempotency_key=#{key} AND response_body IS NOT NULL
            """)
    int acknowledged(String key);

    @Insert("""
            INSERT INTO idempotency_record(id,caller,action,idempotency_key,request_hash,response_body)
            VALUES(#{id},'LI-EXAM','SH-EXAM-05-ASSIGNED',#{key},#{digest},'true')
            """)
    void markConfirmed(@Param("id") long id, @Param("key") String key, @Param("digest") String digest);
    @Select("""
            SELECT COUNT(*)>0 AND COUNT(*)=SUM(registration_id=#{reg} AND patient_id=#{patient})
            FROM exam_execution WHERE exam_order_id=#{order}
            """)
    boolean authorizedOrder(@Param("order") long order,@Param("reg") long registration,@Param("patient") long patient);

    // 共享分诊按仪器在岗标记选机。有脏数据时在发出回写前拒绝，避免指派给离岗人员。
    @Select("""
            SELECT COUNT(*) FROM medical_technology t JOIN tech_equipment_rel r ON r.medical_technology_id=t.id
            JOIN medical_equipment m ON m.id=r.equipment_id AND m.department_id=t.department_id
            LEFT JOIN exam_doctor d ON d.doctor_id=m.duty_doctor_id AND d.department_id=m.department_id
            WHERE t.id=#{tech} AND r.enabled=1 AND m.enabled=1 AND m.on_duty=1
              AND m.equip_state IN ('IDLE','BUSY') AND m.equip_type=t.required_equip_type
              AND (d.doctor_id IS NULL OR d.on_duty=0)
            """)
    int unstaffedCandidates(long tech);
}
