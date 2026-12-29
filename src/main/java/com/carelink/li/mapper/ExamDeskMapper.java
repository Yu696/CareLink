package com.carelink.li.mapper;

import org.apache.ibatis.annotations.*;
import java.time.*;
import java.util.List;

/** 以缴费单及检查总单双向唯一绑定，分项仍由 exam_execution 维护。 */
@Mapper
public interface ExamDeskMapper {
    record Bill(long patientId, long registrationId, long examOrderId, String payOrderNo) {}
    record Entry(long id, long patientId, long registrationId, long examOrderId, String payOrderNo,
                 LocalDate queueDate, int queueNumber, Instant checkInTime, String triageStatus,
                 String submitStatus, long version) {
        public Bill bill() { return new Bill(patientId, registrationId, examOrderId, payOrderNo); }
    }
    record Part(long examRequestId, String itemName, String examState, String queueState,
                String equipmentName, Integer queueNumber, Instant checkInTime, String holdReason,
                String examResult, String executor, Instant finishTime, boolean confirmed) {
        public boolean ready() { return "PAID".equals(examState) || "CHECKED_IN".equals(examState); }
        public boolean complete() {
            return "DONE".equals(examState) && confirmed && examResult != null && !examResult.isBlank();
        }
    }

    @Select("""
        SELECT x.patient_id,x.registration_id,x.exam_order_id,x.pay_order_no
        FROM exam_execution x LEFT JOIN exam_triage_queue d ON d.exam_order_id=x.exam_order_id
        WHERE d.id IS NULL AND x.cancelled=0 AND x.pay_status='PAID' AND x.exam_order_id>#{after}
        GROUP BY x.exam_order_id,x.patient_id,x.registration_id,x.pay_order_no
        ORDER BY x.exam_order_id LIMIT 24
        """)
    List<Bill> candidates(long after);

    String MATCH = """
        x.patient_id=#{b.patientId} AND x.registration_id=#{b.registrationId}
        AND x.exam_order_id=#{b.examOrderId} AND x.pay_order_no=#{b.payOrderNo}
        AND x.pay_status='PAID' AND x.cancelled=0
        """;
    @Select("""
        SELECT x.exam_request_id,x.item_name,x.exam_state,q.queue_state,m.equip_name,q.queue_number,
          q.check_in_time,substring(v.request_hash,3),x.exam_result,cast(x.executor_doctor_id as char),
          x.finish_time,(x.result_file_id IS NOT NULL AND x.finish_time IS NOT NULL AND r.response_body IS NOT NULL)
        FROM exam_execution x
        LEFT JOIN exam_queue q ON q.exam_request_id=x.exam_request_id
        LEFT JOIN medical_equipment m ON m.id=q.equipment_id
        LEFT JOIN idempotency_record v ON v.caller='LI-EXAM' AND v.action='MOVE-VERSION'
           AND v.idempotency_key=cast(x.exam_request_id as char) AND v.request_hash LIKE 'H:%'
        LEFT JOIN idempotency_record r ON r.caller='LI-EXAM' AND r.action='SH-EXAM-05-DONE'
           AND r.idempotency_key=concat('DONE-',x.exam_request_id)
        WHERE
        """ + MATCH + """
        AND NOT EXISTS (SELECT 1 FROM exam_execution y WHERE
          (y.exam_order_id=x.exam_order_id OR y.pay_order_no=x.pay_order_no) AND
          (y.exam_order_id<>x.exam_order_id OR y.pay_order_no<>x.pay_order_no OR y.patient_id<>x.patient_id
           OR y.registration_id<>x.registration_id OR y.pay_status<>'PAID' OR y.cancelled<>0))
        ORDER BY x.exam_request_id
        """)
    List<Part> parts(@Param("b") Bill bill);

    @Select("SELECT COUNT(*) FROM exam_triage_queue WHERE exam_order_id=#{examOrderId} OR pay_order_no=#{payOrderNo}")
    int registered(Bill bill);

    @Select("SELECT coalesce(max(queue_number),0)+1 FROM exam_triage_queue WHERE queue_date=#{date}")
    int next(LocalDate date);

    @Insert("""
        INSERT INTO exam_triage_queue(id,patient_id,registration_id,exam_order_id,pay_order_no,
          queue_date,queue_number,check_in_time,triage_status)
        VALUES(#{id},#{patientId},#{registrationId},#{examOrderId},#{payOrderNo},
          #{queueDate},#{queueNumber},#{checkInTime},#{triageStatus})
        """)
    void insert(Entry entry);

    String COLUMNS = """
        SELECT id,patient_id,registration_id,exam_order_id,pay_order_no,queue_date,
               queue_number,check_in_time,triage_status,submit_status,version FROM exam_triage_queue
        """;
    @Select(COLUMNS + " WHERE id=#{id}")
    Entry entry(long id);

    @Select(COLUMNS + """
        WHERE triage_status<>'CANCELLED' AND (#{patient} IS NULL OR patient_id=#{patient})
          AND (#{pay} IS NULL OR pay_order_no=#{pay})
          AND (#{submission} IS NULL OR submit_status=#{submission})
          AND (#{pending}=0 OR triage_status<>'ASSIGNED')
        ORDER BY check_in_time,queue_number,id LIMIT 9 OFFSET #{offset}
        """)
    List<Entry> page(@Param("patient") Long patient, @Param("pay") String pay,
                     @Param("submission") String submission, @Param("pending") boolean pending,@Param("offset") long offset);

    record Counts(long today, long waiting, long assigned, long submitted) {}
    @Select("""
        SELECT COUNT(IF(queue_date=#{today},1,NULL)),COUNT(IF(triage_status<>'ASSIGNED',1,NULL)),
               COUNT(IF(triage_status='ASSIGNED' AND submit_status<>'SUBMITTED',1,NULL)),
               COUNT(IF(submit_status='SUBMITTED' AND queue_date=#{today},1,NULL))
        FROM exam_triage_queue WHERE triage_status<>'CANCELLED'
        """)
    Counts counts(LocalDate today);

    // 同步普通工作站已分配的分项，撤销后移出列表。异常退出的操作经超时后才可重新认领。
    @Update("""
        UPDATE exam_triage_queue d SET
          d.triage_status=CASE
            WHEN EXISTS(SELECT 1 FROM exam_execution x WHERE x.exam_order_id=d.exam_order_id AND x.cancelled=1)
              THEN 'CANCELLED'
            WHEN NOT EXISTS(SELECT 1 FROM exam_execution x WHERE x.exam_order_id=d.exam_order_id
              AND x.exam_state IN ('PAID','CHECKED_IN')) THEN 'ASSIGNED'
            ELSE 'PARTIAL' END,
          d.submit_status=IF(d.submit_status='SUBMITTING','FAILED',d.submit_status),
          d.version=d.version+1
        WHERE d.triage_status<>'CANCELLED' AND (
          EXISTS(SELECT 1 FROM exam_execution x WHERE x.exam_order_id=d.exam_order_id AND x.cancelled=1)
          OR ((d.triage_status='TRIAGING' OR d.submit_status='SUBMITTING')
              AND d.updated_at < CURRENT_TIMESTAMP - INTERVAL 30 MINUTE)
          OR (d.triage_status IN ('WAITING','PARTIAL') AND NOT EXISTS(
            SELECT 1 FROM exam_execution x WHERE x.exam_order_id=d.exam_order_id AND x.exam_state IN ('PAID','CHECKED_IN'))))
        """)
    int reconcile();

    @Update("""
        UPDATE exam_triage_queue SET triage_status='TRIAGING',triage_doctor_id=#{doctor},version=version+1
        WHERE id=#{row.id} AND version=#{row.version} AND triage_status IN ('WAITING','PARTIAL')
        """)
    int claim(@Param("row") Entry row,@Param("doctor") long doctor);

    @Update("""
        UPDATE exam_triage_queue SET triage_status=#{status},version=version+1,
          triage_time=IF(#{status}='ASSIGNED',CURRENT_TIMESTAMP(3),NULL)
        WHERE id=#{row.id} AND version=#{row.version}+1 AND triage_status='TRIAGING'
        """)
    int finish(@Param("row") Entry row,@Param("status") String status);

    @Update("""
        UPDATE exam_triage_queue SET submit_status='SUBMITTING',submit_doctor_id=#{doctor},version=version+1
        WHERE id=#{row.id} AND version=#{row.version} AND submit_status IN ('NOT_SUBMITTED','FAILED')
          AND triage_status='ASSIGNED'
        """)
    int submit(@Param("row") Entry row,@Param("doctor") long doctor);

    @Update("""
        UPDATE exam_triage_queue SET submit_status=#{status},version=version+1,
          submit_time=IF(#{status}='SUBMITTED',CURRENT_TIMESTAMP(3),NULL)
        WHERE id=#{row.id} AND version=#{row.version}+1 AND submit_status='SUBMITTING'
        """)
    int submitted(@Param("row") Entry row,@Param("status") String status);
}
