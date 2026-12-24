package org.carelink.yu.registration.support;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.medicalstaff.DoctorService;
import org.carelink.yu.registration.mapper.ScheduleReadMapper;
import org.carelink.yu.registration.mapper.SlotContextRow;
import org.springframework.stereotype.Component;

/**
 * 排班与人员主数据访问入口。
 * 门诊资格与医生账号映射已接入 BASE-06/07；排班只读投影待杨的 SCH-01 交付后替换。
 */
@Component
@RequiredArgsConstructor
public class ScheduleGateway {
    private final ScheduleReadMapper schedules;
    private final DoctorService doctors;

    /** SCH-01 getSlotContext(scheduleId, slotId, forUpdate). */
    public SlotContextRow getSlotContext(long scheduleId, long slotId, boolean forUpdate) {
        if (forUpdate) {
            schedules.lockSlot(scheduleId, slotId);
        }
        return schedules.findSlotContext(scheduleId, slotId);
    }

    public SlotContextRow getSlotContext(long scheduleId, long slotId) {
        return getSlotContext(scheduleId, slotId, false);
    }

    public void lockSchedule(long scheduleId) {
        schedules.lockSchedule(scheduleId);
    }

    public void lockSlot(long scheduleId, long slotId) {
        schedules.lockSlot(scheduleId, slotId);
    }

    public org.carelink.yu.registration.mapper.ScheduleSlotRow findSlotById(long slotId) {
        return schedules.findSlotById(slotId);
    }

    /** BASE-06：复用刘的 DoctorService 复核本科室门诊资格。 */
    public boolean outpatientQualified(long doctorId, long departmentId) {
        try {
            doctors.getInDepartment(doctorId, departmentId);
            return true;
        } catch (BusinessException e) {
            return false;
        }
    }

    /** BASE-07：账号到有效医生档案映射，档案非 ACTIVE 返回 null。 */
    public Long doctorIdOfUser(long userId) {
        try {
            var mapping = doctors.getByUserId(userId);
            return "ACTIVE".equals(mapping.status()) ? mapping.doctorId() : null;
        } catch (BusinessException e) {
            return null;
        }
    }

    /**
     * 医生接诊权限统一校验：档案在职、账号启用且具有效 DOCTOR 角色、科室及执业关系启用、
     * 该科室 outpatient_enabled=1。不通过统一拒绝。
     */
    public Long requireQualifiedDoctor(long userId, long departmentId) {
        var mapping = doctors.getByUserId(userId);
        if (!"ACTIVE".equals(mapping.status())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "医生档案不在职");
        }
        try {
            doctors.getInDepartment(mapping.doctorId(), departmentId);
        } catch (BusinessException e) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "医生不具备该科室门诊接诊资格");
        }
        return mapping.doctorId();
    }

    public List<Long> scheduleIdsOfDoctor(long doctorId) {
        return schedules.findScheduleIdsByDoctor(doctorId);
    }
}
