package com.carelink.li.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

/** 先分页取总单，再查授权范围内分项，避免按行分页拆散同一总单。 */
public interface ExamTriageMapper {
    record OrderKey(long patientId, long registrationId, long examOrderId) {}
    record Row(long examRequestId, String itemName, String examState, String queueState,
               String equipmentName, Integer queueNumber, Instant checkInTime, String holdReason) {}

    String SCOPE = """
            FROM exam_execution x JOIN medical_technology t ON t.id=x.medical_technology_id
            WHERE (#{dept} IS NULL OR t.department_id=#{dept}) AND x.cancelled=0 AND x.pay_status='PAID'
            """;

    @Select("SELECT x.patient_id,x.registration_id,x.exam_order_id " + SCOPE + """
            AND (#{patient} IS NULL OR x.patient_id=#{patient})
            GROUP BY x.patient_id,x.registration_id,x.exam_order_id
            HAVING (#{pending}=0 OR SUM(x.exam_state IN ('PAID','CHECKED_IN'))>0)
            ORDER BY MAX(x.created_at) DESC,x.exam_order_id DESC LIMIT 9 OFFSET #{offset}
            """)
    List<OrderKey> orders(@Param("dept") Long dept, @Param("patient") Long patient,
                          @Param("pending") boolean pending, @Param("offset") long offset);

    @Select("""
            SELECT x.exam_request_id,x.item_name,x.exam_state,q.queue_state,m.equip_name AS equipment_name,
                   q.queue_number,q.check_in_time,SUBSTRING(v.request_hash,3) AS hold_reason
            FROM exam_execution x JOIN medical_technology t ON t.id=x.medical_technology_id
            LEFT JOIN exam_queue q ON q.exam_request_id=x.exam_request_id
            LEFT JOIN medical_equipment m ON m.id=q.equipment_id
            LEFT JOIN idempotency_record v ON v.caller='LI-EXAM' AND v.action='MOVE-VERSION'
              AND v.idempotency_key=CAST(x.exam_request_id AS CHAR) AND v.request_hash LIKE 'H:%'
            WHERE (#{dept} IS NULL OR t.department_id=#{dept}) AND x.cancelled=0 AND x.pay_status='PAID'
              AND x.patient_id=#{key.patientId} AND x.registration_id=#{key.registrationId}
              AND x.exam_order_id=#{key.examOrderId}
            ORDER BY x.exam_request_id
            """)
    List<Row> items(@Param("dept") Long dept, @Param("key") OrderKey key);
}
