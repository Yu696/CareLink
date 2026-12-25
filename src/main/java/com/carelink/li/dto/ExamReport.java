package com.carelink.li.dto;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.entity.ExamExecution;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

public final class ExamReport {
    private ExamReport() {}

    public record Submit(@JsonDeserialize(using = ExamTask.StrictText.class) String examRequestId,
                         @JsonDeserialize(using = ExamTask.StrictText.class) String examResult,
                         @JsonDeserialize(using = ExamTask.StrictText.class) String resultFileId,
                         @JsonDeserialize(using = ExamTask.StrictText.class) String executorDoctorId) {
        public void validate() {
            ExamLine.id(examRequestId);
            ExamLine.id(resultFileId);
            ExamLine.id(executorDoctorId);
            if (examResult == null || examResult.isBlank()
                    || examResult.getBytes(StandardCharsets.UTF_8).length > 65535) {
                throw new BizException(ErrorCode.INVALID, "请检查结果内容和长度");
            }
        }
    }

    public record View(String examRequestId, String examOrderId, String examType, String examState,
                       String examResult, String resultFileId, Instant finishTime, boolean pending) {
        public static View of(ExamExecution row) {
            boolean pending = !"DONE".equals(row.getExamState());
            if (!pending && (row.getExamResult() == null || row.getExamResult().isBlank()
                    || row.getFinishTime() == null || row.getResultFileId() == null)) {
                throw new BizException(ErrorCode.UNAVAILABLE, "已完成记录缺少报告信息");
            }
            return new View(row.getExamRequestId().toString(), row.getExamOrderId().toString(),
                    row.getExamType(), row.getExamState(), pending ? null : row.getExamResult(),
                    pending ? null : row.getResultFileId().toString(), pending ? null : row.getFinishTime(), pending);
        }
    }

    /** 由受信网关适配器提供，禁止从请求参数或用户自报的 Header 构造。 */
    public record ReadScope(long registrationId, long patientId) {}
}
