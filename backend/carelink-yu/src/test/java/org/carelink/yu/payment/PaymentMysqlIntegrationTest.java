package org.carelink.yu.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.auth.ServiceIdentity;
import org.carelink.yu.payment.PaymentService.PaymentCreate;
import org.carelink.yu.payment.PaymentService.PaymentItemCreate;
import org.carelink.yu.schedule.support.AbstractDbIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 缴费模块在真实 MySQL 个人库（127.0.0.1:13307，dev.py --demo）上的集成测试。
 * 幂等键重放（Redis）与跨组 HTTP 控制器在 H2 测试 PaymentApiTest 覆盖，这里验证 MySQL 下的
 * DECIMAL / JSON / 唯一键 / 条件更新 / 事务与表映射；测试事务结束回滚，不污染演示数据。
 */
@TestPropertySource(properties = "carelink.payment.mock-enabled=true")
class PaymentMysqlIntegrationTest extends AbstractDbIntegrationTest {
    @Autowired PaymentService payments;
    @Autowired JdbcTemplate db;

    /** 登记一笔未来时段的待支付挂号单，供真实 RegistrationPaymentAdapter（REG-05 与时段校验）使用。 */
    private void insertRegistrationOrder(String orderNo, String payOrderNo, String fee, long scheduleId, int queueNo) {
        LocalDateTime start = LocalDateTime.now(ZoneOffset.UTC).plusHours(2).withSecond(0).withNano(0);
        db.update("""
                INSERT INTO registration_order (id, order_no, idempotency_key, user_id, patient_id, patient_name,
                    doctor_id, doctor_name, department_id, department_name, schedule_id, slot_id, room_id, room_name,
                    shift_period_id, registration_level_id, registration_level_name, registration_fee, visit_date,
                    start_time, end_time, queue_no, pay_order_no, pay_status, status, source_type, version)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)
                """, 990000L + queueNo, orderNo, "idem-" + orderNo, 1002L, 2001L, "演示患者甲",
                3001L, "演示内科医生", 201L, "普通内科", scheduleId, 990000L + queueNo, 401L, "内科诊室",
                501L, 301L, "普通号", new BigDecimal(fee), LocalDate.now(ZoneOffset.UTC).plusDays(1),
                start, start.plusMinutes(30), queueNo, payOrderNo, "UNPAID", "PENDING_PAYMENT", "ONLINE");
    }

    private static RequestPostProcessor patient() { return asRole(1002, "PATIENT"); }

    /** 直接调用跨组 service 方法时，模拟认证后的服务身份（principal = ServiceIdentity）。 */
    private static void asService(ServiceIdentity identity) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(identity, null, List.of()));
    }

    @AfterEach
    void clearServiceIdentity() {
        SecurityContextHolder.clearContext();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private static PaymentItemCreate item(long sourceId, String type, String name, String unitPrice, String qty,
                                          String amount) {
        return new PaymentItemCreate(sourceId, type, name, new BigDecimal(unitPrice), new BigDecimal(qty),
                new BigDecimal(amount));
    }

    private static void assertCode(ErrorCode expected, org.junit.jupiter.api.function.Executable call) {
        BusinessException e = assertThrows(BusinessException.class, call);
        assertEquals(expected, e.code());
    }

    @Test
    void registrationPayCloseRefundOnMysql() throws Exception {
        String bizNo = "REG-MYSQL-" + suffix();
        var created = payments.createOrder(new PaymentCreate("REGISTRATION", bizNo, 1002L, 2001L, "挂号费",
                new BigDecimal("10.00"),
                List.of(item(101L, "REGISTRATION_FEE", "普通号", "10.00", "1", "10.00"))), 1002L);
        String no = created.payOrderNo();
        assertEquals("PENDING_PAYMENT", created.status());
        insertRegistrationOrder(bizNo, no, "10.00", 990001L, 1);

        mockMvc.perform(get("/api/v1/pay/orders/" + no).with(patient()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.payOrderNo").value(no))
                .andExpect(jsonPath("$.data.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.data.amount").isNumber())
                .andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.transaction").doesNotExist())
                .andExpect(jsonPath("$.data.refund").doesNotExist());
        mockMvc.perform(get("/api/v1/pay/orders/" + no).with(asRole(1004, "DOCTOR")))
                .andExpect(status().isForbidden());

        var paid = mockMvc.perform(post("/api/v1/pay/orders/" + no + "/pay").with(patient()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAID"))
                .andExpect(jsonPath("$.data.transaction.transactionNo").value(containsString("TXN")))
                .andExpect(jsonPath("$.data.transaction.channel").value("MOCK"))
                .andExpect(jsonPath("$.data.paidAt").exists())
                .andReturn();
        String txnNo = com.jayway.jsonpath.JsonPath.read(
                paid.getResponse().getContentAsString(), "$.data.transaction.transactionNo");
        // 真实 RegistrationPaymentAdapter 已在同一事务内调用 REG-05：挂号单转 RESERVED / PAID
        var regRow = db.queryForMap("SELECT status, pay_status, pay_order_no FROM registration_order WHERE order_no = ?", bizNo);
        assertEquals("RESERVED", regRow.get("status"));
        assertEquals("PAID", regRow.get("pay_status"));
        assertEquals(no, regRow.get("pay_order_no"));
        mockMvc.perform(post("/api/v1/pay/orders/" + no + "/pay").with(patient()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.transaction.transactionNo").value(txnNo));
        mockMvc.perform(get("/api/v1/pay/orders/by-biz").param("bizType", "REGISTRATION").param("bizOrderNo", bizNo)
                        .with(patient()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.payOrderNo").value(no))
                .andExpect(jsonPath("$.data.status").value("PAID"));

        // 已支付不能关闭
        assertCode(ErrorCode.PAY_STATE_CONFLICT, () -> payments.closeUnpaid(no, "REGISTRATION", bizNo, 1002L));
        // 全额退款与幂等
        var refund = payments.refundFull(no, "REGISTRATION", bizNo, "REG_CANCEL", "患者退号", 1002L);
        assertEquals("SUCCESS", refund.status());
        assertTrue(refund.refundNo().startsWith("REF"));
        assertEquals(0, new BigDecimal("10.00").compareTo(refund.refundAmount()));
        assertNotNull(refund.refundedAt());
        assertEquals(0, refund.refundedAt().getNano() % 1_000_000, "时间应截断到毫秒");
        assertEquals(refund.refundNo(), payments.refundFull(no, "REGISTRATION", bizNo, "REG_CANCEL", null, 1002L).refundNo());
        Instant refundedAt = refund.refundedAt();
        mockMvc.perform(get("/api/v1/pay/orders/" + no).with(patient()))
                .andExpect(jsonPath("$.data.status").value("REFUNDED"))
                .andExpect(jsonPath("$.data.refundedAmount").isNumber())
                .andExpect(jsonPath("$.data.transaction.status").value("REFUNDED"))
                .andExpect(jsonPath("$.data.refund.refundNo").value(refund.refundNo()));
        assertEquals(refundedAt, payments.findOwnByPayOrderNo(no, new org.carelink.yu.auth.LoginUser(
                1002L, "demo_patient", List.of("PATIENT"), "s")).refund().refundedAt());
        mockMvc.perform(post("/api/v1/pay/orders/" + no + "/pay").with(patient()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(43005));

        // 挂号缴费单不可通过跨组内部方法查询、退款、关闭
        asService(ServiceIdentity.SHEN);
        assertCode(ErrorCode.FORBIDDEN, () -> payments.findInternal(no));
        assertCode(ErrorCode.FORBIDDEN, () -> payments.refundFullInternal(no, "REGISTRATION", bizNo, "REG_CANCEL", null));
        assertCode(ErrorCode.FORBIDDEN, () -> payments.closeUnpaidInternal(no, "REGISTRATION", bizNo, "REG_CANCEL"));
        assertCode(ErrorCode.FORBIDDEN, () -> payments.createOrderInternal(new PaymentCreate("REGISTRATION",
                "REG-CROSS-" + suffix(), 1002L, 2001L, "挂号费", new BigDecimal("10.00"),
                List.of(item(101L, "REGISTRATION_FEE", "普通号", "10.00", "1", "10.00")))));
        SecurityContextHolder.clearContext();

        // 未支付关闭与重复关闭
        String closeBizNo = "REG-MYSQL-" + suffix();
        var toClose = payments.createOrder(new PaymentCreate("REGISTRATION", closeBizNo, 1002L, 2001L, "挂号费",
                new BigDecimal("10.00"),
                List.of(item(101L, "REGISTRATION_FEE", "普通号", "10.00", "1", "10.00"))), 1002L);
        var closed = payments.closeUnpaid(toClose.payOrderNo(), "REGISTRATION", closeBizNo, 1002L);
        assertEquals("CLOSED", closed.status());
        assertNotNull(closed.closedAt());
        assertEquals(closed.closedAt(), payments.closeUnpaid(toClose.payOrderNo(), "REGISTRATION", closeBizNo, 1002L).closedAt());
        mockMvc.perform(post("/api/v1/pay/orders/" + toClose.payOrderNo() + "/pay").with(patient()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(43005));
    }

    @Test
    void crossGroupInpatientExamPrescriptionOnMysql() throws Exception {
        asService(ServiceIdentity.SHEN);
        String jsNo = "JS-MYSQL-" + suffix();
        PaymentCreate inpatient = new PaymentCreate("INPATIENT_SETTLEMENT", jsNo, 1002L, 2001L, "住院结算费用",
                new BigDecimal("350.00"), List.of(
                item(81001L, "BED_FEE", "床位费", "100.00", "2", "200.00"),
                item(81002L, "CARE_FEE", "护理费", "75.00", "2", "150.00")));
        var created = payments.createOrderInternal(inpatient);
        String no = created.payOrderNo();
        assertEquals("PENDING_PAYMENT", created.status());
        assertEquals(no, payments.createOrderInternal(inpatient).payOrderNo());
        PaymentCreate changed = new PaymentCreate("INPATIENT_SETTLEMENT", jsNo, 1002L, 2001L, "住院结算费用",
                new BigDecimal("200.00"), List.of(item(81001L, "BED_FEE", "床位费", "100.00", "2", "200.00")));
        assertCode(ErrorCode.PAY_IDEMPOTENCY_CONFLICT, () -> payments.createOrderInternal(changed));
        assertEquals("PENDING_PAYMENT", payments.findInternal(no).status());

        // 无权付款：未授权患者、医务人员账号
        assertCode(ErrorCode.FORBIDDEN, () -> payments.createOrderInternal(new PaymentCreate("EXAM_ORDER",
                "EX-NOAUTH-" + suffix(), 1002L, 2002L, "检查费", new BigDecimal("20.00"),
                List.of(item(9001L, "EXAM_FEE", "血常规", "20.00", "1", "20.00")))));
        assertCode(ErrorCode.FORBIDDEN, () -> payments.createOrderInternal(new PaymentCreate("EXAM_ORDER",
                "EX-STAFF-" + suffix(), 1003L, 2001L, "检查费", new BigDecimal("20.00"),
                List.of(item(9001L, "EXAM_FEE", "血常规", "20.00", "1", "20.00")))));

        // 金额不符
        assertCode(ErrorCode.PAY_AMOUNT_MISMATCH, () -> payments.createOrderInternal(new PaymentCreate(
                "INPATIENT_SETTLEMENT", "JS-BAD-" + suffix(), 1002L, 2001L, "住院结算费用",
                new BigDecimal("300.00"), List.of(item(81001L, "BED_FEE", "床位费", "100.00", "2", "200.00")))));

        // 患者 Web 支付住院单（不触发挂号流程）
        mockMvc.perform(post("/api/v1/pay/orders/" + no + "/pay").with(patient()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAID"));
        asService(ServiceIdentity.SHEN);
        var paidInternal = payments.findInternal(no);
        assertEquals("PAID", paidInternal.status());
        assertNotNull(paidInternal.transactionNo());
        assertNotNull(paidInternal.paidAt());
        assertEquals(0, new BigDecimal("350.00").compareTo(paidInternal.paidAmount()));
        assertTrue(paidInternal.refundNo() == null);

        // 跨组退款与幂等
        var refund = payments.refundFullInternal(no, "INPATIENT_SETTLEMENT", jsNo, "INPATIENT_CANCEL", "撤销结算");
        assertEquals("SUCCESS", refund.status());
        assertEquals(refund.refundNo(), payments.refundFullInternal(no, "INPATIENT_SETTLEMENT", jsNo,
                "INPATIENT_CANCEL", null).refundNo());
        var refundedInternal = payments.findInternal(no);
        assertEquals("REFUNDED", refundedInternal.status());
        assertEquals(refund.refundNo(), refundedInternal.refundNo());
        assertEquals(0, new BigDecimal("350.00").compareTo(refundedInternal.refundedAmount()));
        assertCode(ErrorCode.PAY_STATE_CONFLICT,
                () -> payments.closeUnpaidInternal(no, "INPATIENT_SETTLEMENT", jsNo, "INPATIENT_CANCEL"));

        // 检查单：建单 → 关闭（未支付）
        String exNo = "EX-MYSQL-" + suffix();
        var exam = payments.createOrderInternal(new PaymentCreate("EXAM_ORDER", exNo, 1002L, 2001L, "检查费",
                new BigDecimal("33.50"), List.of(item(9001L, "EXAM_FEE", "血常规", "33.33", "1.005", "33.50"))));
        assertCode(ErrorCode.INVALID, () -> payments.refundFullInternal(exam.payOrderNo(), "EXAM_ORDER", exNo,
                "INPATIENT_CANCEL", null));
        assertCode(ErrorCode.PAY_STATE_CONFLICT, () -> payments.refundFullInternal(exam.payOrderNo(), "EXAM_ORDER",
                exNo, "EXAM_CANCEL", null));
        var closed = payments.closeUnpaidInternal(exam.payOrderNo(), "EXAM_ORDER", exNo, "EXAM_CANCEL");
        assertEquals("CLOSED", closed.status());
        assertNotNull(closed.closedAt());
        assertEquals(closed.closedAt(),
                payments.closeUnpaidInternal(exam.payOrderNo(), "EXAM_ORDER", exNo, "EXAM_CANCEL").closedAt());

        // 业务范围：沈组不能操作药费；李组不能操作住院/检查
        String rxNo = "RX-MYSQL-" + suffix();
        PaymentCreate rxCreate = new PaymentCreate("PRESCRIPTION", rxNo, 1002L, 2001L, "药费",
                new BigDecimal("45.50"), List.of(item(7001L, "DRUG_FEE", "阿莫西林", "45.50", "1", "45.50")));
        assertCode(ErrorCode.FORBIDDEN, () -> payments.createOrderInternal(rxCreate));
        asService(ServiceIdentity.LI);
        assertCode(ErrorCode.FORBIDDEN, () -> payments.findInternal(no));
        assertCode(ErrorCode.FORBIDDEN, () -> payments.refundFullInternal(no, "INPATIENT_SETTLEMENT", jsNo,
                "INPATIENT_CANCEL", null));
        assertCode(ErrorCode.FORBIDDEN, () -> payments.closeUnpaidInternal(exam.payOrderNo(), "EXAM_ORDER", exNo,
                "EXAM_CANCEL"));
        assertCode(ErrorCode.FORBIDDEN, () -> payments.createOrderInternal(new PaymentCreate("EXAM_ORDER",
                "EX-LI-" + suffix(), 1002L, 2001L, "检查费", new BigDecimal("20.00"),
                List.of(item(9001L, "EXAM_FEE", "血常规", "20.00", "1", "20.00")))));

        // 药费：授权代办付款后缺药全退（李组）
        var rx = payments.createOrderInternal(rxCreate);
        mockMvc.perform(post("/api/v1/pay/orders/" + rx.payOrderNo() + "/pay").with(patient()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAID"));
        asService(ServiceIdentity.LI);
        var rxRefund = payments.refundFullInternal(rx.payOrderNo(), "PRESCRIPTION", rxNo, "OUT_OF_STOCK", "缺药");
        assertEquals("SUCCESS", rxRefund.status());
        assertEquals("REFUNDED", payments.findInternal(rx.payOrderNo()).status());
    }
}
