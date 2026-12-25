package org.carelink.yu.registration.support;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.medicalstaff.DepartmentService;
import org.carelink.yu.medicalstaff.DoctorService;
import org.carelink.yu.registration.mapper.ScheduleReadMapper;
import org.carelink.yu.registration.mapper.ScheduleSlotRow;
import org.carelink.yu.registration.mapper.SlotContextRow;
import org.carelink.yu.schedule.dto.SlotContext;
import org.carelink.yu.schedule.mapper.ScheduleSlotMapper;
import org.carelink.yu.schedule.service.ScheduleInternalService;
import org.carelink.yu.schedule.support.ScheduleException;
import org.springframework.stereotype.Component;

/**
 * 排班与人员主数据访问入口：SCH-01、BASE-06/07 均调用对应模块的组内 Java 方法；
 * 仅查号列表/批量时钟投影仍使用只读 SQL 投影。
 */
@Component
@RequiredArgsConstructor
public class ScheduleGateway {
    private final ScheduleReadMapper schedules;
    private final ScheduleInternalService scheduleInternal;
    private final ScheduleSlotMapper scheduleSlots;
    private final DoctorService doctors;
    private final DepartmentService departments;

    /** SCH-01 getSlotContext(scheduleId, slotId, forUpdate)，投影为挂号模块内部视图。 */
    public SlotContextRow getSlotContext(long scheduleId, long slotId, boolean forUpdate) {
        SlotContext sc;
        try {
            sc = scheduleInternal.getSlotContext(scheduleId, slotId, forUpdate);
        } catch (ScheduleException e) {
            return null;
        }
        SlotContextRow row = new SlotContextRow();
        row.setWeekPlanId(sc.weekPlanId());
        row.setPlanStatus(sc.weekPlanStatus() == null ? null : sc.weekPlanStatus().name());
        row.setScheduleId(sc.scheduleId());
        row.setScheduleStatus(sc.scheduleStatus() == null ? null : sc.scheduleStatus().name());
        row.setScheduleVersion(sc.scheduleVersion());
        row.setSlotId(sc.slotId());
        row.setSlotStatus(sc.slotStatus() == null ? null : sc.slotStatus().name());
        row.setSlotVersion(sc.slotVersion());
        row.setDepartmentId(sc.departmentId());
        row.setDoctorId(sc.doctorId());
        row.setRoomId(sc.roomId());
        row.setRoomName(sc.roomName());
        row.setShiftPeriodId(sc.shiftPeriodId());
        row.setShiftPeriodName(sc.shiftPeriodName());
        row.setWorkDate(sc.workDate());
        row.setStartTime(local(sc.slotStartTime()));
        row.setEndTime(local(sc.slotEndTime()));
        row.setCapacity(sc.capacity());
        row.setBookedCount(sc.bookedCount());
        row.setHeldCount(sc.heldCount());
        row.setRegistrationLevelId(sc.registrationLevelId());
        row.setRegistrationLevelName(sc.registrationLevelName());
        row.setRegistrationFee(sc.registrationFee());

        try {
            row.setDepartmentName(departments.getBrief(sc.departmentId()).departmentName());
        } catch (BusinessException ignored) {
            row.setDepartmentName(null);
        }
        boolean qualified = false;
        DoctorService.DoctorBrief brief = null;
        try {
            brief = doctors.getInDepartment(sc.doctorId(), sc.departmentId());
            qualified = true;
        } catch (BusinessException e) {
            try {
                brief = doctors.getBrief(sc.doctorId(), null, null, false);
            } catch (BusinessException ignored) {
                brief = null;
            }
        }
        row.setOutpatientQualified(qualified);
        if (brief != null) {
            row.setDoctorName(brief.doctorName());
            row.setDoctorTitle(brief.title());
        }
        return row;
    }

    public SlotContextRow getSlotContext(long scheduleId, long slotId) {
        return getSlotContext(scheduleId, slotId, false);
    }

    /** 锁定排班行以串行分配 queueNo。 */
    public void lockSchedule(long scheduleId) {
        schedules.lockSchedule(scheduleId);
    }

    public void lockSlot(long scheduleId, long slotId) {
        schedules.lockSlot(scheduleId, slotId);
    }

    public ScheduleSlotRow findSlotById(long slotId) {
        var slot = scheduleSlots.selectById(slotId);
        if (slot == null) return null;
        ScheduleSlotRow row = new ScheduleSlotRow();
        row.setSlotId(slot.getId());
        row.setScheduleId(slot.getScheduleId());
        row.setStartTime(slot.getStartTime());
        row.setEndTime(slot.getEndTime());
        row.setCapacity(slot.getCapacity());
        row.setBookedCount(slot.getBookedCount());
        row.setHeldCount(slot.getHeldCount());
        row.setStatus(slot.getStatus() == null ? null : slot.getStatus().name());
        row.setVersion(slot.getVersion());
        return row;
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

    private static LocalDateTime local(java.time.Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
