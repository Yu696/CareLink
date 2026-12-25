package com.carelink.li.dto;

/**
 * SH-EXAM-05 回写载荷。分诊阶段只填 examState、equipmentId、assignReason。
 */
public record ExamExecutionWriteback(String examState,
                                     String equipmentId,
                                     String assignReason,
                                     String examResult,
                                     String resultFileId,
                                     String finishTime,
                                     String executorDoctorId) {
}
