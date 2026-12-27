package com.carelink.li.mapper;

import com.carelink.li.entity.ExamExecution;
import com.carelink.li.entity.ExamQueue;
import org.apache.ibatis.annotations.*;

import java.util.List;

/**
 * 总单和分项在首次推送前也需要可锁定的行。内部业务键独立于 HTTP 重放键，
 * LI-EXAM-ORDER / LI-EXAM-ITEM 须永久保留，不能随普通响应缓存清理。
 */
@Mapper
public interface ExamTaskLockMapper {
    @Insert("""
            INSERT INTO idempotency_record(id, caller, action, idempotency_key, request_hash)
            VALUES (#{id}, 'LI-EXAM', #{scope}, #{key}, #{owner})
            ON DUPLICATE KEY UPDATE id = id
            """)
    void ensure(@Param("id") long id, @Param("scope") String scope,
                @Param("key") String key, @Param("owner") String owner);

    record Guard(long id, String owner, boolean stopped) {}

    @Select("""
            SELECT id, request_hash AS owner, response_body IS NOT NULL AS stopped
            FROM idempotency_record
            WHERE caller = 'LI-EXAM' AND action = #{scope} AND idempotency_key = #{key}
            FOR UPDATE
            """)
    Guard lock(@Param("scope") String scope, @Param("key") String key);

    @Update("""
            UPDATE idempotency_record SET response_body = '{"status":"STOPPED"}'
            WHERE caller = 'LI-EXAM' AND id = #{id} AND response_body IS NULL
            """)
    int markStopped(long id);

    @Select("SELECT * FROM exam_execution WHERE exam_order_id = #{orderId} ORDER BY exam_request_id FOR UPDATE")
    List<ExamExecution> executions(long orderId);

    @Select("SELECT * FROM exam_execution WHERE exam_request_id = #{requestId} FOR UPDATE")
    ExamExecution execution(long requestId);

    @Select("SELECT * FROM exam_queue WHERE exam_request_id = #{requestId} FOR UPDATE")
    ExamQueue queue(long requestId);

    @Update("""
            UPDATE exam_execution SET cancelled = 1, cancel_reason = #{reason},
                cancelled_at = CURRENT_TIMESTAMP(3), exam_state = 'CANCELLED'
            WHERE id = #{id} AND cancelled = 0 AND exam_state IN ('PAID','CHECKED_IN','ASSIGNED')
            """)
    int cancel(@Param("id") long id, @Param("reason") String reason);

    @Update("""
            UPDATE exam_queue SET queue_state = 'CANCELLED'
            WHERE id = #{id} AND queue_state IN ('WAITING','CALLING')
            """)
    int stopQueue(long id);
}
