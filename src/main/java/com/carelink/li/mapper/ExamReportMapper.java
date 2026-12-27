package com.carelink.li.mapper;

import com.carelink.li.entity.ExamExecution;
import org.apache.ibatis.annotations.*;
import java.time.Instant;
import java.util.List;

@Mapper
public interface ExamReportMapper {
    @Select("SELECT * FROM exam_execution WHERE exam_request_id=#{id}")
    ExamExecution find(long id);

    @Select("""
            SELECT * FROM exam_execution WHERE registration_id=#{registration} AND patient_id=#{patient}
            AND exam_type=#{type} ORDER BY exam_order_id,exam_request_id
            """)
    List<ExamExecution> list(@Param("registration") long registration, @Param("patient") long patient,
                             @Param("type") String type);

    @Update("""
            UPDATE exam_execution SET exam_state='EXECUTING',executor_doctor_id=#{doctor}
            WHERE exam_request_id=#{id} AND exam_state='ASSIGNED' AND pay_status='PAID' AND cancelled=0
            """)
    int start(@Param("id") long id, @Param("doctor") long doctor);

    @Update("""
            UPDATE exam_queue SET queue_state='SERVING'
            WHERE exam_request_id=#{id} AND queue_state='CALLING'
            """)
    int serve(long id);

    @Update("""
            UPDATE medical_equipment SET equip_state='BUSY'
            WHERE id=#{id} AND equip_state='IDLE' AND on_duty=1 AND enabled=1
            """)
    int occupy(long id);

    @Update("""
            UPDATE exam_execution SET exam_state='DONE',exam_result=#{result},
                   result_file_id=#{file},finish_time=#{time}
            WHERE exam_request_id=#{id} AND exam_state='EXECUTING' AND executor_doctor_id=#{doctor}
              AND cancelled=0 AND pay_status='PAID' AND finish_time IS NULL
            """)
    int finish(@Param("id") long id, @Param("doctor") long doctor, @Param("result") String result,
               @Param("file") long file, @Param("time") Instant time);

    @Update("""
            UPDATE exam_queue SET queue_state='DONE',finish_time=#{time}
            WHERE exam_request_id=#{id} AND queue_state='SERVING'
            """)
    int complete(@Param("id") long id, @Param("time") Instant time);

    @Update("""
            UPDATE medical_equipment SET equip_state='IDLE' WHERE id=#{id} AND equip_state='BUSY'
            AND NOT EXISTS (SELECT 1 FROM exam_queue WHERE equipment_id=#{id} AND queue_state='SERVING')
            """)
    int release(long id);

    @Select("""
            SELECT COUNT(*) FROM idempotency_record WHERE caller='LI-EXAM' AND action='SH-EXAM-05-EXECUTING'
            AND idempotency_key=#{key} AND response_body IS NOT NULL
            """)
    int started(String key);
}
