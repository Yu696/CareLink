package org.carelink.yu.registration.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.patient.service.PatientService;
import org.carelink.yu.registration.dto.CreatedOrder;
import org.carelink.yu.registration.entity.RegistrationOrder;
import org.carelink.yu.registration.enums.OccupancyOperation;
import org.carelink.yu.registration.enums.OrderStatus;
import org.carelink.yu.registration.enums.PayStatus;
import org.carelink.yu.registration.enums.SelectionMode;
import org.carelink.yu.registration.enums.SourceType;
import org.carelink.yu.registration.mapper.RegistrationOrderMapper;
import org.carelink.yu.registration.mapper.SlotContextRow;
import org.carelink.yu.registration.support.PaymentGateway;
import org.carelink.yu.registration.support.PaymentIds;
import org.carelink.yu.registration.support.ScheduleGateway;
import org.carelink.yu.registration.support.TriageGateway;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** R017 / R019 / R032 / R033 共用的「扣号 → 建挂号单 → 建缴费单」本地事务步骤。 */
@Service
@RequiredArgsConstructor
public class OrderCreationService {
    private static final ZoneId HOSPITAL_ZONE = ZoneId.of("Asia/Shanghai");

    private final RegistrationOrderMapper orders;
    private final ScheduleGateway scheduleGateway;
    private final OccupancyService occupancyService;
    private final PaymentGateway paymentGateway;
    private final TriageGateway triageGateway;
    private final PatientService patients;

    public record CreateCommand(Long actorUserId, Long patientId, String patientName, String patientPhone,
                                Long scheduleId, Long slotId, String sourceType, Long sourceId,
                                String selectionMode, Long recommendedDoctorId, Long previousOrderId,
                                String idempotencyKey, OccupancyOperation operation) {}

    @Transactional
    public CreatedOrder createPendingOrder(CreateCommand cmd) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        SlotContextRow ctx = scheduleGateway.getSlotContext(cmd.scheduleId(), cmd.slotId(), true);
        if (ctx == null) throw new BusinessException(ErrorCode.SCHEDULE_NOT_FOUND);
        boolean planPublished = "PUBLISHED".equals(ctx.getPlanStatus());
        boolean published = planPublished && "PUBLISHED".equals(ctx.getScheduleStatus());
        if (!published) throw new BusinessException(ErrorCode.SCHEDULE_NOT_BOOKABLE);
        if (!ctx.getStartTime().isAfter(now)) {
            throw new BusinessException(ErrorCode.SCHEDULE_NOT_BOOKABLE, "该时段已开始或已结束");
        }
        if (cmd.operation() == OccupancyOperation.ACCEPT) {
            if (!("OPEN".equals(ctx.getSlotStatus()) || "STOPPED".equals(ctx.getSlotStatus()))) {
                throw new BusinessException(ErrorCode.SCHEDULE_NOT_BOOKABLE);
            }
        } else if (!"OPEN".equals(ctx.getSlotStatus())) {
            throw new BusinessException(ErrorCode.SCHEDULE_NOT_BOOKABLE);
        }
        if (!Boolean.TRUE.equals(ctx.getOutpatientQualified())
                || !scheduleGateway.outpatientQualified(ctx.getDoctorId(), ctx.getDepartmentId())) {
            throw new BusinessException(ErrorCode.SCHEDULE_NOT_BOOKABLE, "该医生在本科室的门诊资格已失效");
        }

        // 同一就诊人相邻日期、重叠时段均算重复预约；改约排除被替换的原单。
        patients.lockPatient(cmd.patientId());
        if (orders.countActiveOverlap(cmd.patientId(), ctx.getStartTime(), ctx.getEndTime(),
                cmd.previousOrderId()) > 0) {
            throw new BusinessException(ErrorCode.DUPLICATE_APPOINTMENT);
        }

        String sourceType = normalizeSource(cmd);
        String selectionMode = null;
        Long sourceId = null;
        if (SourceType.AI_TRIAGE.name().equals(sourceType)) {
            sourceId = cmd.sourceId();
            selectionMode = cmd.selectionMode();
            if (sourceId == null || !SelectionMode.valid(selectionMode)) {
                throw new BusinessException(ErrorCode.REG_INVALID, "导诊来源须传 sourceId 与 selectionMode");
            }
            Long recommendedDoctorId = cmd.recommendedDoctorId();
            if (SelectionMode.DEPARTMENT.name().equals(selectionMode)) {
                if (recommendedDoctorId != null) {
                    throw new BusinessException(ErrorCode.REG_INVALID, "DEPARTMENT 模式不能传 recommendedDoctorId");
                }
            } else if (recommendedDoctorId == null || !recommendedDoctorId.equals(ctx.getDoctorId())) {
                throw new BusinessException(ErrorCode.TRIAGE_SOURCE_INVALID, "SELECTION_MISMATCH");
            }
            TriageGateway.Validation validation = triageGateway.validateRecommendation(
                    sourceId, cmd.patientId(), ctx.getDepartmentId(), recommendedDoctorId, cmd.actorUserId());
            if (validation == null || !validation.valid()) {
                throw new BusinessException(ErrorCode.TRIAGE_SOURCE_INVALID,
                        validation == null ? null : validation.reasonCode());
            }
        }

        // 按排班串行分配 queueNo，序号不回收。
        scheduleGateway.lockSchedule(cmd.scheduleId());
        int queueNo = orders.maxQueueNo(cmd.scheduleId()) + 1;

        RegistrationOrder order = new RegistrationOrder();
        String orderNo = PaymentIds.next("GH");
        order.setOrderNo(orderNo);
        order.setIdempotencyKey(cmd.idempotencyKey());
        order.setUserId(cmd.actorUserId());
        order.setPatientId(cmd.patientId());
        order.setPatientName(cmd.patientName());
        order.setPatientPhone(cmd.patientPhone());
        order.setDoctorId(ctx.getDoctorId());
        order.setDoctorName(ctx.getDoctorName());
        order.setDoctorTitle(ctx.getDoctorTitle());
        order.setDepartmentId(ctx.getDepartmentId());
        order.setDepartmentName(ctx.getDepartmentName());
        order.setScheduleId(cmd.scheduleId());
        order.setSlotId(cmd.slotId());
        order.setRoomId(ctx.getRoomId());
        order.setRoomName(ctx.getRoomName());
        order.setShiftPeriodId(ctx.getShiftPeriodId());
        order.setRegistrationLevelId(ctx.getRegistrationLevelId());
        order.setRegistrationLevelName(ctx.getRegistrationLevelName());
        order.setRegistrationFee(ctx.getRegistrationFee());
        order.setVisitDate(ctx.getStartTime().toInstant(ZoneOffset.UTC)
                .atZone(HOSPITAL_ZONE).toLocalDate());
        order.setStartTime(ctx.getStartTime());
        order.setEndTime(ctx.getEndTime());
        order.setQueueNo(queueNo);
        order.setPayStatus(PayStatus.UNPAID.name());
        order.setStatus(OrderStatus.PENDING_PAYMENT.name());
        order.setSourceType(sourceType);
        order.setSourceId(sourceId);
        order.setSelectionMode(selectionMode);
        order.setPreviousOrderId(cmd.previousOrderId());
        order.setVersion(0);
        order.setCreateTime(now);
        order.setUpdateTime(now);
        try {
            orders.insert(order);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.REG_IDEMPOTENCY_CONFLICT);
        }

        occupancyService.changeOccupancy(cmd.scheduleId(), cmd.slotId(), cmd.operation(), order.getId());

        PaymentGateway.Created pay;
        try {
            BigDecimal fee = ctx.getRegistrationFee();
            var item = new PaymentGateway.Item(ctx.getRegistrationLevelId(), "REGISTRATION_FEE",
                    ctx.getRegistrationLevelName(), fee, BigDecimal.ONE, fee);
            pay = paymentGateway.createOrder(new PaymentGateway.CreateCommand(
                    "REGISTRATION", orderNo, cmd.actorUserId(), cmd.patientId(),
                    "挂号费", fee, java.util.List.of(item)));
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "缴费单创建失败");
        }
        orders.update(null, com.baomidou.mybatisplus.core.toolkit.Wrappers.<RegistrationOrder>lambdaUpdate()
                .eq(RegistrationOrder::getId, order.getId())
                .set(RegistrationOrder::getPayOrderNo, pay.payOrderNo()));
        order.setPayOrderNo(pay.payOrderNo());
        return toCreated(order);
    }

    private static String normalizeSource(CreateCommand cmd) {
        String sourceType = cmd.sourceType() == null || cmd.sourceType().isBlank()
                ? SourceType.ONLINE.name() : cmd.sourceType();
        if (!SourceType.ONLINE.name().equals(sourceType) && !SourceType.AI_TRIAGE.name().equals(sourceType)) {
            throw new BusinessException(ErrorCode.REG_INVALID, "sourceType 不合法");
        }
        if (SourceType.ONLINE.name().equals(sourceType)
                && (cmd.sourceId() != null || cmd.selectionMode() != null || cmd.recommendedDoctorId() != null)) {
            throw new BusinessException(ErrorCode.REG_INVALID, "普通挂号不能传导诊字段");
        }
        return sourceType;
    }

    public static CreatedOrder toCreated(RegistrationOrder o) {
        return new CreatedOrder(o.getId(), o.getOrderNo(), o.getScheduleId(), o.getSlotId(),
                instant(o.getStartTime()), instant(o.getEndTime()), o.getQueueNo(),
                o.getRegistrationFee(), o.getPayOrderNo(), o.getStatus(), o.getPayStatus());
    }

    public static LocalDateTime local(java.time.Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    public static java.time.Instant instant(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }
}
