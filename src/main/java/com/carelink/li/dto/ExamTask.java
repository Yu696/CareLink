package com.carelink.li.dto;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;

/** 沈李契约 3.2。ID 在 JSON 中只允许字符串，入库前检查 BIGINT 范围。 */
public final class ExamTask {
    private ExamTask() {}

    public static class StrictText extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(String.class, "必须传字符串");
            }
            return parser.getText();
        }
    }

    public record Receive(
            @JsonDeserialize(using = StrictText.class) String examOrderId,
            @JsonDeserialize(using = StrictText.class) String examOrderNo,
            @JsonDeserialize(using = StrictText.class) String registrationId,
            @JsonDeserialize(using = StrictText.class) String patientId,
            @JsonDeserialize(using = StrictText.class) String doctorId,
            @JsonDeserialize(using = StrictText.class) String payOrderNo,
            String payStatus, List<Item> items) {
        public void validate() {
            id(examOrderId);
            id(registrationId);
            id(patientId);
            id(doctorId);
            text(examOrderNo, 32);
            text(payOrderNo, 32);
            text(payStatus, 24);
            if (items == null || items.isEmpty()) throw invalid();
            var seen = new HashSet<String>();
            for (Item item : items) {
                if (item == null || !seen.add(item.examRequestId())) throw invalid();
                item.validate();
            }
        }
    }

    public record Item(
            @JsonDeserialize(using = StrictText.class) String examRequestId,
            @JsonDeserialize(using = StrictText.class) String medicalTechnologyId,
            String examType,
            @JsonDeserialize(using = StrictText.class) String requestInfo,
            @JsonDeserialize(using = StrictText.class) String itemName,
            BigDecimal itemPrice, BigDecimal quantity) {
        private void validate() {
            id(examRequestId);
            id(medicalTechnologyId);
            if (!"CHECK".equals(examType) && !"INSPECTION".equals(examType)) throw invalid();
            text(requestInfo, 500);
            text(itemName, 128);
            if (itemPrice == null || itemPrice.signum() < 0 || itemPrice.scale() > 2
                    || itemPrice.compareTo(BigDecimal.TEN.pow(10)) >= 0
                    || quantity == null || quantity.signum() <= 0 || quantity.scale() > 3
                    || quantity.compareTo(BigDecimal.TEN.pow(9)) >= 0) throw invalid();
        }
    }

    public record Cancel(@JsonDeserialize(contentUsing = StrictText.class) List<String> examRequestIds,
                         @JsonDeserialize(using = StrictText.class) String reason) {
        public void validate(String orderId) {
            id(orderId);
            text(reason, 500);
            if (examRequestIds == null || examRequestIds.isEmpty()
                    || new HashSet<>(examRequestIds).size() != examRequestIds.size()) throw invalid();
            examRequestIds.forEach(ExamTask::id);
        }
    }

    public record Accepted(String examOrderId, List<String> acceptedRequestIds) {}
    public record Stopped(String examOrderId, List<String> stoppedRequestIds, String status) {}

    private static void id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) throw invalid();
        try {
            Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw invalid();
        }
    }

    private static void text(String value, int max) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > max) throw invalid();
    }

    private static BizException invalid() {
        return new BizException(ErrorCode.INVALID, "请检查总单、分项及必填字段的格式和范围");
    }
}
