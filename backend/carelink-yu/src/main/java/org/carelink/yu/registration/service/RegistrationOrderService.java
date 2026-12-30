package org.carelink.yu.registration.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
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
import org.carelink.yu.registration.entity.RegistrationOrder;
import org.carelink.yu.registration.enums.OccupancyOperation;
import org.carelink.yu.registration.enums.OrderStatus;
import org.carelink.yu.registration.enums.PayStatus;
import org.carelink.yu.registration.enums.SourceType;
import org.carelink.yu.registration.mapper.RegistrationOrderMapper;
import org.carelink.yu.registration.support.AfterCommit;
import org.carelink.yu.registration.support.PaymentGateway;
import org.carelink.yu.registration.support.ScheduleGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** R017 ~ R024、REG-05、R026、R035。 */
@Service
@RequiredArgsConstructor
public class RegistrationOrderService {
    private static final Logger log = LoggerFactory.getLogger(RegistrationOrderService.class);
    private static final ZoneId HOSPITAL_ZONE = ZoneId.of("Asia/Shanghai");

    private final RegistrationOrderMapper orders;
    private final PatientService patients;
    private final ScheduleGateway scheduleGateway;
    private final OrderCreationService orderCreationService;
    private final OccupancyService occupancyService;
    private final PaymentGateway paymentGateway;
    private final RegistrationWaitlistService waitlistService;
    private final NotificationService notifications;

    // ---------- R017 ----------

    @Transactional
    public CreatedOrder createOrder(CreateOrderRequest req, String idempotencyKey) {
        validateKey(idempotencyKey);
        Long actor = SecurityUtils.userId();
        String sourceType = req.sourceType() == null || req.sourceType().isBlank()
                ? SourceType.ONLINE.name() : req.sourceType();
        if (!SourceType.ONLINE.name().equals(sourceType) && !SourceType.AI_TRIAGE.name().equals(sourceType)) {
            throw new BusinessException(ErrorCode.REG_INVALID, "sourceType 不合法");
        }
        RegistrationOrder existing = orders.findByUserKey(actor, idempotencyKey);
        if (existing != null) {
            boolean same = Objects.equals(existing.getPatientId(), req.patientId())
                    && Objects.equals(existing.getScheduleId(), req.scheduleId())
                    && Objects.equals(existing.getSlotId(), req.slotId())
                    && Objects.equals(existing.getSourceType(), sourceType)
                    && Objects.equals(existing.getSourceId(), req.sourceId())
                    && Objects.equals(existing.getSelectionMode(), req.selectionMode())
                    && existing.getPreviousOrderId() == null;
            if (same) return OrderCreationService.toCreated(existing);
            throw new BusinessException(ErrorCode.REG_IDEMPOTENCY_CONFLICT);
        }
        Patient patient = patients.getAccessiblePatient(actor, req.patientId());
        var cmd = new OrderCreationService.CreateCommand(
                actor, patient.getId(), patient.getPatientName(), patient.getPhone(),
                req.scheduleId(), req.slotId(), sourceType, req.sourceId(),
                req.selectionMode(), req.recommendedDoctorId(), null,
                idempotencyKey, OccupancyOperation.BOOK);
        return orderCreationService.createPendingOrder(cmd);
    }

    // ---------- R018 ----------

    @Transactional
    public CancelView cancelOrder(Long id, String reason) {
        Long actor = SecurityUtils.userId();
        RegistrationOrder order = orders.lockById(id);
        if (order == null) throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        if (!Objects.equals(order.getUserId(), actor)) throw new BusinessException(ErrorCode.FORBIDDEN);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        OrderStatus status = parseOrderStatus(order.getStatus());
        if (!status.occupiesSlot()) throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT);
        if (!order.getStartTime().isAfter(now)) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT, "就诊时段已开始，不能退号");
        }
        CancelOutcome outcome = cancelLocked(order, reason, "REG_CANCEL", actor, true);
        return new CancelView(order.getId(), OrderStatus.CANCELLED.name(),
                outcome.payStatus(), outcome.refundNo(), outcome.refundAmount());
    }

    // ---------- R019 ----------

    @Transactional
    public RescheduleView rescheduleOrder(Long id, RescheduleRequest req, String idempotencyKey) {
        validateKey(idempotencyKey);
        Long actor = SecurityUtils.userId();
        RegistrationOrder old = orders.lockById(id);
        if (old == null) throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        if (!Objects.equals(old.getUserId(), actor)) throw new BusinessException(ErrorCode.FORBIDDEN);

        RegistrationOrder existing = orders.findByUserKey(actor, idempotencyKey);
        if (existing != null) {
            boolean same = Objects.equals(existing.getPreviousOrderId(), old.getId())
                    && Objects.equals(existing.getScheduleId(), req.targetScheduleId())
                    && Objects.equals(existing.getSlotId(), req.targetSlotId());
            if (same) {
                return new RescheduleView(old.getId(), old.getStatus(), old.getRefundNo(),
                        OrderCreationService.toCreated(existing));
            }
            throw new BusinessException(ErrorCode.REG_IDEMPOTENCY_CONFLICT);
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        OrderStatus oldStatus = parseOrderStatus(old.getStatus());
        if (!oldStatus.occupiesSlot()) throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT);
        if (!old.getStartTime().isAfter(now)) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT, "就诊时段已开始，不能改约");
        }
        if (Objects.equals(old.getSlotId(), req.targetSlotId())) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT, "目标时段不能与原时段相同");
        }
        // 按主键固定顺序锁定新旧时段，避免并发改约互相等待。
        if (old.getSlotId() <= req.targetSlotId()) {
            scheduleGateway.lockSlot(old.getScheduleId(), old.getSlotId());
            scheduleGateway.lockSlot(req.targetScheduleId(), req.targetSlotId());
        } else {
            scheduleGateway.lockSlot(req.targetScheduleId(), req.targetSlotId());
            scheduleGateway.lockSlot(old.getScheduleId(), old.getSlotId());
        }
        Patient patient = patients.getAccessiblePatient(actor, old.getPatientId());
        var cmd = new OrderCreationService.CreateCommand(
                actor, patient.getId(), patient.getPatientName(), patient.getPhone(),
                req.targetScheduleId(), req.targetSlotId(), SourceType.ONLINE.name(),
                null, null, null, old.getId(), idempotencyKey, OccupancyOperation.BOOK);
        CreatedOrder created = orderCreationService.createPendingOrder(cmd);

        String reason = req.reason() == null || req.reason().isBlank() ? "改约" : req.reason();
        CancelOutcome outcome = cancelLocked(old, reason, "RESCHEDULE", actor, true);
        return new RescheduleView(old.getId(), OrderStatus.CANCELLED.name(),
                outcome.refundNo(), created);
    }

    // ---------- R020 ~ R022 ----------

    @Transactional
    public OrderView checkIn(Long id) {
        RegistrationOrder order = orders.lockById(id);
        if (order == null) throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        Long actor = SecurityUtils.currentUser().userId();
        return checkInLocked(order, actor, resolveCheckInChannel(actor, order), null);
    }

    /** R020 内部版：沈组经 X-Actor-User-Id 传实际操作人账号，remark 仅落审计。 */
    @Transactional
    public OrderView checkInInternal(Long id, Long actorUserId, String remark) {
        RegistrationOrder order = orders.lockById(id);
        if (order == null) throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        return checkInLocked(order, actorUserId, resolveCheckInChannel(actorUserId, order), remark);
    }

    private OrderView checkInLocked(RegistrationOrder order, Long actor, String operatorType, String remark) {
        if (OrderStatus.CHECKED_IN.name().equals(order.getStatus())) {
            return toView(order);
        }
        if (!OrderStatus.RESERVED.name().equals(order.getStatus())) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT);
        }
        if (!LocalDate.now(HOSPITAL_ZONE).equals(order.getVisitDate())) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT, "仅就诊当日可签到");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int updated = orders.update(null, Wrappers.<RegistrationOrder>lambdaUpdate()
                .eq(RegistrationOrder::getId, order.getId())
                .eq(RegistrationOrder::getVersion, order.getVersion())
                .eq(RegistrationOrder::getStatus, OrderStatus.RESERVED.name())
                .set(RegistrationOrder::getStatus, OrderStatus.CHECKED_IN.name())
                .set(RegistrationOrder::getCheckedInAt, now)
                .set(RegistrationOrder::getVersion, order.getVersion() + 1));
        if (updated != 1) throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT);
        log.info("R020 check-in actor={} operatorType={} remark={} orderId={}",
                actor, operatorType, remark, order.getId());
        return toView(orders.selectById(order.getId()));
    }

    @Transactional
    public OrderView visitComplete(Long id) {
        RegistrationOrder order = orders.lockById(id);
        if (order == null) throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        requireDoctorOrAdmin(SecurityUtils.currentUser(), order);
        return completeVisitLocked(order);
    }

    /** R021 内部版：仅本人接诊医生可完诊。 */
    @Transactional
    public OrderView visitCompleteInternal(Long id, Long actorUserId) {
        RegistrationOrder order = orders.lockById(id);
        if (order == null) throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        requireAttendingDoctor(actorUserId, order);
        return completeVisitLocked(order);
    }

    private OrderView completeVisitLocked(RegistrationOrder order) {
        if (!OrderStatus.CHECKED_IN.name().equals(order.getStatus())) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT, "签到后才能完成就诊");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int updated = orders.update(null, Wrappers.<RegistrationOrder>lambdaUpdate()
                .eq(RegistrationOrder::getId, order.getId())
                .eq(RegistrationOrder::getVersion, order.getVersion())
                .eq(RegistrationOrder::getStatus, OrderStatus.CHECKED_IN.name())
                .set(RegistrationOrder::getStatus, OrderStatus.VISITED.name())
                .set(RegistrationOrder::getVisitFinishedAt, now)
                .set(RegistrationOrder::getVersion, order.getVersion() + 1));
        if (updated != 1) throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT);
        return toView(orders.selectById(order.getId()));
    }

    @Transactional
    public OrderView noShow(Long id) {
        LoginUser login = SecurityUtils.currentUser();
        RegistrationOrder order = orders.lockById(id);
        if (order == null) throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        requireDoctorOrAdmin(login, order);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (!OrderStatus.RESERVED.name().equals(order.getStatus()) || !order.getEndTime().isBefore(now)) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT, "仅已过就诊时段且未签到的预约可标记爽约");
        }
        int updated = orders.update(null, Wrappers.<RegistrationOrder>lambdaUpdate()
                .eq(RegistrationOrder::getId, id)
                .eq(RegistrationOrder::getVersion, order.getVersion())
                .eq(RegistrationOrder::getStatus, OrderStatus.RESERVED.name())
                .set(RegistrationOrder::getStatus, OrderStatus.NO_SHOW.name())
                .set(RegistrationOrder::getVersion, order.getVersion() + 1));
        if (updated != 1) throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT);
        return toView(orders.selectById(id));
    }

    // ---------- R023 / R024 ----------

    public OrderView getOrder(Long id) {
        LoginUser login = SecurityUtils.currentUser();
        RegistrationOrder order = orders.selectById(id);
        if (order == null) throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        if (!canView(login, order)) throw new BusinessException(ErrorCode.FORBIDDEN);
        return toView(order);
    }

    public PageResult<OrderView> listOrders(Long patientId, Long doctorId, Long departmentId,
                                           LocalDate visitDate, String orderNo, String status,
                                           String payStatus, int page, int size) {
        LoginUser login = SecurityUtils.currentUser();
        validatePaging(page, size);
        if (status != null && !status.isBlank() && !validOrderStatus(status)) {
            throw new BusinessException(ErrorCode.REG_INVALID, "status 不合法");
        }
        if (payStatus != null && !payStatus.isBlank() && !validPayStatus(payStatus)) {
            throw new BusinessException(ErrorCode.REG_INVALID, "payStatus 不合法");
        }
        boolean admin = login.hasRole("ADMIN");
        Long myDoctorId = scheduleGateway.doctorIdOfUser(login.userId());
        boolean doctorView = !admin && login.hasRole("DOCTOR") && myDoctorId != null;

        var query = Wrappers.<RegistrationOrder>lambdaQuery();
        if (doctorView) {
            if (doctorId != null && !doctorId.equals(myDoctorId)) {
                throw new BusinessException(ErrorCode.FORBIDDEN);
            }
            query.eq(RegistrationOrder::getDoctorId, myDoctorId);
            if (patientId != null) query.eq(RegistrationOrder::getPatientId, patientId);
        } else if (admin) {
            if (patientId != null) query.eq(RegistrationOrder::getPatientId, patientId);
            if (doctorId != null) query.eq(RegistrationOrder::getDoctorId, doctorId);
        } else {
            if (patientId != null) {
                if (!patients.hasActiveRelation(login.userId(), patientId)) {
                    throw new BusinessException(ErrorCode.FORBIDDEN);
                }
                query.eq(RegistrationOrder::getPatientId, patientId);
            } else {
                List<Long> authorized = patients.activePatientIds(login.userId());
                if (authorized.isEmpty()) {
                    query.eq(RegistrationOrder::getUserId, login.userId());
                } else {
                    query.and(w -> w.eq(RegistrationOrder::getUserId, login.userId())
                            .or().in(RegistrationOrder::getPatientId, authorized));
                }
            }
            if (doctorId != null) query.eq(RegistrationOrder::getDoctorId, doctorId);
        }
        if (departmentId != null) query.eq(RegistrationOrder::getDepartmentId, departmentId);
        if (visitDate != null) query.eq(RegistrationOrder::getVisitDate, visitDate);
        if (orderNo != null && !orderNo.isBlank()) query.eq(RegistrationOrder::getOrderNo, orderNo);
        if (status != null && !status.isBlank()) query.eq(RegistrationOrder::getStatus, status);
        if (payStatus != null && !payStatus.isBlank()) query.eq(RegistrationOrder::getPayStatus, payStatus);
        query.orderByDesc(RegistrationOrder::getCreateTime).orderByDesc(RegistrationOrder::getId);
        Page<RegistrationOrder> result = orders.selectPage(new Page<>(page, size), query);
        List<OrderView> items = result.getRecords().stream().map(RegistrationOrderService::toView).toList();
        return new PageResult<>(items, page, size, result.getTotal());
    }

    /** R024 内部版：沈组医生工作台按本人出诊查询订单，X-Actor-User-Id 必须映射到医生且与 doctorId 一致。 */
    public PageResult<OrderView> listOrdersInternal(Long actorUserId, Long patientId, Long doctorId,
                                                    Long departmentId, LocalDate visitDate, String orderNo,
                                                    String status, String payStatus, int page, int size) {
        validatePaging(page, size);
        if (status != null && !status.isBlank() && !validOrderStatus(status)) {
            throw new BusinessException(ErrorCode.REG_INVALID, "status 不合法");
        }
        if (payStatus != null && !payStatus.isBlank() && !validPayStatus(payStatus)) {
            throw new BusinessException(ErrorCode.REG_INVALID, "payStatus 不合法");
        }
        Long myDoctorId = scheduleGateway.doctorIdOfUser(actorUserId);
        if (myDoctorId == null) throw new BusinessException(ErrorCode.FORBIDDEN);
        if (doctorId != null && !doctorId.equals(myDoctorId)) throw new BusinessException(ErrorCode.FORBIDDEN);

        var query = Wrappers.<RegistrationOrder>lambdaQuery().eq(RegistrationOrder::getDoctorId, myDoctorId);
        if (patientId != null) query.eq(RegistrationOrder::getPatientId, patientId);
        if (departmentId != null) query.eq(RegistrationOrder::getDepartmentId, departmentId);
        if (visitDate != null) query.eq(RegistrationOrder::getVisitDate, visitDate);
        if (orderNo != null && !orderNo.isBlank()) query.eq(RegistrationOrder::getOrderNo, orderNo);
        if (status != null && !status.isBlank()) query.eq(RegistrationOrder::getStatus, status);
        if (payStatus != null && !payStatus.isBlank()) query.eq(RegistrationOrder::getPayStatus, payStatus);
        query.orderByDesc(RegistrationOrder::getCreateTime).orderByDesc(RegistrationOrder::getId);
        Page<RegistrationOrder> result = orders.selectPage(new Page<>(page, size), query);
        List<OrderView> items = result.getRecords().stream().map(RegistrationOrderService::toView).toList();
        return new PageResult<>(items, page, size, result.getTotal());
    }

    // ---------- REG-05 ----------

    /** REG-05 confirmPayment：核对两张单与金额，PENDING_PAYMENT → RESERVED。 */
    @Transactional
    public OrderView confirmPayment(String orderNo, String payOrderNo, BigDecimal paidAmount, Instant paidAt) {
        if (orderNo == null || orderNo.isBlank() || payOrderNo == null || payOrderNo.isBlank()
                || paidAmount == null) {
            throw new BusinessException(ErrorCode.REG_INVALID);
        }
        RegistrationOrder order = orders.lockByOrderNo(orderNo);
        if (order == null) throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        if (order.getPayOrderNo() != null && !order.getPayOrderNo().equals(payOrderNo)) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT, "缴费单号不一致");
        }
        if (paidAmount.compareTo(order.getRegistrationFee()) != 0) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT, "缴费金额不一致");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (OrderStatus.PENDING_PAYMENT.name().equals(order.getStatus())) {
            if (!order.getStartTime().isAfter(now)) {
                throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT, "就诊时段已开始，不能支付");
            }
            LocalDateTime paidTime = OrderCreationService.local(paidAt == null ? Instant.now() : paidAt);
            int updated = orders.update(null, Wrappers.<RegistrationOrder>lambdaUpdate()
                    .eq(RegistrationOrder::getId, order.getId())
                    .eq(RegistrationOrder::getVersion, order.getVersion())
                    .eq(RegistrationOrder::getStatus, OrderStatus.PENDING_PAYMENT.name())
                    .set(RegistrationOrder::getStatus, OrderStatus.RESERVED.name())
                    .set(RegistrationOrder::getPayStatus, PayStatus.PAID.name())
                    .set(RegistrationOrder::getPaidAt, paidTime)
                    .set(RegistrationOrder::getVersion, order.getVersion() + 1));
            if (updated != 1) throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT);
            OrderView view = toView(orders.selectById(order.getId()));
            AfterCommit.run(() -> notifications.send(List.of(order.getUserId()), "REGISTRATION_SUCCESS",
                    Map.of("orderNo", order.getOrderNo()), "REGISTRATION", order.getId()));
            return view;
        }
        if (PayStatus.PAID.name().equals(order.getPayStatus())
                && (OrderStatus.RESERVED.name().equals(order.getStatus())
                || OrderStatus.CHECKED_IN.name().equals(order.getStatus())
                || OrderStatus.VISITED.name().equals(order.getStatus()))) {
            return toView(order);
        }
        throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT);
    }

    // ---------- R026 / R035 ----------

    public VisitValidView visitValid(Long registrationId, Long patientId, LocalDate visitDate) {
        if (registrationId == null || patientId == null) throw new BusinessException(ErrorCode.REG_INVALID);
        RegistrationOrder order = orders.selectById(registrationId);
        boolean valid = order != null
                && Objects.equals(order.getPatientId(), patientId)
                && (visitDate == null || Objects.equals(order.getVisitDate(), visitDate))
                && OrderStatus.valueOf(order.getStatus()).validForVisit();
        if (!valid) return new VisitValidView(false, registrationId, patientId, null, null, null, null, null);
        return new VisitValidView(true, order.getId(), order.getPatientId(), order.getDoctorId(),
                order.getDepartmentId(), order.getVisitDate(), order.getSlotId(), order.getStatus());
    }

    public RegistrationSummaryView summary(Long registrationId, Long patientId) {
        if (registrationId == null || patientId == null) throw new BusinessException(ErrorCode.REG_INVALID);
        RegistrationOrder order = orders.selectById(registrationId);
        if (order == null) throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        if (!Objects.equals(order.getPatientId(), patientId)) throw new BusinessException(ErrorCode.FORBIDDEN);
        return new RegistrationSummaryView(order.getId(), order.getPatientId(), order.getUserId(), order.getDoctorId(),
                order.getDepartmentId(), order.getVisitDate(),
                OrderCreationService.instant(order.getStartTime()),
                OrderCreationService.instant(order.getEndTime()), order.getStatus());
    }

    // ---------- shared cancellation ----------

    record CancelOutcome(String payStatus, String refundNo, BigDecimal refundAmount) {}

    /** 在已锁旧单的本地事务内按状态关闭缴费或全额退款、释放号源一次并顺延候补。 */
    CancelOutcome cancelLocked(RegistrationOrder order, String reason, String refundReasonCode,
                               Long actor, boolean offerNext) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        String oldStatus = order.getStatus();
        String newPayStatus;
        String refundNo = null;
        LocalDateTime refundedAt = null;
        BigDecimal refundAmount = null;

        if (OrderStatus.PENDING_PAYMENT.name().equals(oldStatus)) {
            try {
                if (order.getPayOrderNo() != null) {
                    paymentGateway.closeUnpaid(order.getPayOrderNo(), "REGISTRATION", order.getOrderNo(), actor);
                }
            } catch (BusinessException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "缴费单关闭失败");
            }
            newPayStatus = PayStatus.UNPAID.name();
        } else if (OrderStatus.RESERVED.name().equals(oldStatus)) {
            PaymentGateway.Refunded refunded;
            try {
                refunded = paymentGateway.refundFull(order.getPayOrderNo(), "REGISTRATION",
                        order.getOrderNo(), refundReasonCode, reason, actor);
            } catch (BusinessException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new BusinessException(ErrorCode.PAYMENT_FAILED, "缴费单退款失败");
            }
            newPayStatus = PayStatus.REFUNDED.name();
            refundNo = refunded.refundNo();
            refundAmount = refunded.refundAmount() == null
                    ? order.getRegistrationFee() : refunded.refundAmount();
            refundedAt = refunded.refundedAt() == null ? now
                    : OrderCreationService.local(refunded.refundedAt());
        } else {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT);
        }

        String cancelReason = reason == null || reason.isBlank() ? null : reason.strip();
        int updated = orders.update(null, Wrappers.<RegistrationOrder>lambdaUpdate()
                .eq(RegistrationOrder::getId, order.getId())
                .eq(RegistrationOrder::getVersion, order.getVersion())
                .eq(RegistrationOrder::getStatus, oldStatus)
                .set(RegistrationOrder::getStatus, OrderStatus.CANCELLED.name())
                .set(RegistrationOrder::getPayStatus, newPayStatus)
                .set(RegistrationOrder::getRefundNo, refundNo)
                .set(RegistrationOrder::getRefundedAt, refundedAt)
                .set(RegistrationOrder::getCancelledAt, now)
                .set(RegistrationOrder::getCancelReason, cancelReason)
                .set(RegistrationOrder::getVersion, order.getVersion() + 1));
        if (updated != 1) throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT);

        occupancyService.changeOccupancy(order.getScheduleId(), order.getSlotId(),
                OccupancyOperation.RELEASE_ORDER, order.getId());
        if (offerNext) {
            waitlistService.offerNext(order.getSlotId());
        }

        order.setStatus(OrderStatus.CANCELLED.name());
        order.setPayStatus(newPayStatus);
        order.setRefundNo(refundNo);
        order.setRefundedAt(refundedAt);
        order.setCancelledAt(now);
        order.setCancelReason(cancelReason);
        order.setVersion(order.getVersion() + 1);

        String template = PayStatus.REFUNDED.name().equals(newPayStatus)
                ? "REGISTRATION_REFUND" : "REGISTRATION_CANCELLED";
        Long ownerId = order.getUserId();
        Long orderId = order.getId();
        String orderNo = order.getOrderNo();
        AfterCommit.run(() -> notifications.send(List.of(ownerId), template,
                Map.of("orderNo", orderNo), "REGISTRATION", orderId));
        return new CancelOutcome(newPayStatus, refundNo, refundAmount);
    }

    // ---------- helpers ----------

    /** R020 双通道：患者本人自助，或接诊医生代签。管理员、护士等不可代签。 */
    private String resolveCheckInChannel(Long actorUserId, RegistrationOrder order) {
        if (patients.isSelf(actorUserId, order.getPatientId())) return "PATIENT";
        requireAttendingDoctor(actorUserId, order);
        return "DOCTOR";
    }

    private void requireAttendingDoctor(Long actorUserId, RegistrationOrder order) {
        Long doctorId = scheduleGateway.doctorIdOfUser(actorUserId);
        if (doctorId == null || !doctorId.equals(order.getDoctorId())
                || !scheduleGateway.outpatientQualified(doctorId, order.getDepartmentId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
    }

    private void requireDoctorOrAdmin(LoginUser login, RegistrationOrder order) {
        if (login.hasRole("ADMIN")) return;
        if (!login.hasRole("DOCTOR")) throw new BusinessException(ErrorCode.FORBIDDEN);
        Long doctorId = scheduleGateway.requireQualifiedDoctor(login.userId(), order.getDepartmentId());
        if (!doctorId.equals(order.getDoctorId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
    }

    private boolean canView(LoginUser login, RegistrationOrder order) {
        if (login.hasRole("ADMIN")) return true;
        if (Objects.equals(order.getUserId(), login.userId())) return true;
        if (patients.hasActiveRelation(login.userId(), order.getPatientId())) return true;
        if (!login.hasRole("DOCTOR")) return false;
        Long doctorId = scheduleGateway.doctorIdOfUser(login.userId());
        return doctorId != null && doctorId.equals(order.getDoctorId());
    }

    public static OrderView toView(RegistrationOrder o) {
        return new OrderView(o.getId(), o.getOrderNo(), o.getScheduleId(), o.getSlotId(),
                OrderCreationService.instant(o.getStartTime()), OrderCreationService.instant(o.getEndTime()),
                o.getQueueNo(), o.getRegistrationFee(), o.getPayOrderNo(), o.getStatus(), o.getPayStatus(),
                o.getPatientId(), o.getPatientName(), o.getDoctorId(), o.getDoctorName(),
                o.getDepartmentId(), o.getDepartmentName(), o.getRoomName(), o.getVisitDate(),
                o.getRegistrationLevelName(), o.getSourceType(), o.getSourceId(), o.getSelectionMode(),
                o.getPreviousOrderId(), o.getRefundNo(),
                OrderCreationService.instant(o.getPaidAt()), OrderCreationService.instant(o.getRefundedAt()),
                OrderCreationService.instant(o.getCheckedInAt()),
                OrderCreationService.instant(o.getVisitFinishedAt()),
                OrderCreationService.instant(o.getCancelledAt()), o.getCancelReason());
    }

    private static OrderStatus parseOrderStatus(String value) {
        try {
            return OrderStatus.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.ORDER_STATE_CONFLICT);
        }
    }

    private static boolean validOrderStatus(String value) {
        try { OrderStatus.valueOf(value); return true; } catch (IllegalArgumentException e) { return false; }
    }

    private static boolean validPayStatus(String value) {
        try { PayStatus.valueOf(value); return true; } catch (IllegalArgumentException e) { return false; }
    }

    private static void validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw new BusinessException(ErrorCode.REG_INVALID, "缺少或非法的 Idempotency-Key");
        }
    }

    private static void validatePaging(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new BusinessException(ErrorCode.REG_INVALID);
    }
}
