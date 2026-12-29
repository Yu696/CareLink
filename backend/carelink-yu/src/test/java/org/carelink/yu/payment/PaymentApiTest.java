package org.carelink.yu.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.payment.PaymentService.PaymentCreate;
import org.carelink.yu.payment.PaymentService.PaymentItemCreate;
import org.carelink.yu.payment.PaymentService.PaymentOrderCreateVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
@Import(PaymentApiTest.TestConfig.class)
class PaymentApiTest {
    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired PaymentService payments;

    static final String secret = UUID.randomUUID().toString();
    static final String password = UUID.randomUUID().toString();
    static final List<String> payableChecks = Collections.synchronizedList(new ArrayList<>());
    static final List<String> confirmations = Collections.synchronizedList(new ArrayList<>());
    static volatile boolean blockPay = false;

    @TestConfiguration
    static class TestConfig {
        @Bean
        @Primary
        RegistrationPaymentPort registrationPaymentPort() {
            return new RegistrationPaymentPort() {
                @Override
                public void assertRegistrationPayable(String orderNo) {
                    payableChecks.add(orderNo);
                    if (blockPay) throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT);
                }

                @Override
                public void confirmPayment(String orderNo, String payOrderNo, BigDecimal paidAmount, Instant paidAt) {
                    confirmations.add(orderNo + "|" + payOrderNo + "|" + paidAmount.toPlainString());
                }
            };
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) {
        props.add("spring.datasource.url",
                () -> "jdbc:h2:mem:carelink_payment;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        props.add("spring.sql.init.schema-locations",
                () -> "classpath:demo-schema.sql,classpath:payment-test-schema.sql");
        props.add("carelink.services.shen", () -> secret);
        props.add("carelink.services.li", () -> secret + "-li");
        props.add("carelink.demo-password", () -> password);
        props.add("carelink.payment.mock-enabled", () -> "true");
    }

    @BeforeEach
    void seed() {
        db.update("DELETE FROM refund_record");
        db.update("DELETE FROM payment_transaction");
        db.update("DELETE FROM payment_order_item");
        db.update("DELETE FROM payment_order");
        db.update("DELETE FROM user_patient_relation");
        db.update("DELETE FROM patient");
        db.update("INSERT INTO patient (id, patient_no, patient_name, status, deleted) VALUES (2001,'P2001','患者甲','ENABLED',0)");
        db.update("INSERT INTO patient (id, patient_no, patient_name, status, deleted) VALUES (2002,'P2002','患者乙','ENABLED',0)");
        db.update("INSERT INTO patient (id, patient_no, patient_name, status, deleted) VALUES (2003,'P2003','停用患者','DISABLED',0)");
        db.update("INSERT INTO user_patient_relation (id, user_id, patient_id, relation_type, status) VALUES (1,1002,2001,'SELF','ACTIVE')");
        db.update("INSERT INTO user_patient_relation (id, user_id, patient_id, relation_type, status) VALUES (2,1002,2002,'PARENT','ACTIVE')");
        db.update("INSERT INTO user_patient_relation (id, user_id, patient_id, relation_type, status) VALUES (3,1003,2001,'SELF','ACTIVE')");
        payableChecks.clear();
        confirmations.clear();
        blockPay = false;
        ReflectionTestUtils.setField(payments, "mockEnabled", true);
    }

    String login(String name) throws Exception {
        var result = web.perform(post("/api/v1/auth/login").contentType("application/json")
                        .content(json.writeValueAsString(java.util.Map.of("username", name, "password", password))))
                .andExpect(status().isOk()).andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsString()).at("/data/token").asText();
    }

    static PaymentItemCreate item(long sourceId, String type, String name, String unitPrice, String qty, String amount) {
        return new PaymentItemCreate(sourceId, type, name, new BigDecimal(unitPrice), new BigDecimal(qty),
                new BigDecimal(amount));
    }

    @Test
    void patientListAndCheckInGuards() throws Exception {
        String auth = login("demo_patient");
        String base = "/api/v1/pay/orders";
        var other = createReg("REG-OTHER", "10.00");
        db.update("UPDATE payment_order SET user_id=1003 WHERE pay_order_no=?", other.payOrderNo());
        var exam = payments.createOrder(new PaymentCreate("EXAM_ORDER", "EX-01", 1002L, 2001L, "检查费",
                new BigDecimal("10.00"), List.of(item(501L, "EXAM_FEE", "检查", "10.00", "1", "10.00"))), 1002L);
        var rx = payments.createOrder(new PaymentCreate("PRESCRIPTION", "RX-01", 1002L, 2001L, "药费",
                new BigDecimal("10.00"), List.of(item(502L, "DRUG_FEE", "药品", "10.00", "1", "10.00"))), 1002L);
        web.perform(get(base + "?size=1").header("Authorization", auth))
                .andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.items", hasSize(1)));
        web.perform(get(base + "?bizType=EXAM_ORDER&status=PENDING_PAYMENT").header("Authorization", auth))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].payOrderNo").value(exam.payOrderNo()));
        web.perform(get(base + "?size=0").header("Authorization", auth)).andExpect(status().isBadRequest());
        String examUrl = base + "/" + exam.payOrderNo() + "/check-in";
        String rxUrl = base + "/" + rx.payOrderNo() + "/check-in";
        web.perform(post(examUrl + "?sourceId=501").header("Authorization", auth)).andExpect(status().isForbidden());
        db.update("UPDATE user_patient_relation SET verified_at=CURRENT_TIMESTAMP WHERE id=1");
        web.perform(post(examUrl + "?sourceId=501").header("Authorization", auth)).andExpect(status().isConflict());
        for (String no : List.of(exam.payOrderNo(), rx.payOrderNo())) {
            web.perform(post(base + "/" + no + "/pay").header("Authorization", auth))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.selfPatient").value(true));
        }
        web.perform(post(examUrl + "?sourceId=502").header("Authorization", auth)).andExpect(status().isBadRequest());
        web.perform(post(rxUrl + "?sourceId=502").header("Authorization", auth)).andExpect(status().isBadRequest());
        web.perform(post(examUrl + "?sourceId=501").header("Authorization", auth)).andExpect(status().isServiceUnavailable());
        web.perform(post(rxUrl).header("Authorization", auth)).andExpect(status().isServiceUnavailable());
    }

    PaymentOrderCreateVO createReg(String orderNo, String amount) {
        return payments.createOrder(new PaymentCreate("REGISTRATION", orderNo, 1002L, 2001L, "挂号费",
                new BigDecimal(amount), List.of(item(101L, "REGISTRATION_FEE", "普通号", amount, "1", amount))), 1002L);
    }

    static void assertCode(ErrorCode expected, org.junit.jupiter.api.function.Executable call) {
        BusinessException e = assertThrows(BusinessException.class, call);
        assertEquals(expected, e.code());
    }

    @Test
    void groupCreateRulesAndValidation() {
        var created = createReg("REG-G-001", "10.00");
        assertEquals("PENDING_PAYMENT", created.status());
        assertEquals(0, new BigDecimal("10.00").compareTo(created.amount()));
        assertEquals(created.payOrderNo(), createReg("REG-G-001", "10.00").payOrderNo());
        assertCode(ErrorCode.PAY_IDEMPOTENCY_CONFLICT, () -> createReg("REG-G-001", "20.00"));

        // 付款权限：医务人员账号、停用患者、无效关系
        assertCode(ErrorCode.FORBIDDEN, () -> payments.createOrder(new PaymentCreate("REGISTRATION", "REG-G-002",
                1003L, 2001L, "挂号费", new BigDecimal("10.00"),
                List.of(item(101L, "REGISTRATION_FEE", "普通号", "10.00", "1", "10.00"))), 1003L));
        assertCode(ErrorCode.FORBIDDEN, () -> payments.createOrder(new PaymentCreate("REGISTRATION", "REG-G-003",
                1002L, 2003L, "挂号费", new BigDecimal("10.00"),
                List.of(item(101L, "REGISTRATION_FEE", "普通号", "10.00", "1", "10.00"))), 1002L));
        // 授权代办可以付款
        var proxy = payments.createOrder(new PaymentCreate("REGISTRATION", "REG-G-004", 1002L, 2002L, "挂号费",
                new BigDecimal("10.00"), List.of(item(101L, "REGISTRATION_FEE", "普通号", "10.00", "1", "10.00"))), 1002L);
        assertEquals("PENDING_PAYMENT", proxy.status());

        // 金额校验
        assertCode(ErrorCode.PAY_AMOUNT_MISMATCH, () -> payments.createOrder(new PaymentCreate("REGISTRATION",
                "REG-G-010", 1002L, 2001L, "挂号费", new BigDecimal("12.00"),
                List.of(item(101L, "REGISTRATION_FEE", "普通号", "10.00", "1", "10.00"))), 1002L));
        assertCode(ErrorCode.PAY_AMOUNT_MISMATCH, () -> payments.createOrder(new PaymentCreate("REGISTRATION",
                "REG-G-011", 1002L, 2001L, "挂号费", new BigDecimal("10.00"),
                List.of(item(101L, "REGISTRATION_FEE", "普通号", "10.00", "1", "9.00"))), 1002L));
        assertCode(ErrorCode.PAY_AMOUNT_MISMATCH, () -> payments.createOrder(new PaymentCreate("REGISTRATION",
                "REG-G-012", 1002L, 2001L, "挂号费", new BigDecimal("0.00"),
                List.of(item(101L, "REGISTRATION_FEE", "普通号", "0.00", "1", "0.00"))), 1002L));
        // 格式与业务规则
        assertCode(ErrorCode.INVALID, () -> payments.createOrder(new PaymentCreate("REGISTRATION", "REG-G-013",
                1002L, 2001L, "挂号费", new BigDecimal("10.00"),
                List.of(item(101L, "REGISTRATION_FEE", "普通号", "10.00", "-1", "10.00"))), 1002L));
        assertCode(ErrorCode.INVALID, () -> payments.createOrder(new PaymentCreate("REGISTRATION", "REG-G-014",
                1002L, 2001L, "挂号费", new BigDecimal("20.00"),
                List.of(item(101L, "REGISTRATION_FEE", "普通号", "10.00", "1", "10.00"),
                        item(101L, "REGISTRATION_FEE", "普通号", "10.00", "1", "10.00"))), 1002L));
        assertCode(ErrorCode.INVALID, () -> payments.createOrder(new PaymentCreate("REGISTRATION", "REG-G-015",
                1002L, 2001L, "挂号费", new BigDecimal("10.00"),
                List.of(item(101L, "EXAM_FEE", "普通号", "10.00", "1", "10.00"))), 1002L));
        assertCode(ErrorCode.INVALID, () -> payments.createOrder(new PaymentCreate("REGISTRATION", "REG-G-016",
                1002L, 2001L, "挂号费", new BigDecimal("20.00"),
                List.of(item(101L, "REGISTRATION_FEE", "普通号", "10.00", "1", "10.00"),
                        item(102L, "REGISTRATION_FEE", "普通号", "10.00", "1", "10.00"))), 1002L));
        // 逐行四舍五入到分：33.33 × 1.005 = 33.49665 → 33.50
        var rounded = payments.createOrder(new PaymentCreate("EXAM_ORDER", "EX-G-001", 1002L, 2001L, "检查费",
                new BigDecimal("33.50"), List.of(item(501L, "EXAM_FEE", "检查", "33.33", "1.005", "33.50"))), 1002L);
        assertEquals("PENDING_PAYMENT", rounded.status());
    }

    @Test
    void webPaymentFlowWithRefundAndClose() throws Exception {
        String patient = login("demo_patient");
        String doctor = login("demo_doctor");
        var created = createReg("REG-W-001", "10.00");
        String no = created.payOrderNo();

        web.perform(get("/api/v1/pay/orders/" + no)).andExpect(status().isUnauthorized());
        web.perform(get("/api/v1/pay/orders/" + no).header("Authorization", patient))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.payOrderNo").value(no))
                .andExpect(jsonPath("$.data.bizType").value("REGISTRATION"))
                .andExpect(jsonPath("$.data.title").value("挂号费"))
                .andExpect(jsonPath("$.data.amount").isNumber())
                .andExpect(jsonPath("$.data.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.items[0].sourceId").value("101"))
                .andExpect(jsonPath("$.data.items[0].itemType").value("REGISTRATION_FEE"))
                .andExpect(jsonPath("$.data.transaction").doesNotExist())
                .andExpect(jsonPath("$.data.refund").doesNotExist())
                .andExpect(jsonPath("$.data.paidAt").doesNotExist());
        web.perform(get("/api/v1/pay/orders/" + no).header("Authorization", doctor))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403));
        web.perform(get("/api/v1/pay/orders/PAY-UNKNOWN").header("Authorization", patient))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(43003));

        // 模拟支付
        var paid = web.perform(post("/api/v1/pay/orders/" + no + "/pay").header("Authorization", patient))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAID"))
                .andExpect(jsonPath("$.data.transaction.channel").value("MOCK"))
                .andExpect(jsonPath("$.data.transaction.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.transaction.transactionNo").value(containsString("TXN")))
                .andExpect(jsonPath("$.data.paidAt").exists())
                .andReturn();
        String txNo = json.readTree(paid.getResponse().getContentAsString())
                .at("/data/transaction/transactionNo").asText();
        assertEquals(List.of("REG-W-001"), payableChecks);
        assertEquals(1, confirmations.size());
        assertEquals(true, confirmations.get(0).startsWith("REG-W-001|" + no + "|10.00"));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM payment_transaction", Integer.class));

        // 重复点击返回原结果，不重复入账、不重复调用 REG-05
        web.perform(post("/api/v1/pay/orders/" + no + "/pay").header("Authorization", patient))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.transaction.transactionNo").value(txNo));
        assertEquals(1, confirmations.size());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM payment_transaction", Integer.class));

        // OP-10 按业务单找回
        web.perform(get("/api/v1/pay/orders/by-biz").param("bizType", "REGISTRATION").param("bizOrderNo", "REG-W-001")
                        .header("Authorization", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.payOrderNo").value(no));
        web.perform(get("/api/v1/pay/orders/by-biz").param("bizType", "REGISTRATION").param("bizOrderNo", "NONE")
                        .header("Authorization", patient))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(43003));
        web.perform(get("/api/v1/pay/orders/by-biz").param("bizType", "BAD").param("bizOrderNo", "REG-W-001")
                        .header("Authorization", patient))
                .andExpect(status().isBadRequest());

        // 他人不能支付本人订单
        var other = createReg("REG-W-002", "10.00");
        web.perform(post("/api/v1/pay/orders/" + other.payOrderNo() + "/pay").header("Authorization", doctor))
                .andExpect(status().isForbidden());
        assertEquals(1, confirmations.size());

        // 已支付不能关闭；全额退款
        assertCode(ErrorCode.PAY_STATE_CONFLICT, () -> payments.closeUnpaid(no, "REGISTRATION", "REG-W-001", 1002L));
        var refund = payments.refundFull(no, "REGISTRATION", "REG-W-001", "REG_CANCEL", "患者退号", 1002L);
        assertEquals("SUCCESS", refund.status());
        assertEquals(true, refund.refundNo().startsWith("REF"));
        assertCode(ErrorCode.INVALID, () -> payments.refundFull(no, "REGISTRATION", "REG-W-001", "INPATIENT_CANCEL", null, 1002L));
        var again = payments.refundFull(no, "REGISTRATION", "REG-W-001", "REG_CANCEL", null, 1002L);
        assertEquals(refund.refundNo(), again.refundNo());
        web.perform(get("/api/v1/pay/orders/" + no).header("Authorization", patient))
                .andExpect(jsonPath("$.data.status").value("REFUNDED"))
                .andExpect(jsonPath("$.data.refundedAmount").isNumber())
                .andExpect(jsonPath("$.data.transaction.status").value("REFUNDED"))
                .andExpect(jsonPath("$.data.refund.refundNo").value(refund.refundNo()));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM refund_record", Integer.class));
        web.perform(post("/api/v1/pay/orders/" + no + "/pay").header("Authorization", patient))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(43005));

        // 未支付关闭
        var toClose = createReg("REG-W-003", "10.00");
        var closed = payments.closeUnpaid(toClose.payOrderNo(), "REGISTRATION", "REG-W-003", 1002L);
        assertEquals("CLOSED", closed.status());
        assertEquals(closed.closedAt(), payments.closeUnpaid(toClose.payOrderNo(), "REGISTRATION", "REG-W-003", 1002L).closedAt());
        assertCode(ErrorCode.INVALID, () -> payments.closeUnpaid(toClose.payOrderNo(), "REGISTRATION", "OTHER", 1002L));
        web.perform(post("/api/v1/pay/orders/" + toClose.payOrderNo() + "/pay").header("Authorization", patient))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(43005));
        assertCode(ErrorCode.PAY_STATE_CONFLICT,
                () -> payments.refundFull(toClose.payOrderNo(), "REGISTRATION", "REG-W-003", "REG_CANCEL", null, 1002L));

        // 挂号流程层拒绝支付时不入账
        blockPay = true;
        var blocked = createReg("REG-W-004", "10.00");
        web.perform(post("/api/v1/pay/orders/" + blocked.payOrderNo() + "/pay").header("Authorization", patient))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(43005));
        web.perform(get("/api/v1/pay/orders/" + blocked.payOrderNo()).header("Authorization", patient))
                .andExpect(jsonPath("$.data.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.data.transaction").doesNotExist());
        blockPay = false;

        // 模拟支付关闭
        ReflectionTestUtils.setField(payments, "mockEnabled", false);
        web.perform(post("/api/v1/pay/orders/" + other.payOrderNo() + "/pay").header("Authorization", patient))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(43012));
        ReflectionTestUtils.setField(payments, "mockEnabled", true);
        web.perform(post("/api/v1/pay/orders/" + other.payOrderNo() + "/pay").header("Authorization", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAID"));
    }

    static final String INPATIENT_BODY = """
            {"bizType":"INPATIENT_SETTLEMENT","bizOrderNo":"JS-001","userId":"1002","patientId":"2001",
             "title":"住院结算费用","amount":350.00,
             "items":[
               {"sourceId":"81001","itemType":"BED_FEE","itemName":"床位费","unitPrice":100.00,"quantity":2,"amount":200.00},
               {"sourceId":"81002","itemType":"CARE_FEE","itemName":"护理费","unitPrice":75.00,"quantity":2,"amount":150.00}
             ]}
            """;

    @Test
    void internalCrossGroupPaymentEndpoints() throws Exception {
        String patient = login("demo_patient");
        web.perform(post("/internal/v1/pay/orders").contentType("application/json").content(INPATIENT_BODY))
                .andExpect(status().isForbidden());
        web.perform(post("/internal/v1/pay/orders").header("Authorization", patient)
                        .contentType("application/json").content(INPATIENT_BODY))
                .andExpect(status().isForbidden());

        // 缺少幂等键、挂号费不可走跨组
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .contentType("application/json").content(INPATIENT_BODY))
                .andExpect(status().isBadRequest());
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "reg-cross").contentType("application/json")
                        .content("""
                                {"bizType":"REGISTRATION","bizOrderNo":"REG-CROSS","userId":"1002","patientId":"2001","title":"挂号费","amount":10.00,
                                 "items":[{"sourceId":"101","itemType":"REGISTRATION_FEE","itemName":"普通号","unitPrice":10.00,"quantity":1,"amount":10.00}]}
                                """))
                .andExpect(status().isBadRequest());

        // PAY-C01 正常建单
        var created = web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c01-1").contentType("application/json").content(INPATIENT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.payOrderNo").value(containsString("PAY")))
                .andExpect(jsonPath("$.data.bizType").value("INPATIENT_SETTLEMENT"))
                .andExpect(jsonPath("$.data.bizOrderNo").value("JS-001"))
                .andExpect(jsonPath("$.data.amount").isNumber())
                .andExpect(jsonPath("$.data.status").value("PENDING_PAYMENT"))
                .andReturn();
        String no = json.readTree(created.getResponse().getContentAsString()).at("/data/payOrderNo").asText();
        assertEquals(2, db.queryForObject("SELECT COUNT(*) FROM payment_order_item", Integer.class));

        // 同键同内容重放原结果；同键换内容 409
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c01-1").contentType("application/json").content(INPATIENT_BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.payOrderNo").value(no));
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c01-1").contentType("application/json")
                        .content(INPATIENT_BODY.replace("JS-001", "JS-002")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(409));
        // 同业务键同内容（新键）返回原单；内容变化返回 409
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c01-2").contentType("application/json").content(INPATIENT_BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.payOrderNo").value(no));
        String changed = """
                {"bizType":"INPATIENT_SETTLEMENT","bizOrderNo":"JS-001","userId":"1002","patientId":"2001",
                 "title":"住院结算费用","amount":200.00,
                 "items":[{"sourceId":"81001","itemType":"BED_FEE","itemName":"床位费","unitPrice":100.00,"quantity":2,"amount":200.00}]}
                """;
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c01-3").contentType("application/json").content(changed))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(409));
        // 金额不符 43007、无权付款 403、跨组业务明细类型限制 400
        String badAmount = """
                {"bizType":"INPATIENT_SETTLEMENT","bizOrderNo":"JS-BAD","userId":"1002","patientId":"2001",
                 "title":"住院结算费用","amount":300.00,
                 "items":[{"sourceId":"81001","itemType":"BED_FEE","itemName":"床位费","unitPrice":100.00,"quantity":2,"amount":200.00}]}
                """;
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c01-bad-amount").contentType("application/json").content(badAmount))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value(43007));
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c01-noauth").contentType("application/json")
                        .content(changed.replace("JS-001", "JS-NOAUTH").replace("\"patientId\":\"2001\"", "\"patientId\":\"2003\"")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403));
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c01-baditem").contentType("application/json")
                        .content(changed.replace("JS-001", "JS-BADITEM").replace("BED_FEE", "DRUG_FEE")))
                .andExpect(status().isBadRequest());

        // PAY-C02 查单（未支付）
        web.perform(get("/internal/v1/pay/orders/" + no).header("X-Service-Token", secret))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.payOrderNo").value(no))
                .andExpect(jsonPath("$.data.patientId").value("2001"))
                .andExpect(jsonPath("$.data.paidAmount").isNumber())
                .andExpect(jsonPath("$.data.refundedAmount").isNumber())
                .andExpect(jsonPath("$.data.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.data.paidAt").doesNotExist())
                .andExpect(jsonPath("$.data.transactionNo").doesNotExist())
                .andExpect(jsonPath("$.data.refundNo").doesNotExist());
        web.perform(get("/internal/v1/pay/orders/PAY-UNKNOWN").header("X-Service-Token", secret))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(43003));
        web.perform(get("/internal/v1/pay/orders/" + no)).andExpect(status().isForbidden());

        // 患者本人付款：不调用挂号确认
        web.perform(post("/api/v1/pay/orders/" + no + "/pay").header("Authorization", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAID"));
        assertEquals(0, payableChecks.size());
        assertEquals(0, confirmations.size());
        web.perform(get("/internal/v1/pay/orders/" + no).header("X-Service-Token", secret))
                .andExpect(jsonPath("$.data.status").value("PAID"))
                .andExpect(jsonPath("$.data.paidAt").exists())
                .andExpect(jsonPath("$.data.transactionNo").value(containsString("TXN")))
                .andExpect(jsonPath("$.data.refundNo").doesNotExist());

        // PAY-C03 全额退款与幂等
        String refundBody = """
                {"payOrderNo":"%s","bizType":"INPATIENT_SETTLEMENT","bizOrderNo":"JS-001","reasonCode":"INPATIENT_CANCEL","reason":"撤销结算"}
                """.formatted(no);
        web.perform(post("/internal/v1/pay/refunds").header("X-Service-Token", secret)
                        .contentType("application/json").content(refundBody))
                .andExpect(status().isBadRequest());
        web.perform(post("/internal/v1/pay/refunds").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c03-bad").contentType("application/json")
                        .content(refundBody.replace("INPATIENT_CANCEL", "EXAM_CANCEL")))
                .andExpect(status().isBadRequest());
        var refunded = web.perform(post("/internal/v1/pay/refunds").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c03-1").contentType("application/json").content(refundBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.refundNo").value(containsString("REF")))
                .andExpect(jsonPath("$.data.payOrderNo").value(no))
                .andExpect(jsonPath("$.data.refundAmount").isNumber())
                .andExpect(jsonPath("$.data.refundedAt").exists())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andReturn();
        String refundNo = json.readTree(refunded.getResponse().getContentAsString()).at("/data/refundNo").asText();
        web.perform(post("/internal/v1/pay/refunds").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c03-1").contentType("application/json").content(refundBody))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.refundNo").value(refundNo));
        web.perform(post("/internal/v1/pay/refunds").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c03-1").contentType("application/json")
                        .content(refundBody.replace("撤销结算", "改原因")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(409));
        web.perform(post("/internal/v1/pay/refunds").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c03-2").contentType("application/json").content(refundBody))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.refundNo").value(refundNo));
        web.perform(get("/internal/v1/pay/orders/" + no).header("X-Service-Token", secret))
                .andExpect(jsonPath("$.data.status").value("REFUNDED"))
                .andExpect(jsonPath("$.data.refundNo").value(refundNo));

        // PAY-C04 检查 / 药费：建单、关闭、退款
        String examBody = """
                {"bizType":"EXAM_ORDER","bizOrderNo":"EX-001","userId":"1002","patientId":"2001","title":"检查费",
                 "amount":20.00,"items":[{"sourceId":"9001","itemType":"EXAM_FEE","itemName":"血常规","unitPrice":20.00,"quantity":1,"amount":20.00}]}
                """;
        var exam = web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "ex-1").contentType("application/json").content(examBody))
                .andExpect(status().isOk()).andReturn();
        String examNo = json.readTree(exam.getResponse().getContentAsString()).at("/data/payOrderNo").asText();
        String closeBody = "{\"bizType\":\"EXAM_ORDER\",\"bizOrderNo\":\"EX-001\",\"reasonCode\":\"EXAM_CANCEL\"}";
        web.perform(post("/internal/v1/pay/orders/" + examNo + "/close").header("X-Service-Token", secret)
                        .contentType("application/json").content(closeBody))
                .andExpect(status().isBadRequest());
        web.perform(post("/internal/v1/pay/orders/" + examNo + "/close").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c04-bad").contentType("application/json")
                        .content(closeBody.replace("EXAM_CANCEL", "INPATIENT_CANCEL")))
                .andExpect(status().isBadRequest());
        var closed = web.perform(post("/internal/v1/pay/orders/" + examNo + "/close").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c04-1").contentType("application/json").content(closeBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.payOrderNo").value(examNo))
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.closedAt").exists())
                .andReturn();
        String closedAt = json.readTree(closed.getResponse().getContentAsString()).at("/data/closedAt").asText();
        web.perform(post("/internal/v1/pay/orders/" + examNo + "/close").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c04-2").contentType("application/json").content(closeBody))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.closedAt").value(closedAt));
        web.perform(post("/internal/v1/pay/orders/" + examNo + "/close").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c04-1").contentType("application/json")
                        .content(closeBody.replace("EX-001", "EX-002")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(409));
        // 未支付单不能退款；已退款单不能关闭
        web.perform(post("/internal/v1/pay/refunds").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c03-exam").contentType("application/json")
                        .content("{\"payOrderNo\":\"" + examNo + "\",\"bizType\":\"EXAM_ORDER\",\"bizOrderNo\":\"EX-001\",\"reasonCode\":\"EXAM_CANCEL\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(43005));
        web.perform(post("/internal/v1/pay/orders/" + no + "/close").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "c04-paid").contentType("application/json")
                        .content("{\"bizType\":\"INPATIENT_SETTLEMENT\",\"bizOrderNo\":\"JS-001\",\"reasonCode\":\"INPATIENT_CANCEL\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(43005));

        // 药费：授权代办付款后缺药全退
        String rxBody = """
                {"bizType":"PRESCRIPTION","bizOrderNo":"RX-001","userId":"1002","patientId":"2002","title":"药费",
                 "amount":45.50,"items":[{"sourceId":"7001","itemType":"DRUG_FEE","itemName":"阿莫西林","unitPrice":45.50,"quantity":1,"amount":45.50}]}
                """;
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret)
                        .header("Idempotency-Key", "rx-1").contentType("application/json").content(rxBody))
                .andExpect(status().isForbidden());
        web.perform(get("/internal/v1/pay/orders/" + no).header("X-Service-Token", secret + "-li"))
                .andExpect(status().isForbidden());
        web.perform(post("/internal/v1/pay/refunds").header("X-Service-Token", secret + "-li")
                        .header("Idempotency-Key", "c03-1").contentType("application/json").content(refundBody))
                .andExpect(status().isForbidden());
        var rx = web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", secret + "-li")
                        .header("Idempotency-Key", "rx-1").contentType("application/json").content(rxBody))
                .andExpect(status().isOk()).andReturn();
        String rxNo = json.readTree(rx.getResponse().getContentAsString()).at("/data/payOrderNo").asText();
        web.perform(post("/api/v1/pay/orders/" + rxNo + "/pay").header("Authorization", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAID"));
        web.perform(post("/internal/v1/pay/refunds").header("X-Service-Token", secret + "-li")
                        .header("Idempotency-Key", "c03-rx").contentType("application/json")
                        .content("{\"payOrderNo\":\"" + rxNo + "\",\"bizType\":\"PRESCRIPTION\",\"bizOrderNo\":\"RX-001\",\"reasonCode\":\"OUT_OF_STOCK\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"));
    }

    @Test
    void crossGroupServiceIdentityEnforcesPaymentScope() throws Exception {
        String shen = secret;
        String li = secret + "-li";
        var reg = createReg("REG-SCOPE-001", "10.00");
        String regNo = reg.payOrderNo();

        // 挂号缴费单不可通过任何跨组接口查询、退款或关闭
        web.perform(get("/internal/v1/pay/orders/" + regNo).header("X-Service-Token", shen))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403));
        web.perform(get("/internal/v1/pay/orders/" + regNo).header("X-Service-Token", li))
                .andExpect(status().isForbidden());
        web.perform(post("/internal/v1/pay/refunds").header("X-Service-Token", shen)
                        .header("Idempotency-Key", "scope-reg-refund").contentType("application/json")
                        .content("{\"payOrderNo\":\"" + regNo + "\",\"bizType\":\"REGISTRATION\",\"bizOrderNo\":\"REG-SCOPE-001\",\"reasonCode\":\"REG_CANCEL\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403));
        web.perform(post("/internal/v1/pay/orders/" + regNo + "/close").header("X-Service-Token", shen)
                        .header("Idempotency-Key", "scope-reg-close").contentType("application/json")
                        .content("{\"bizType\":\"REGISTRATION\",\"bizOrderNo\":\"REG-SCOPE-001\",\"reasonCode\":\"REG_CANCEL\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403));

        // 沈组建检查单；李组不能查询或关闭检查单
        String examBody = """
                {"bizType":"EXAM_ORDER","bizOrderNo":"SC-EX-001","userId":"1002","patientId":"2001","title":"检查费",
                 "amount":20.00,"items":[{"sourceId":"9001","itemType":"EXAM_FEE","itemName":"血常规","unitPrice":20.00,"quantity":1,"amount":20.00}]}
                """;
        var exam = web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", shen)
                        .header("Idempotency-Key", "scope-ex-1").contentType("application/json").content(examBody))
                .andExpect(status().isOk()).andReturn();
        String examNo = json.readTree(exam.getResponse().getContentAsString()).at("/data/payOrderNo").asText();
        web.perform(get("/internal/v1/pay/orders/" + examNo).header("X-Service-Token", li))
                .andExpect(status().isForbidden());
        String closeExam = "{\"bizType\":\"EXAM_ORDER\",\"bizOrderNo\":\"SC-EX-001\",\"reasonCode\":\"EXAM_CANCEL\"}";
        web.perform(post("/internal/v1/pay/orders/" + examNo + "/close").header("X-Service-Token", li)
                        .header("Idempotency-Key", "scope-ex-li").contentType("application/json").content(closeExam))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403));
        web.perform(post("/internal/v1/pay/orders/" + examNo + "/close").header("X-Service-Token", shen)
                        .header("Idempotency-Key", "scope-ex-shen").contentType("application/json").content(closeExam))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CLOSED"));

        // 沈组不能建药费单；李组可以；两组使用同一 Idempotency-Key 互不影响
        String rxBody = """
                {"bizType":"PRESCRIPTION","bizOrderNo":"SC-RX-001","userId":"1002","patientId":"2002","title":"药费",
                 "amount":45.50,"items":[{"sourceId":"7001","itemType":"DRUG_FEE","itemName":"阿莫西林","unitPrice":45.50,"quantity":1,"amount":45.50}]}
                """;
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", shen)
                        .header("Idempotency-Key", "shared-key").contentType("application/json").content(rxBody))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403));
        var rx = web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", li)
                        .header("Idempotency-Key", "shared-key").contentType("application/json").content(rxBody))
                .andExpect(status().isOk()).andReturn();
        String rxNo = json.readTree(rx.getResponse().getContentAsString()).at("/data/payOrderNo").asText();
        web.perform(post("/internal/v1/pay/orders").header("X-Service-Token", shen)
                        .header("Idempotency-Key", "shared-key").contentType("application/json")
                        .content(examBody.replace("SC-EX-001", "SC-EX-002")))
                .andExpect(status().isOk());
        web.perform(get("/internal/v1/pay/orders/" + rxNo).header("X-Service-Token", shen))
                .andExpect(status().isForbidden());
        web.perform(get("/internal/v1/pay/orders/" + rxNo).header("X-Service-Token", li))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.bizType").value("PRESCRIPTION"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void registrationPayRejectedWhenRegistrationPortMissing() throws Exception {
        String patient = login("demo_patient");
        var blocked = createReg("REG-NOPORT-001", "10.00");
        Object original = ReflectionTestUtils.getField(payments, "registrationPort");
        ObjectProvider<RegistrationPaymentPort> missing = Mockito.mock(ObjectProvider.class);
        ReflectionTestUtils.setField(payments, "registrationPort", missing);
        try {
            web.perform(post("/api/v1/pay/orders/" + blocked.payOrderNo() + "/pay").header("Authorization", patient))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value(42504));
            web.perform(get("/api/v1/pay/orders/" + blocked.payOrderNo()).header("Authorization", patient))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("PENDING_PAYMENT"))
                    .andExpect(jsonPath("$.data.transaction").doesNotExist());
            assertEquals(0, payableChecks.size());
            assertEquals(0, confirmations.size());
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM payment_transaction", Integer.class));
        } finally {
            ReflectionTestUtils.setField(payments, "registrationPort", original);
        }
    }
}
