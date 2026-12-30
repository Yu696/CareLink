package org.carelink.yu.payment;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.carelink.common.PageResult;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.auth.ServiceIdentity;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 公共缴费 C11：建单、模拟支付、关闭未支付单、全额退款与查询。
 * 组内入口 PAY-01~05，跨组入口 PAY-C01~04，患者 Web 入口 OP-06/07/10。
 */
@Service
@RequiredArgsConstructor
public class PaymentService {
    public static final String PENDING = "PENDING_PAYMENT";
    public static final String PAID = "PAID";
    public static final String CLOSED = "CLOSED";
    public static final String REFUNDED = "REFUNDED";
    public static final String REGISTRATION = "REGISTRATION";
    public static final String INPATIENT = "INPATIENT_SETTLEMENT";
    public static final String EXAM = "EXAM_ORDER";
    public static final String PRESCRIPTION = "PRESCRIPTION";

    public static final List<String> BIZ_TYPES = List.of(REGISTRATION, INPATIENT, EXAM, PRESCRIPTION);
    private static final Set<String> INPATIENT_ITEMS = Set.of("BED_FEE", "CARE_FEE", "TREATMENT_FEE", "OTHER");
    private static final Set<String> EXAM_ITEMS = Set.of("EXAM_FEE", "LAB_FEE");
    private static final Set<String> PRESCRIPTION_ITEMS = Set.of("DRUG_FEE");
    private static final Set<String> REGISTRATION_REFUND_REASONS = Set.of("REG_CANCEL", "RESCHEDULE", "SUSPENSION");
    private static final Set<String> CLOSE_REASONS = Set.of("REG_CANCEL", "RESCHEDULE", "SUSPENSION",
            "INPATIENT_CANCEL", "EXAM_CANCEL", "PRESCRIPTION_CANCEL", "OUT_OF_STOCK");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999.99");
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("999999999.999");

    private final PaymentOrderMapper orders;
    private final PaymentOrderItemMapper items;
    private final PaymentTransactionMapper transactions;
    private final RefundRecordMapper refunds;
    private final PatientAccessPort patientAccess;
    private final PaymentNotifier notifier;
    private final PatientCheckInService checkIns;
    private final ObjectProvider<RegistrationPaymentPort> registrationPort;

    @Value("${carelink.payment.mock-enabled:false}")
    private boolean mockEnabled;

    // ---------------------------------------------------------- 对象定义

    public record PaymentItemCreate(Long sourceId, String itemType, String itemName, BigDecimal unitPrice,
                                    BigDecimal quantity, BigDecimal amount) {}

    public record PaymentCreate(String bizType, String bizOrderNo, Long userId, Long patientId, String title,
                                BigDecimal amount, List<PaymentItemCreate> items) {}

    public record PaymentItemView(Long sourceId, String itemType, String itemName, BigDecimal unitPrice,
                                  BigDecimal quantity, BigDecimal amount) {}

    public record PaymentTransactionBrief(String transactionNo, String channel, String status, Instant paidAt) {}

    public record RefundBrief(String refundNo, BigDecimal refundAmount, Instant refundedAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PaymentView(String payOrderNo, String bizType, String bizOrderNo, String title, BigDecimal amount,
                              BigDecimal paidAmount, BigDecimal refundedAmount, String status, Instant paidAt,
                              Instant closedAt, List<PaymentItemView> items,
                              PaymentTransactionBrief transaction, RefundBrief refund, Boolean selfPatient,
                              boolean checkInEnabled) {}

    public record Summary(String payOrderNo, String bizType, String bizOrderNo, String title,
                          BigDecimal amount, String status, Instant createdAt) {}

    @Transactional(readOnly = true)
    public PageResult<Summary> listOwn(LoginUser actor, String bizType, String status, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new BusinessException(ErrorCode.INVALID);
        if (bizType != null) validateBizType(bizType);
        if (status != null && !Set.of(PENDING, PAID, CLOSED, REFUNDED).contains(status))
            throw new BusinessException(ErrorCode.INVALID);
        var query = Wrappers.<PaymentOrder>lambdaQuery()
                .eq(PaymentOrder::getUserId, actor.userId())
                .eq(bizType != null, PaymentOrder::getBizType, bizType)
                .eq(status != null, PaymentOrder::getStatus, status)
                .orderByDesc(PaymentOrder::getCreateTime, PaymentOrder::getId);
        Page<PaymentOrder> result = orders.selectPage(new Page<>(page, size), query);
        return new PageResult<>(result.getRecords().stream().map(o -> new Summary(
                o.getPayOrderNo(), o.getBizType(), o.getBizOrderNo(), o.getTitle(), o.getAmount(),
                o.getStatus(), o.getCreateTime().toInstant(java.time.ZoneOffset.UTC))).toList(),
                page, size, result.getTotal());
    }

    PaymentOrder requireCheckIn(String payOrderNo, LoginUser actor, Long sourceId) {
        var order = orderByNo(payOrderNo);
        if (!actor.hasRole("PATIENT") || !order.getUserId().equals(actor.userId())
                || !patientAccess.isSelf(actor.userId(), order.getPatientId())
                || !patientAccess.canPay(actor.userId(), order.getPatientId()))
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅就诊人本人可签到");
        if (!PAID.equals(order.getStatus()))
            throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT, "仅已支付且未退款的缴费单可签到");
        if (EXAM.equals(order.getBizType())) {
            if (sourceId == null || sourceId < 1 || !items.exists(Wrappers.<PaymentOrderItem>lambdaQuery()
                    .eq(PaymentOrderItem::getOrderId, order.getId()).eq(PaymentOrderItem::getSourceId, sourceId)))
                throw new BusinessException(ErrorCode.INVALID, "请选择本单内的检查分项");
        } else if (!PRESCRIPTION.equals(order.getBizType()) || sourceId != null) {
            throw new BusinessException(ErrorCode.INVALID, "处方须按整单签到，其他业务请使用对应入口");
        }
        return order;
    }

    public record PaymentOrderCreateVO(String payOrderNo, String bizType, String bizOrderNo, BigDecimal amount,
                                       String status) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PaymentOrderInternalVO(String payOrderNo, String bizType, String bizOrderNo, Long patientId,
                                         BigDecimal amount, BigDecimal paidAmount, BigDecimal refundedAmount,
                                         String status, Instant paidAt, String transactionNo, String refundNo) {}

    public record RefundCreateVO(String refundNo, String payOrderNo, BigDecimal refundAmount, Instant refundedAt,
                                 String status) {}

    public record CloseVO(String payOrderNo, String status, Instant closedAt) {}

    private record ValidItem(Long sourceId, String itemType, String itemName, BigDecimal unitPrice,
                             BigDecimal quantity, BigDecimal amount) {}

    private record ValidCreate(String bizType, String bizOrderNo, Long userId, Long patientId, String title,
                               BigDecimal amount, List<ValidItem> items, String signature) {}

    // ------------------------------------------------------ 组内 PAY 方法

    /** PAY-01：建缴费单（组内挂号流程调用，也用于 PAY-C01 的跨组实现）。 */
    @Transactional
    public PaymentOrderCreateVO createOrder(PaymentCreate create, Long actorUserId) {
        return doCreate(validateCreate(create, false));
    }

    /** PAY-C01：跨组建单，仅接受住院结算、检查、药费；按服务身份校验业务范围。 */
    @Transactional
    public PaymentOrderCreateVO createOrderInternal(PaymentCreate create) {
        if (create == null) throw new BusinessException(ErrorCode.INVALID);
        ServiceIdentity.current().requirePayment(create.bizType());
        return doCreate(validateCreate(create, true));
    }

    /** PAY-02：模拟支付，仅更新缴费单与流水，不直接调用 REG-05。 */
    @Transactional
    public PaymentView payMock(String payOrderNo, LoginUser actor) {
        return doPayMock(orderByNo(payOrderNo), actor);
    }

    /** PAY-03：关闭未支付缴费单（组内业务撤销）。 */
    @Transactional
    public CloseVO closeUnpaid(String payOrderNo, String bizType, String bizOrderNo, Long actorUserId) {
        return doClose(payOrderNo, bizType, bizOrderNo, null);
    }

    /** PAY-04：按原流水全额退款（组内业务撤销）。 */
    @Transactional
    public RefundCreateVO refundFull(String payOrderNo, String bizType, String bizOrderNo, String reasonCode,
                                     String reason, Long actorUserId) {
        return doRefund(payOrderNo, bizType, bizOrderNo, reasonCode, reason, actorUserId);
    }

    /** PAY-05：按缴费单号或（业务类型、业务单号）查询，校验归属。 */
    @Transactional(readOnly = true)
    public PaymentView findPayment(String payOrderNo, String bizType, String bizOrderNo, Long actorUserId) {
        return findPayment(payOrderNo, bizType, bizOrderNo, actorUserId, false);
    }

    /** PAY-C04：跨组关闭未支付单；按缴费单业务类型校验服务身份范围（挂号费不可跨组关闭）。 */
    @Transactional
    public CloseVO closeUnpaidInternal(String payOrderNo, String bizType, String bizOrderNo, String reasonCode) {
        var order = orderByNo(payOrderNo);
        ServiceIdentity.current().requirePayment(order.getBizType());
        if (reasonCode == null || reasonCode.isBlank()) throw new BusinessException(ErrorCode.INVALID);
        if (!CLOSE_REASONS.contains(reasonCode) || !closeReasons(order.getBizType()).contains(reasonCode))
            throw new BusinessException(ErrorCode.INVALID);
        return doClose(payOrderNo, bizType, bizOrderNo, reasonCode);
    }

    /** PAY-C03：跨组全额退款；按缴费单业务类型校验服务身份范围（挂号费不可跨组退款）。 */
    @Transactional
    public RefundCreateVO refundFullInternal(String payOrderNo, String bizType, String bizOrderNo, String reasonCode,
                                             String reason) {
        var order = orderByNo(payOrderNo);
        ServiceIdentity.current().requirePayment(order.getBizType());
        return doRefund(payOrderNo, bizType, bizOrderNo, reasonCode, reason, null);
    }

    /** PAY-C02：跨组查单（只读）；按缴费单业务类型校验服务身份范围。 */
    @Transactional(readOnly = true)
    public PaymentOrderInternalVO findInternal(String payOrderNo) {
        var order = orderByNo(payOrderNo);
        ServiceIdentity.current().requirePayment(order.getBizType());
        return internalView(order);
    }

    // ------------------------------------------------------ 患者 Web 流程

    /**
     * OP-06：患者模拟支付。REGISTRATION 由流程层先核对时段并调用 PAY-02，再调用 REG-05 确认挂号；
     * 挂号回写依赖不可用时直接拒绝支付（503），不允许缴费单已付而挂号单仍待支付。
     */
    @Transactional
    public PaymentView payWeb(String payOrderNo, LoginUser actor) {
        var order = orderByNo(payOrderNo);
        boolean pendingRegistration = REGISTRATION.equals(order.getBizType()) && PENDING.equals(order.getStatus());
        var port = pendingRegistration ? registrationPort.getIfAvailable() : null;
        if (pendingRegistration && port == null) throw new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE);
        if (port != null) port.assertRegistrationPayable(order.getBizOrderNo());
        var view = doPayMock(order, actor);
        if (port != null) port.confirmPayment(order.getBizOrderNo(), order.getPayOrderNo(), view.paidAmount(), view.paidAt());
        return view;
    }

    /** OP-07：患者查看本人缴费单详情。 */
    @Transactional(readOnly = true)
    public PaymentView findOwnByPayOrderNo(String payOrderNo, LoginUser actor) {
        var order = orderByNo(payOrderNo);
        if (!order.getUserId().equals(actor.userId())) throw new BusinessException(ErrorCode.FORBIDDEN);
        return view(order);
    }

    /** OP-10：患者按业务类型和业务单号找回本人缴费单。 */
    @Transactional(readOnly = true)
    public PaymentView findOwnByBiz(String bizType, String bizOrderNo, LoginUser actor) {
        validateBizType(bizType);
        if (bizOrderNo == null || bizOrderNo.isBlank()) throw new BusinessException(ErrorCode.INVALID);
        var order = orders.selectOne(Wrappers.<PaymentOrder>lambdaQuery()
                .eq(PaymentOrder::getBizType, bizType).eq(PaymentOrder::getBizOrderNo, bizOrderNo.strip()));
        if (order == null) throw new BusinessException(ErrorCode.PAY_NOT_FOUND);
        if (!order.getUserId().equals(actor.userId())) throw new BusinessException(ErrorCode.FORBIDDEN);
        return view(order);
    }

    // ---------------------------------------------------------- 核心实现

    private PaymentOrderCreateVO doCreate(ValidCreate input) {
        if (!patientAccess.canPay(input.userId(), input.patientId()))
            throw new BusinessException(ErrorCode.FORBIDDEN);

        var existing = orders.selectOne(Wrappers.<PaymentOrder>lambdaQuery()
                .eq(PaymentOrder::getBizType, input.bizType())
                .eq(PaymentOrder::getBizOrderNo, input.bizOrderNo()));
        if (existing != null) return replayCreate(existing, input);

        var order = new PaymentOrder();
        order.setPayOrderNo("PAY" + IdWorker.getIdStr());
        order.setBizType(input.bizType());
        order.setBizOrderNo(input.bizOrderNo());
        order.setUserId(input.userId());
        order.setPatientId(input.patientId());
        order.setTitle(input.title());
        order.setAmount(input.amount());
        order.setPaidAmount(BigDecimal.ZERO.setScale(2));
        order.setRefundedAmount(BigDecimal.ZERO.setScale(2));
        order.setStatus(PENDING);
        order.setVersion(0);
        try {
            orders.insert(order);
        } catch (DuplicateKeyException e) {
            var raced = orders.selectOne(Wrappers.<PaymentOrder>lambdaQuery()
                    .eq(PaymentOrder::getBizType, input.bizType())
                    .eq(PaymentOrder::getBizOrderNo, input.bizOrderNo()));
            if (raced != null) return replayCreate(raced, input);
            throw new BusinessException(ErrorCode.PAY_IDEMPOTENCY_CONFLICT);
        }
        for (ValidItem item : input.items()) {
            var row = new PaymentOrderItem();
            row.setOrderId(order.getId());
            row.setItemType(item.itemType());
            row.setItemName(item.itemName());
            row.setUnitPrice(item.unitPrice());
            row.setQuantity(item.quantity());
            row.setAmount(item.amount());
            row.setSourceId(item.sourceId());
            items.insert(row);
        }
        notifier.orderCreated(order.getUserId(), order.getBizType(), order.getId(), order.getPayOrderNo());
        return new PaymentOrderCreateVO(order.getPayOrderNo(), order.getBizType(), order.getBizOrderNo(),
                order.getAmount(), order.getStatus());
    }

    private PaymentOrderCreateVO replayCreate(PaymentOrder existing, ValidCreate input) {
        var storedItems = items.selectList(Wrappers.<PaymentOrderItem>lambdaQuery()
                .eq(PaymentOrderItem::getOrderId, existing.getId()));
        String storedSignature = signature(existing.getAmount(), existing.getPatientId(), existing.getUserId(),
                storedItems.stream().map(i -> new ValidItem(i.getSourceId(), i.getItemType(), i.getItemName(),
                        i.getUnitPrice(), i.getQuantity(), i.getAmount())).toList());
        if (!storedSignature.equals(input.signature()))
            throw new BusinessException(ErrorCode.PAY_IDEMPOTENCY_CONFLICT);
        return new PaymentOrderCreateVO(existing.getPayOrderNo(), existing.getBizType(), existing.getBizOrderNo(),
                existing.getAmount(), existing.getStatus());
    }

    private PaymentView doPayMock(PaymentOrder order, LoginUser actor) {
        if (actor == null || !order.getUserId().equals(actor.userId()))
            throw new BusinessException(ErrorCode.FORBIDDEN);
        if (!patientAccess.canPay(actor.userId(), order.getPatientId()))
            throw new BusinessException(ErrorCode.FORBIDDEN);
        if (PAID.equals(order.getStatus())) return view(order);
        if (!PENDING.equals(order.getStatus()))
            throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT);
        if (!mockEnabled) throw new BusinessException(ErrorCode.PAY_MOCK_DISABLED);

        Instant now = now();
        int updated = orders.update(null, Wrappers.<PaymentOrder>lambdaUpdate()
                .eq(PaymentOrder::getId, order.getId())
                .eq(PaymentOrder::getStatus, PENDING)
                .set(PaymentOrder::getStatus, PAID)
                .set(PaymentOrder::getPaidAmount, order.getAmount())
                .set(PaymentOrder::getPaidAt, now)
                .set(PaymentOrder::getVersion, order.getVersion() + 1));
        if (updated != 1) {
            var fresh = orders.selectById(order.getId());
            if (fresh != null && PAID.equals(fresh.getStatus())) return view(fresh);
            throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT);
        }
        var tx = new PaymentTransaction();
        tx.setTransactionNo("TXN" + IdWorker.getIdStr());
        tx.setOrderId(order.getId());
        tx.setChannel("MOCK");
        tx.setAmount(order.getAmount());
        tx.setStatus("SUCCESS");
        tx.setPaidAt(now);
        try {
            transactions.insert(tx);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT);
        }
        notifier.paymentSuccess(order.getUserId(), order.getBizType(), order.getId(), order.getPayOrderNo());
        return view(orders.selectById(order.getId()));
    }

    private CloseVO doClose(String payOrderNo, String bizType, String bizOrderNo, String reasonCode) {
        var order = orderByNo(payOrderNo);
        if (bizType == null || !bizType.equals(order.getBizType())
                || bizOrderNo == null || !bizOrderNo.equals(order.getBizOrderNo()))
            throw new BusinessException(ErrorCode.INVALID);
        if (CLOSED.equals(order.getStatus())) return closeVO(order);
        if (!PENDING.equals(order.getStatus())) throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT);

        Instant now = now();
        int updated = orders.update(null, Wrappers.<PaymentOrder>lambdaUpdate()
                .eq(PaymentOrder::getId, order.getId())
                .eq(PaymentOrder::getStatus, PENDING)
                .set(PaymentOrder::getStatus, CLOSED)
                .set(PaymentOrder::getClosedAt, now)
                .set(PaymentOrder::getVersion, order.getVersion() + 1));
        var fresh = orders.selectById(order.getId());
        if (updated == 1) return closeVO(fresh);
        if (fresh != null && CLOSED.equals(fresh.getStatus())) return closeVO(fresh);
        throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT);
    }

    private RefundCreateVO doRefund(String payOrderNo, String bizType, String bizOrderNo, String reasonCode,
                                    String reason, Long actorUserId) {
        var order = orderByNo(payOrderNo);
        if (bizType == null || !bizType.equals(order.getBizType())
                || bizOrderNo == null || !bizOrderNo.equals(order.getBizOrderNo()))
            throw new BusinessException(ErrorCode.INVALID);
        if (reasonCode == null || !refundReasons(order.getBizType()).contains(reasonCode))
            throw new BusinessException(ErrorCode.INVALID);
        String desc = reason == null ? null : reason.strip();
        if (desc != null && desc.isEmpty()) desc = null;
        if (desc != null && desc.length() > 255) throw new BusinessException(ErrorCode.INVALID);

        if (REFUNDED.equals(order.getStatus())) {
            var existing = refundByOrder(order.getId());
            if (existing == null) throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT);
            return refundVO(existing, order);
        }
        if (!PAID.equals(order.getStatus())) throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT);
        var tx = transactionByOrder(order.getId());
        if (tx == null || !"SUCCESS".equals(tx.getStatus()))
            throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT);

        Instant now = now();
        int updated = orders.update(null, Wrappers.<PaymentOrder>lambdaUpdate()
                .eq(PaymentOrder::getId, order.getId())
                .eq(PaymentOrder::getStatus, PAID)
                .set(PaymentOrder::getStatus, REFUNDED)
                .set(PaymentOrder::getRefundedAmount, order.getPaidAmount())
                .set(PaymentOrder::getVersion, order.getVersion() + 1));
        if (updated != 1) {
            var fresh = orders.selectById(order.getId());
            if (fresh != null && REFUNDED.equals(fresh.getStatus())) {
                var existing = refundByOrder(order.getId());
                if (existing != null) return refundVO(existing, fresh);
            }
            throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT);
        }
        transactions.update(null, Wrappers.<PaymentTransaction>lambdaUpdate()
                .eq(PaymentTransaction::getId, tx.getId())
                .eq(PaymentTransaction::getStatus, "SUCCESS")
                .set(PaymentTransaction::getStatus, "REFUNDED"));
        var refund = new RefundRecord();
        refund.setRefundNo("REF" + IdWorker.getIdStr());
        refund.setOrderId(order.getId());
        refund.setTransactionId(tx.getId());
        refund.setRefundAmount(order.getPaidAmount());
        refund.setReasonCode(reasonCode);
        refund.setReasonDesc(desc);
        refund.setStatus("SUCCESS");
        refund.setAppliedBy(actorUserId == null ? 0L : actorUserId);
        refund.setRefundedAt(now);
        try {
            refunds.insert(refund);
        } catch (DuplicateKeyException e) {
            var existing = refundByOrder(order.getId());
            if (existing != null) return refundVO(existing, order);
            throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT);
        }
        notifier.refundSuccess(order.getUserId(), order.getBizType(), order.getId(), order.getPayOrderNo(),
                refund.getRefundNo());
        return refundVO(refund, order);
    }

    private PaymentView findPayment(String payOrderNo, String bizType, String bizOrderNo, Long actorUserId,
                                    boolean serviceCaller) {
        PaymentOrder order;
        if (payOrderNo != null && !payOrderNo.isBlank()) {
            order = orderByNo(payOrderNo);
        } else {
            validateBizType(bizType);
            if (bizOrderNo == null || bizOrderNo.isBlank()) throw new BusinessException(ErrorCode.INVALID);
            order = orders.selectOne(Wrappers.<PaymentOrder>lambdaQuery()
                    .eq(PaymentOrder::getBizType, bizType).eq(PaymentOrder::getBizOrderNo, bizOrderNo.strip()));
            if (order == null) throw new BusinessException(ErrorCode.PAY_NOT_FOUND);
        }
        if (!serviceCaller && (actorUserId == null || !order.getUserId().equals(actorUserId)))
            throw new BusinessException(ErrorCode.FORBIDDEN);
        return view(order);
    }

    // ---------------------------------------------------------- 校验

    private ValidCreate validateCreate(PaymentCreate create, boolean serviceCaller) {
        if (create == null) throw new BusinessException(ErrorCode.INVALID);
        String bizType = create.bizType();
        validateBizType(bizType);
        if (serviceCaller && REGISTRATION.equals(bizType)) throw new BusinessException(ErrorCode.INVALID);
        String bizOrderNo = create.bizOrderNo() == null ? "" : create.bizOrderNo().strip();
        if (bizOrderNo.isEmpty() || bizOrderNo.length() > 64) throw new BusinessException(ErrorCode.INVALID);
        if (create.userId() == null || create.patientId() == null) throw new BusinessException(ErrorCode.INVALID);
        String title = create.title() == null ? "" : create.title().strip();
        if (title.isEmpty() || title.length() > 255) throw new BusinessException(ErrorCode.INVALID);
        if (create.items() == null || create.items().isEmpty())
            throw new BusinessException(ErrorCode.INVALID);

        Set<Long> sourceIds = new HashSet<>();
        Set<String> allowedTypes = allowedItemTypes(bizType);
        List<ValidItem> validItems = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (PaymentItemCreate item : create.items()) {
            if (item == null || item.sourceId() == null || !sourceIds.add(item.sourceId()))
                throw new BusinessException(ErrorCode.INVALID);
            if (item.itemType() == null || !allowedTypes.contains(item.itemType()))
                throw new BusinessException(ErrorCode.INVALID);
            String itemName = item.itemName() == null ? "" : item.itemName().strip();
            if (itemName.isEmpty() || itemName.length() > 128) throw new BusinessException(ErrorCode.INVALID);
            if (item.unitPrice() == null || item.unitPrice().signum() < 0
                    || item.unitPrice().stripTrailingZeros().scale() > 2
                    || item.unitPrice().compareTo(MAX_AMOUNT) > 0)
                throw new BusinessException(ErrorCode.INVALID);
            if (item.quantity() == null || item.quantity().signum() <= 0
                    || item.quantity().stripTrailingZeros().scale() > 3
                    || item.quantity().compareTo(MAX_QUANTITY) > 0)
                throw new BusinessException(ErrorCode.INVALID);
            if (item.amount() == null) throw new BusinessException(ErrorCode.INVALID);
            BigDecimal line = item.unitPrice().multiply(item.quantity()).setScale(2, RoundingMode.HALF_UP);
            if (line.compareTo(MAX_AMOUNT) > 0) throw new BusinessException(ErrorCode.PAY_AMOUNT_MISMATCH);
            if (item.amount().compareTo(line) != 0) throw new BusinessException(ErrorCode.PAY_AMOUNT_MISMATCH);
            total = total.add(line);
            validItems.add(new ValidItem(item.sourceId(), item.itemType(), itemName, item.unitPrice(),
                    item.quantity(), line));
        }
        if (create.amount() == null || create.amount().signum() <= 0
                || create.amount().stripTrailingZeros().scale() > 2
                || create.amount().compareTo(MAX_AMOUNT) > 0)
            throw new BusinessException(ErrorCode.PAY_AMOUNT_MISMATCH);
        if (create.amount().compareTo(total) != 0)
            throw new BusinessException(ErrorCode.PAY_AMOUNT_MISMATCH);
        if (REGISTRATION.equals(bizType)) {
            var only = validItems.get(0);
            if (validItems.size() != 1 || !"REGISTRATION_FEE".equals(only.itemType())
                    || only.quantity().compareTo(BigDecimal.ONE) != 0)
                throw new BusinessException(ErrorCode.INVALID);
        }
        BigDecimal amount = create.amount().setScale(2, RoundingMode.UNNECESSARY);
        return new ValidCreate(bizType, bizOrderNo, create.userId(), create.patientId(), title, amount,
                List.copyOf(validItems),
                signature(create.amount(), create.patientId(), create.userId(), validItems));
    }

    private static void validateBizType(String bizType) {
        if (bizType == null || !BIZ_TYPES.contains(bizType))
            throw new BusinessException(ErrorCode.INVALID);
    }

    private static Set<String> allowedItemTypes(String bizType) {
        return switch (bizType) {
            case REGISTRATION -> Set.of("REGISTRATION_FEE");
            case INPATIENT -> INPATIENT_ITEMS;
            case EXAM -> EXAM_ITEMS;
            case PRESCRIPTION -> PRESCRIPTION_ITEMS;
            default -> Set.of();
        };
    }

    private static Set<String> refundReasons(String bizType) {
        return switch (bizType) {
            case REGISTRATION -> REGISTRATION_REFUND_REASONS;
            case INPATIENT -> Set.of("INPATIENT_CANCEL");
            case EXAM -> Set.of("EXAM_CANCEL");
            case PRESCRIPTION -> Set.of("PRESCRIPTION_CANCEL", "OUT_OF_STOCK");
            default -> Set.of();
        };
    }

    private static Set<String> closeReasons(String bizType) {
        return switch (bizType) {
            case REGISTRATION -> Set.of("REG_CANCEL", "RESCHEDULE", "SUSPENSION");
            case INPATIENT -> Set.of("INPATIENT_CANCEL");
            case EXAM -> Set.of("EXAM_CANCEL");
            case PRESCRIPTION -> Set.of("PRESCRIPTION_CANCEL", "OUT_OF_STOCK");
            default -> Set.of();
        };
    }

    private static String signature(BigDecimal amount, Long patientId, Long userId, List<ValidItem> lines) {
        String lineText = lines.stream()
                .sorted(Comparator.comparing(ValidItem::sourceId))
                .map(v -> String.join(",", String.valueOf(v.sourceId()), v.itemType(), v.itemName(),
                        plain(v.unitPrice()), plain(v.quantity()), plain(v.amount())))
                .collect(Collectors.joining(";"));
        return String.join("|", plain(amount), String.valueOf(patientId), String.valueOf(userId), lineText);
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    /** 数据库列为 DATETIME(3)，接口时间统一截断到毫秒。 */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    // ---------------------------------------------------------- 查询辅助

    private PaymentOrder orderByNo(String payOrderNo) {
        if (payOrderNo == null || payOrderNo.isBlank()) throw new BusinessException(ErrorCode.PAY_NOT_FOUND);
        var order = orders.selectOne(Wrappers.<PaymentOrder>lambdaQuery()
                .eq(PaymentOrder::getPayOrderNo, payOrderNo));
        if (order == null) throw new BusinessException(ErrorCode.PAY_NOT_FOUND);
        return order;
    }

    private PaymentTransaction transactionByOrder(long orderId) {
        return transactions.selectOne(Wrappers.<PaymentTransaction>lambdaQuery()
                .eq(PaymentTransaction::getOrderId, orderId));
    }

    private RefundRecord refundByOrder(long orderId) {
        return refunds.selectOne(Wrappers.<RefundRecord>lambdaQuery().eq(RefundRecord::getOrderId, orderId));
    }

    private PaymentView view(PaymentOrder order) {
        var rows = items.selectList(Wrappers.<PaymentOrderItem>lambdaQuery()
                .eq(PaymentOrderItem::getOrderId, order.getId())
                .orderByAsc(PaymentOrderItem::getId));
        var tx = transactionByOrder(order.getId());
        var refund = refundByOrder(order.getId());
        return new PaymentView(order.getPayOrderNo(), order.getBizType(), order.getBizOrderNo(), order.getTitle(),
                order.getAmount(), order.getPaidAmount(), order.getRefundedAmount(), order.getStatus(),
                order.getPaidAt(), order.getClosedAt(),
                rows.stream().map(i -> new PaymentItemView(i.getSourceId(), i.getItemType(), i.getItemName(),
                        i.getUnitPrice(), i.getQuantity(), i.getAmount())).toList(),
                tx == null ? null : new PaymentTransactionBrief(tx.getTransactionNo(), tx.getChannel(),
                        tx.getStatus(), tx.getPaidAt()),
                refund == null ? null : new RefundBrief(refund.getRefundNo(), refund.getRefundAmount(),
                        refund.getRefundedAt()),
                EXAM.equals(order.getBizType()) || PRESCRIPTION.equals(order.getBizType())
                        ? patientAccess.isSelf(order.getUserId(), order.getPatientId()) : null, checkIns.enabled());
    }

    private PaymentOrderInternalVO internalView(PaymentOrder order) {
        var tx = transactionByOrder(order.getId());
        var refund = refundByOrder(order.getId());
        return new PaymentOrderInternalVO(order.getPayOrderNo(), order.getBizType(), order.getBizOrderNo(),
                order.getPatientId(), order.getAmount(), order.getPaidAmount(), order.getRefundedAmount(),
                order.getStatus(), order.getPaidAt(), tx == null ? null : tx.getTransactionNo(),
                refund == null ? null : refund.getRefundNo());
    }

    private static CloseVO closeVO(PaymentOrder order) {
        return new CloseVO(order.getPayOrderNo(), order.getStatus(), order.getClosedAt());
    }

    private static RefundCreateVO refundVO(RefundRecord refund, PaymentOrder order) {
        return new RefundCreateVO(refund.getRefundNo(), order.getPayOrderNo(), refund.getRefundAmount(),
                refund.getRefundedAt(), refund.getStatus());
    }
}
