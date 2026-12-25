package com.carelink.li.dto;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

public final class ExamLine {
    private ExamLine() {}

    public record Enqueue(@JsonDeserialize(using = ExamTask.StrictText.class) String registrationId,
                          @JsonDeserialize(using = ExamTask.StrictText.class) String examRequestId) {}
    public record Call(@JsonDeserialize(using = ExamTask.StrictText.class) String equipmentId,
                       @JsonDeserialize(using = ExamTask.StrictText.class) String doctorId) {}
    public record Ticket(String examRequestId, int queueNumber, String queueState,
                         String equipmentId, String assignReason) {}

    public static long id(String value) {
        if (value != null && value.matches("[1-9][0-9]{0,18}")) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException ignored) {
                // 超过 BIGINT 范围
            }
        }
        throw new BizException(ErrorCode.INVALID, "请提供有效的字符串 ID");
    }
}
