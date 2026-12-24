package org.carelink.yu.registration.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.PageResult;
import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.notification.service.NotificationService;
import org.carelink.yu.patient.entity.Patient;
import org.carelink.yu.patient.service.PatientService;
import org.carelink.yu.registration.dto.*;
import org.carelink.yu.registration.entity.RegistrationWaitlist;
import org.carelink.yu.registration.enums.OccupancyOperation;
import org.carelink.yu.registration.enums.WaitlistStatus;
import org.carelink.yu.registration.enums.WaitlistType;
import org.carelink.yu.registration.mapper.RegistrationWaitlistMapper;
import org.carelink.yu.registration.mapper.ScheduleOfferRow;
import org.carelink.yu.registration.mapper.ScheduleReadMapper;
import org.carelink.yu.registration.mapper.ScheduleSlotRow;
import org.carelink.yu.registration.mapper.SlotContextRow;
import org.carelink.yu.registration.support.AfterCommit;
import org.carelink.yu.registration.support.PaymentIds;
import org.carelink.yu.registration.support.ScheduleGateway;
import org.carelink.yu.registration.support.WaitlistExpiredException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** R029 ~ R033 与 REG-04 offerNext(slotId)。 */
@Service
@RequiredArgsConstructor
public class RegistrationWaitlistService {
    private final RegistrationWaitlistMapper waitlists;
    private final ScheduleReadMapper schedules;
    private final ScheduleGateway scheduleGateway;
    private final OccupancyService occupancyService;
    private final OrderCreationService orderCreationService;
    private final PatientService patients;
    private final NotificationService notifications;

    // ---------- R029 ----------

    @Transactional
    public WaitView apply(WaitlistCreateRequest req) {
        Long actor = SecurityUtils.userId();
        if (!WaitlistType.valid(req.type())) throw new BusinessException(ErrorCode.REG_INVALID, "候补类型不合法");
        Patient patient = patients.getAccessiblePatient(actor, req.patientId());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        ScheduleOfferRow schedule = schedules.findScheduleById(req.scheduleId());
        if (schedule == null) throw new BusinessException(ErrorCode.SCHEDULE_NOT_FOUND);
        if (!"PUBLISHED".equals(schedule.getScheduleStatus()) || !"PUBLISHED".equals(schedule.getPlanStatus())) {
            throw new BusinessException(ErrorCode.SCHEDULE_NOT_BOOKABLE);
        }
        if (!Boolean.TRUE.equals(schedule.getOutpatientQualified())
                || !scheduleGateway.outpatientQualified(schedule.getDoctorId(), schedule.getDepartmentId())) {
            throw new BusinessException(ErrorCode.SCHEDULE_NOT_BOOKABLE, "该医生在本科室的门诊资格已失效");
        }
        List<ScheduleSlotRow> slots = schedules.findSlotsByScheduleIds(List.of(req.scheduleId()));
        boolean notExpired = slots.stream().anyMatch(s -> s.getEndTime().isAfter(now));
        if (slots.isEmpty() || !notExpired) {
            throw new BusinessException(ErrorCode.SCHEDULE_NOT_BOOKABLE, "该排班已结束");
        }
        if (req.targetSlotId() != null) {
            boolean belongs = slots.stream().anyMatch(s -> Objects.equals(s.getSlotId(), req.targetSlotId()));
            if (!belongs) throw new BusinessException(ErrorCode.SCHEDULE_NOT_FOUND, "时段不属于该班次");
        }
        if (WaitlistType.WAIT_FOR_RELEASE.name().equals(req.type())) {
            boolean hasAvailable = slots.stream().anyMatch(s -> {
                if (req.targetSlotId() != null && !Objects.equals(s.getSlotId(), req.targetSlotId())) return false;
                int remaining = s.getCapacity() - s.getBookedCount() - s.getHeldCount();
                return "OPEN".equals(s.getStatus()) && s.getStartTime().isAfter(now) && remaining > 0;
            });
            if (hasAvailable) {
                throw new BusinessException(ErrorCode.NO_QUOTA, "当前有余号，请直接预约");
            }
        }
        long duplicates = waitlists.selectCount(Wrappers.<RegistrationWaitlist>lambdaQuery()
                .eq(RegistrationWaitlist::getPatientId, req.patientId())
                .eq(RegistrationWaitlist::getScheduleId, req.scheduleId())
                .eq(RegistrationWaitlist::getType, req.type())
                .in(RegistrationWaitlist::getStatus, WaitlistStatus.QUEUING.name(), WaitlistStatus.NOTIFIED.name()));
        if (duplicates > 0) throw new BusinessException(ErrorCode.WAITLIST_DUPLICATE);

        RegistrationWaitlist row = new RegistrationWaitlist();
        row.setWaitNo(PaymentIds.next("WL"));
        row.setUserId(actor);
        row.setPatientId(patient.getId());
        row.setPatientName(patient.getPatientName());
        row.setPatientPhone(patient.getPhone());
        row.setScheduleId(req.scheduleId());
        row.setTargetSlotId(req.targetSlotId());
        row.setType(req.type());
        row.setStatus(WaitlistStatus.QUEUING.name());
        row.setRemark(req.remark());
        row.setVersion(0);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        waitlists.insert(row);
        return toView(row);
    }

    // ---------- R030 ----------

    @Transactional(noRollbackFor = WaitlistExpiredException.class)
    public WaitView cancel(Long id) {
        LoginUser login = SecurityUtils.currentUser();
        RegistrationWaitlist row = waitlists.lockById(id);
        if (row == null) throw new BusinessException(ErrorCode.WAITLIST_NOT_FOUND);
        if (!Objects.equals(row.getUserId(), login.userId()) && !login.hasRole("ADMIN")) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        if (!WaitlistStatus.QUEUING.name().equals(row.getStatus())
                && !WaitlistStatus.NOTIFIED.name().equals(row.getStatus())) {
            throw new BusinessException(ErrorCode.WAITLIST_STATE_CONFLICT);
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (WaitlistStatus.NOTIFIED.name().equals(row.getStatus())
                && row.getExpiresAt() != null && !row.getExpiresAt().isAfter(now)) {
            expireLocked(row);
            throw new WaitlistExpiredException();
        }
        boolean wasNotified = WaitlistStatus.NOTIFIED.name().equals(row.getStatus());
        int updated = waitlists.update(null, Wrappers.<RegistrationWaitlist>lambdaUpdate()
                .eq(RegistrationWaitlist::getId, id)
                .eq(RegistrationWaitlist::getVersion, row.getVersion())
                .eq(RegistrationWaitlist::getStatus, row.getStatus())
                .set(RegistrationWaitlist::getStatus, WaitlistStatus.CANCELLED.name())
                .set(RegistrationWaitlist::getVersion, row.getVersion() + 1));
        if (updated != 1) throw new BusinessException(ErrorCode.WAITLIST_STATE_CONFLICT);
        row.setStatus(WaitlistStatus.CANCELLED.name());
        row.setVersion(row.getVersion() + 1);
        if (wasNotified && row.getAssignedSlotId() != null) {
            occupancyService.changeOccupancy(row.getScheduleId(), row.getAssignedSlotId(),
                    OccupancyOperation.RELEASE_HOLD, row.getId());
            offerNext(row.getAssignedSlotId());
        }
        return toView(row);
    }

    // ---------- R031 ----------

    public PageResult<WaitView> list(Long patientId, Long scheduleId, Long doctorId, String type,
                                     String status, int page, int size) {
        LoginUser login = SecurityUtils.currentUser();
        validatePaging(page, size);
        if (type != null && !type.isBlank() && !WaitlistType.valid(type)) {
            throw new BusinessException(ErrorCode.REG_INVALID, "type 不合法");
        }
        if (status != null && !status.isBlank() && !validStatus(status)) {
            throw new BusinessException(ErrorCode.REG_INVALID, "status 不合法");
        }
        boolean admin = login.hasRole("ADMIN");
        Long myDoctorId = scheduleGateway.doctorIdOfUser(login.userId());
        boolean doctorView = !admin && login.hasRole("DOCTOR") && myDoctorId != null;

        var query = Wrappers.<RegistrationWaitlist>lambdaQuery();
        if (doctorView) {
            if (doctorId != null && !doctorId.equals(myDoctorId)) {
                throw new BusinessException(ErrorCode.FORBIDDEN);
            }
            List<Long> scheduleIds = scheduleGateway.scheduleIdsOfDoctor(myDoctorId);
            if (scheduleIds.isEmpty()) return new PageResult<>(List.of(), page, size, 0);
            query.in(RegistrationWaitlist::getScheduleId, scheduleIds);
            if (scheduleId != null) query.eq(RegistrationWaitlist::getScheduleId, scheduleId);
            if (patientId != null) query.eq(RegistrationWaitlist::getPatientId, patientId);
        } else if (admin) {
            if (patientId != null) query.eq(RegistrationWaitlist::getPatientId, patientId);
            if (scheduleId != null) query.eq(RegistrationWaitlist::getScheduleId, scheduleId);
            if (doctorId != null) {
                List<Long> scheduleIds = scheduleGateway.scheduleIdsOfDoctor(doctorId);
                if (scheduleIds.isEmpty()) return new PageResult<>(List.of(), page, size, 0);
                query.in(RegistrationWaitlist::getScheduleId, scheduleIds);
            }
        } else {
            if (patientId != null) {
                if (!patients.hasActiveRelation(login.userId(), patientId)) {
                    throw new BusinessException(ErrorCode.FORBIDDEN);
                }
                query.eq(RegistrationWaitlist::getPatientId, patientId);
            } else {
                List<Long> authorized = patients.activePatientIds(login.userId());
                if (authorized.isEmpty()) {
                    query.eq(RegistrationWaitlist::getUserId, login.userId());
                } else {
                    query.and(w -> w.eq(RegistrationWaitlist::getUserId, login.userId())
                            .or().in(RegistrationWaitlist::getPatientId, authorized));
                }
            }
            if (scheduleId != null) query.eq(RegistrationWaitlist::getScheduleId, scheduleId);
            if (doctorId != null) {
                List<Long> scheduleIds = scheduleGateway.scheduleIdsOfDoctor(doctorId);
                if (scheduleIds.isEmpty()) return new PageResult<>(List.of(), page, size, 0);
                query.in(RegistrationWaitlist::getScheduleId, scheduleIds);
            }
        }
        if (type != null && !type.isBlank()) query.eq(RegistrationWaitlist::getType, type);
        if (status != null && !status.isBlank()) query.eq(RegistrationWaitlist::getStatus, status);
        query.orderByAsc(RegistrationWaitlist::getCreateTime).orderByAsc(RegistrationWaitlist::getId);
        Page<RegistrationWaitlist> result = waitlists.selectPage(new Page<>(page, size), query);
        List<WaitView> items = result.getRecords().stream().map(RegistrationWaitlistService::toView).toList();
        return new PageResult<>(items, page, size, result.getTotal());
    }

    // ---------- R032 ----------

    @Transactional(noRollbackFor = WaitlistExpiredException.class)
    public CreatedOrder accept(Long id) {
        LoginUser login = SecurityUtils.currentUser();
        RegistrationWaitlist row = waitlists.lockById(id);
        if (row == null) throw new BusinessException(ErrorCode.WAITLIST_NOT_FOUND);
        if (!Objects.equals(row.getUserId(), login.userId()) && !login.hasRole("ADMIN")) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        if (!WaitlistType.WAIT_FOR_RELEASE.name().equals(row.getType())) {
            throw new BusinessException(ErrorCode.WAITLIST_STATE_CONFLICT, "仅候补预留可确认转单");
        }
        if (!WaitlistStatus.NOTIFIED.name().equals(row.getStatus())) {
            throw new BusinessException(ErrorCode.WAITLIST_STATE_CONFLICT);
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (row.getExpiresAt() != null && !row.getExpiresAt().isAfter(now)) {
            expireLocked(row);
            throw new WaitlistExpiredException();
        }
        if (row.getAssignedSlotId() == null) {
            throw new BusinessException(ErrorCode.WAITLIST_STATE_CONFLICT);
        }
        Patient patient = patients.getAccessiblePatient(row.getUserId(), row.getPatientId());
        var cmd = new OrderCreationService.CreateCommand(
                row.getUserId(), patient.getId(), patient.getPatientName(), patient.getPhone(),
                row.getScheduleId(), row.getAssignedSlotId(), "ONLINE",
                null, null, null, null, "WAIT:" + row.getWaitNo(), OccupancyOperation.ACCEPT);
        CreatedOrder created = orderCreationService.createPendingOrder(cmd);
        int updated = waitlists.update(null, Wrappers.<RegistrationWaitlist>lambdaUpdate()
                .eq(RegistrationWaitlist::getId, row.getId())
                .eq(RegistrationWaitlist::getVersion, row.getVersion())
                .eq(RegistrationWaitlist::getStatus, WaitlistStatus.NOTIFIED.name())
                .set(RegistrationWaitlist::getStatus, WaitlistStatus.CONVERTED.name())
                .set(RegistrationWaitlist::getConvertedRegistrationId, created.registrationId())
                .set(RegistrationWaitlist::getVersion, row.getVersion() + 1));
        if (updated != 1) throw new BusinessException(ErrorCode.WAITLIST_STATE_CONFLICT);
        return created;
    }

    // ---------- R033 ----------

    @Transactional
    public WaitAuditView audit(Long id, WaitlistAuditRequest req) {
        LoginUser login = SecurityUtils.currentUser();
        RegistrationWaitlist row = waitlists.lockById(id);
        if (row == null) throw new BusinessException(ErrorCode.WAITLIST_NOT_FOUND);
        if (!WaitlistType.ADD_SLOT.name().equals(row.getType())) {
            throw new BusinessException(ErrorCode.WAITLIST_STATE_CONFLICT, "仅加号申请可审批");
        }
        if (!WaitlistStatus.QUEUING.name().equals(row.getStatus())) {
            throw new BusinessException(ErrorCode.WAITLIST_AUDITED);
        }
        ScheduleOfferRow schedule = schedules.findScheduleById(row.getScheduleId());
        if (schedule == null) throw new BusinessException(ErrorCode.SCHEDULE_NOT_FOUND);
        if (!login.hasRole("ADMIN")) {
            if (!login.hasRole("DOCTOR")) throw new BusinessException(ErrorCode.FORBIDDEN);
            Long doctorId = scheduleGateway.requireQualifiedDoctor(login.userId(), schedule.getDepartmentId());
            if (!doctorId.equals(schedule.getDoctorId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN);
            }
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (Boolean.TRUE.equals(req.approved())) {
            if (req.assignedSlotId() == null) {
                throw new BusinessException(ErrorCode.REG_INVALID, "同意加号必须指定时段");
            }
            Patient patient = patients.getAccessiblePatient(row.getUserId(), row.getPatientId());
            var cmd = new OrderCreationService.CreateCommand(
                    row.getUserId(), patient.getId(), patient.getPatientName(), patient.getPhone(),
                    row.getScheduleId(), req.assignedSlotId(), "ONLINE",
                    null, null, null, null, "AUDIT:" + row.getWaitNo(), OccupancyOperation.ADD);
            CreatedOrder created = orderCreationService.createPendingOrder(cmd);
            int updated = waitlists.update(null, Wrappers.<RegistrationWaitlist>lambdaUpdate()
                    .eq(RegistrationWaitlist::getId, row.getId())
                    .eq(RegistrationWaitlist::getVersion, row.getVersion())
                    .eq(RegistrationWaitlist::getStatus, WaitlistStatus.QUEUING.name())
                    .set(RegistrationWaitlist::getStatus, WaitlistStatus.CONVERTED.name())
                    .set(RegistrationWaitlist::getAssignedSlotId, req.assignedSlotId())
                    .set(RegistrationWaitlist::getConvertedRegistrationId, created.registrationId())
                    .set(RegistrationWaitlist::getAuditBy, login.userId())
                    .set(RegistrationWaitlist::getAuditTime, now)
                    .set(RegistrationWaitlist::getVersion, row.getVersion() + 1));
            if (updated != 1) throw new BusinessException(ErrorCode.WAITLIST_AUDITED);
            row.setStatus(WaitlistStatus.CONVERTED.name());
            row.setAssignedSlotId(req.assignedSlotId());
            row.setConvertedRegistrationId(created.registrationId());
            row.setAuditBy(login.userId());
            row.setAuditTime(now);
            row.setVersion(row.getVersion() + 1);
            AfterCommit.run(() -> notifications.send(List.of(row.getUserId()), "ADD_SLOT_RESULT",
                    Map.of("approved", true, "registrationId", created.registrationId().toString()),
                    "WAITLIST", row.getId()));
            return new WaitAuditView(toView(row), created);
        }
        if (req.reason() == null || req.reason().isBlank()) {
            throw new BusinessException(ErrorCode.REG_INVALID, "拒绝加号必须填写原因");
        }
        String reason = req.reason().strip();
        int updated = waitlists.update(null, Wrappers.<RegistrationWaitlist>lambdaUpdate()
                .eq(RegistrationWaitlist::getId, row.getId())
                .eq(RegistrationWaitlist::getVersion, row.getVersion())
                .eq(RegistrationWaitlist::getStatus, WaitlistStatus.QUEUING.name())
                .set(RegistrationWaitlist::getStatus, WaitlistStatus.REJECTED.name())
                .set(RegistrationWaitlist::getRejectReason, reason)
                .set(RegistrationWaitlist::getAuditBy, login.userId())
                .set(RegistrationWaitlist::getAuditTime, now)
                .set(RegistrationWaitlist::getVersion, row.getVersion() + 1));
        if (updated != 1) throw new BusinessException(ErrorCode.WAITLIST_AUDITED);
        row.setStatus(WaitlistStatus.REJECTED.name());
        row.setRejectReason(reason);
        row.setAuditBy(login.userId());
        row.setAuditTime(now);
        row.setVersion(row.getVersion() + 1);
        AfterCommit.run(() -> notifications.send(List.of(row.getUserId()), "ADD_SLOT_RESULT",
                Map.of("approved", false, "reason", reason), "WAITLIST", row.getId()));
        return new WaitAuditView(toView(row), null);
    }

    // ---------- REG-04 ----------

    /** REG-04 offerNext(slotId)：按 createTime、id 取匹配的候补队首，先预留再通知。 */
    @Transactional
    public Long offerNext(Long slotId) {
        if (slotId == null) return null;
        ScheduleSlotRow slot = scheduleGateway.findSlotById(slotId);
        if (slot == null) return null;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (!"OPEN".equals(slot.getStatus()) || !slot.getStartTime().isAfter(now)) return null;
        if (slot.getCapacity() - slot.getBookedCount() - slot.getHeldCount() <= 0) return null;
        SlotContextRow ctx = scheduleGateway.getSlotContext(slot.getScheduleId(), slotId, true);
        if (ctx == null || !"PUBLISHED".equals(ctx.getPlanStatus())
                || !"PUBLISHED".equals(ctx.getScheduleStatus())) {
            return null;
        }
        RegistrationWaitlist head = waitlists.findQueueHead(slot.getScheduleId(), slotId);
        if (head == null) return null;
        LocalDateTime expiresAt = now.plusMinutes(30);
        if (expiresAt.isAfter(ctx.getStartTime())) expiresAt = ctx.getStartTime();
        int updated = waitlists.update(null, Wrappers.<RegistrationWaitlist>lambdaUpdate()
                .eq(RegistrationWaitlist::getId, head.getId())
                .eq(RegistrationWaitlist::getVersion, head.getVersion())
                .eq(RegistrationWaitlist::getStatus, WaitlistStatus.QUEUING.name())
                .set(RegistrationWaitlist::getStatus, WaitlistStatus.NOTIFIED.name())
                .set(RegistrationWaitlist::getAssignedSlotId, slotId)
                .set(RegistrationWaitlist::getNotifiedAt, now)
                .set(RegistrationWaitlist::getExpiresAt, expiresAt)
                .set(RegistrationWaitlist::getVersion, head.getVersion() + 1));
        if (updated != 1) return null;
        occupancyService.changeOccupancy(slot.getScheduleId(), slotId,
                OccupancyOperation.HOLD, head.getId());
        Long userId = head.getUserId();
        Long waitlistId = head.getId();
        AfterCommit.run(() -> notifications.send(List.of(userId), "WAITLIST_NOTIFIED",
                Map.of("waitlistId", waitlistId.toString()), "WAITLIST", waitlistId));
        return head.getId();
    }

    /** 定时任务逐条处理过期候补；每条独立事务，过期则释放预留并顺延下一位。 */
    @Transactional
    public boolean expireOverdueById(Long id) {
        if (id == null) return false;
        RegistrationWaitlist row = waitlists.lockById(id);
        if (row == null) return false;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (!WaitlistStatus.NOTIFIED.name().equals(row.getStatus())
                || row.getExpiresAt() == null || row.getExpiresAt().isAfter(now)) {
            return false;
        }
        return expireRow(row, now);
    }

    private void expireLocked(RegistrationWaitlist row) {
        if (!expireRow(row, LocalDateTime.now(ZoneOffset.UTC))) {
            throw new BusinessException(ErrorCode.WAITLIST_STATE_CONFLICT);
        }
    }

    private boolean expireRow(RegistrationWaitlist row, LocalDateTime now) {
        int updated = waitlists.update(null, Wrappers.<RegistrationWaitlist>lambdaUpdate()
                .eq(RegistrationWaitlist::getId, row.getId())
                .eq(RegistrationWaitlist::getVersion, row.getVersion())
                .eq(RegistrationWaitlist::getStatus, WaitlistStatus.NOTIFIED.name())
                .le(RegistrationWaitlist::getExpiresAt, now)
                .set(RegistrationWaitlist::getStatus, WaitlistStatus.EXPIRED.name())
                .set(RegistrationWaitlist::getVersion, row.getVersion() + 1));
        if (updated != 1) return false;
        row.setStatus(WaitlistStatus.EXPIRED.name());
        row.setVersion(row.getVersion() + 1);
        if (row.getAssignedSlotId() != null) {
            occupancyService.changeOccupancy(row.getScheduleId(), row.getAssignedSlotId(),
                    OccupancyOperation.RELEASE_HOLD, row.getId());
            offerNext(row.getAssignedSlotId());
        }
        return true;
    }

    public static WaitView toView(RegistrationWaitlist w) {
        return new WaitView(w.getId(), w.getWaitNo(), w.getPatientId(), w.getScheduleId(),
                w.getTargetSlotId(), w.getAssignedSlotId(), w.getType(), w.getStatus(),
                OrderCreationService.instant(w.getNotifiedAt()),
                OrderCreationService.instant(w.getExpiresAt()),
                w.getConvertedRegistrationId(), w.getRejectReason());
    }

    private static boolean validStatus(String value) {
        try { WaitlistStatus.valueOf(value); return true; } catch (IllegalArgumentException e) { return false; }
    }

    private static void validatePaging(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new BusinessException(ErrorCode.REG_INVALID);
    }
}
