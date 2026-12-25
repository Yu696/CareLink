package com.carelink.li.dto;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.util.List;

public final class EquipmentAdmin {
    private EquipmentAdmin() {}

    public record Form(@JsonDeserialize(using=ExamTask.StrictText.class) String departmentId,
                       String equipCode, String equipName, String equipType, String serviceZone, String location) {
        public Form {
            ExamLine.id(departmentId);
            equipCode = text(equipCode, 64, true);
            equipName = text(equipName, 128, true);
            equipType = text(equipType, 32, true);
            serviceZone = text(serviceZone, 32, false);
            location = text(location, 128, false);
        }
    }

    private static String text(String input, int limit, boolean required) {
        if (input == null || input.isBlank()) {
            if (!required) return null;
            throw new BizException(ErrorCode.INVALID, "请填写仪器编码、名称、类型");
        }
        String value = input.strip();
        if (value.length() > limit || value.chars().anyMatch(Character::isISOControl))
            throw new BizException(ErrorCode.INVALID, "字段过长或含控制字符");
        return value;
    }

    public record Duty(Boolean onDuty, @JsonDeserialize(using=ExamTask.StrictText.class) String dutyDoctorId,
                       String remark) {}
    public record Switch(Boolean enabled) {
        public Switch {
            if (enabled == null) throw new BizException(ErrorCode.INVALID);
        }
    }
    public record Filter(Long departmentId, String equipType, Boolean onDuty, Boolean enabled,
                         Long medicalTechnologyId, Boolean assignableOnly, String keyword) {}
    public record State(String equipmentId, String equipCode, String equipName, String equipType,
                        String equipState, boolean onDuty, String dutyDoctorId, String departmentId,
                        String serviceZone, String location, boolean enabled, boolean assignable, int waitingCount) {}
    public record Detail(State equipment, List<String> medicalTechnologyIds) {}
}
