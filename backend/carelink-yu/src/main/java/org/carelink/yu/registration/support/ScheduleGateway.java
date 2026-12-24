package org.carelink.yu.registration.support;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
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

    /** BASE-07：复用刘的 DoctorService 账号到医生档案映射。 */
    public Long doctorIdOfUser(long userId) {
        try {
            return doctors.getByUserId(userId).doctorId();
        } catch (BusinessException e) {
            return null;
        }
    }

    public List<Long> scheduleIdsOfDoctor(long doctorId) {
        return schedules.findScheduleIdsByDoctor(doctorId);
    }
}
