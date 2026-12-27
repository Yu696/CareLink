package com.carelink.li.port;

import com.carelink.li.dto.ExamExecutionWriteback;

/**
 * 沈组 SH-EXAM-05：POST /internal/shen/v1/exam-requests/{examRequestId}/execution。
 * 只回写执行字段。失败应抛出异常，由调用方回滚本地分诊结果。
 */
public interface ExamExecutionWritebackPort {

    void writeExecution(String examRequestId, ExamExecutionWriteback payload, String idempotencyKey);
}
