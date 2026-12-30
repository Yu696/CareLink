package org.carelink.yu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.carelink.yu.registration.dto.CreatedOrder;
import org.carelink.yu.registration.dto.OrderView;
import org.carelink.yu.registration.dto.RegistrationSummaryView;
import org.carelink.yu.registration.dto.SuspensionResult;
import org.carelink.yu.registration.service.RegistrationOrderService;
import org.carelink.yu.registration.service.RegistrationSuspensionService;
import org.carelink.yu.registration.service.RegistrationWaitlistService;
import org.carelink.yu.registration.mapper.RegistrationWaitlistMapper;
import org.carelink.yu.registration.support.WaitlistExpiryJob;
import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.payment.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class RegistrationFlowTest {
    private static final String SECRET = "test-service-token-0123456789-abcdefghijklmnopqrstuvwxyz";
    private static final String PASSWORD = "Test-pass-123456";
    private static final ZoneId HOSPITAL_ZONE = ZoneId.of("Asia/Shanghai");

    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired RegistrationOrderService orderService;
    @Autowired RegistrationSuspensionService suspensionService;
    @Autowired RegistrationWaitlistService waitlistService;
    @Autowired RegistrationWaitlistMapper waitlistMapper;
    @Autowired PaymentService payments;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) {
        props.add("carelink.services.shen", () -> SECRET);
        props.add("carelink.demo-password", () -> PASSWORD);
        props.add("spring.datasource.url",
                () -> "jdbc:h2:mem:carelink_reg;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        props.add("spring.sql.init.schema-locations", () -> "classpath:registration-test-schema.sql");
    }

    private LocalDateTime futureStart;

    @BeforeEach
    void reset() {
        for (String table : List.of("notification", "registration_waitlist", "schedule_suspension",
                "registration_order", "user_patient_relation", "patient", "schedule_slot", "schedule",
                "week_plan", "doctor_department", "doctor", "department", "clinic_room", "shift_period",
                "registration_level", "refund_record", "payment_transaction", "payment_order_item", "payment_order")) {
            db.update("DELETE FROM " + table);
        }
        futureStart = LocalDateTime.now(ZoneOffset.UTC).plusHours(2).withSecond(0).withNano(0);
        LocalDate visitDate = futureStart.toInstant(ZoneOffset.UTC).atZone(HOSPITAL_ZONE).toLocalDate();
        LocalDateTime scheduleEnd = futureStart.plusHours(4);

        db.update("""
                INSERT INTO department (id, department_code, department_name, status, deleted)
                VALUES (201, 'D201', '内科', 'ENABLED', 0)
                """);
        db.update("""
                INSERT INTO doctor (id, user_id, employee_no, gender, title, status, deleted)
                VALUES (3001, 1003, 'EMP-3001', 'FEMALE', '主治医师', 'ACTIVE', 0)
                """);
        db.update("""
                INSERT INTO doctor_department (id, doctor_id, department_id, is_primary, outpatient_enabled, status)
                VALUES (3101, 3001, 201, 1, 1, 'ENABLED')
                """);
        db.update("""
                INSERT INTO registration_level (id, level_code, registration_level_name, registration_fee, status, deleted)
                VALUES (301, 'NORMAL', '普通号', 10.00, 'ENABLED', 0)
                """);
        db.update("""
                INSERT INTO clinic_room (id, department_id, code, name, status)
                VALUES (401, 201, 'R1', '内科一诊室', 'ENABLED')
                """);
        db.update("""
                INSERT INTO shift_period (id, code, name, start_time, end_time, status)
                VALUES (501, 'AM', '上午', '08:00:00', '12:00:00', 'ENABLED')
                """);
        db.update("""
                INSERT INTO week_plan (id, department_id, week_code, start_date, end_date, status, created_by)
                VALUES (4001, 201, '2026-W52', ?, ?, 'PUBLISHED', 1001)
                """, java.sql.Date.valueOf(visitDate.minusDays(visitDate.getDayOfWeek().getValue() - 1)),
                java.sql.Date.valueOf(visitDate.plusDays(7 - visitDate.getDayOfWeek().getValue())));
        db.update("""
                INSERT INTO schedule (id, week_plan_id, doctor_id, department_id, room_id, shift_period_id,
                    work_date, start_time, end_time, registration_level_id, registration_level_name,
                    registration_fee, status, created_by)
                VALUES (4101, 4001, 3001, 201, 401, 501, ?, ?, ?, 301, '普通号', 10.00, 'PUBLISHED', 1001)
                """, java.sql.Date.valueOf(visitDate), futureStart, scheduleEnd);
        for (int i = 0; i < 4; i++) {
            db.update("""
                    INSERT INTO schedule_slot (id, schedule_id, start_time, end_time, capacity, status)
                    VALUES (?, 4101, ?, ?, 1, 'OPEN')
                    """, 5001 + i, futureStart.plusMinutes(15L * i), futureStart.plusMinutes(15L * i + 15));
        }
        db.update("""
                INSERT INTO patient (id, patient_no, patient_name, gender, birth_date, status, deleted)
                VALUES (2001, 'DEMO-P001', '张三', 'FEMALE', '1998-05-16', 'ENABLED', 0),
                       (2002, 'DEMO-P002', '李四', 'MALE', '2001-10-11', 'ENABLED', 0)
                """);
        db.update("""
                INSERT INTO user_patient_relation (id, user_id, patient_id, relation_type, is_default, status, verified_at, verified_by)
                VALUES (2101, 1002, 2001, 'SELF', 1, 'ACTIVE', ?, 1001)
                """, LocalDateTime.now(ZoneOffset.UTC));
    }

    private String login(String username) throws Exception {
        MvcResult result = web.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", username, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsString()).at("/data/token").asText();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    /** 走真实 PAY-02 模拟支付后调用 REG-05。 */
    private OrderView pay(JsonNode created) {
        String orderNo = created.at("/data/orderNo").asText();
        String payOrderNo = created.at("/data/payOrderNo").asText();
        var actor = new LoginUser(1002L, "demo_patient", List.of("PATIENT"), "test-session");
        payments.payMock(payOrderNo, actor);
        return orderService.confirmPayment(orderNo, payOrderNo, new BigDecimal("10.00"), Instant.now());
    }

    @Test
    void patientDataAndOffers() throws Exception {
        String patient = login("demo_patient");
        web.perform(get("/api/v1/patients").header("Authorization", patient))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].patientId").value("2001"))
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"));
        web.perform(get("/api/v1/patients/2002").header("Authorization", patient))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(45003));

        web.perform(get("/api/v1/registration/schedules").header("Authorization", patient))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].scheduleId").value("4101"))
                .andExpect(jsonPath("$.data.items[0].registrationFee").value(10.0))
                .andExpect(jsonPath("$.data.items[0].slots.length()").value(4));
        web.perform(get("/api/v1/registration/schedules?availableOnly=true").header("Authorization", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].slots[0].available").value(true));
        web.perform(get("/api/v1/registration/schedules/4101").header("Authorization", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.slots.length()").value(4));
    }

    @Test
    void createIdempotencyPaymentCheckInAndNoShow() throws Exception {
        String patient = login("demo_patient");
        String doctor = login("demo_doctor");
        String body = """
                {"patientId":"2001","scheduleId":4101,"slotId":5001}
                """;
        MvcResult created = web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "key-1").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.data.payStatus").value("UNPAID"))
                .andReturn();
        JsonNode data = body(created).get("data");
        String registrationId = data.get("registrationId").asText();
        String orderNo = data.get("orderNo").asText();
        String payOrderNo = data.get("payOrderNo").asText();
        assertThat(slotInt("booked_count", 5001)).isEqualTo(1);

        web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "key-1").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.registrationId").value(registrationId));
        web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "key-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"slotId\":5002}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(42009));

        // REG-05：核对两单与金额后确认收款；支付不再扣号，重复确认幂等。
        OrderView reserved = pay(body(created));
        assertThat(reserved.status()).isEqualTo("RESERVED");
        assertThat(reserved.payStatus()).isEqualTo("PAID");
        assertThat(slotInt("booked_count", 5001)).isEqualTo(1);
        OrderView again = orderService.confirmPayment(orderNo, payOrderNo, new BigDecimal("10.00"), Instant.now());
        assertThat(again.registrationId()).isEqualTo(reserved.registrationId());

        db.update("UPDATE registration_order SET visit_date = ? WHERE id = ?",
                java.sql.Date.valueOf(LocalDate.now(HOSPITAL_ZONE)), Long.parseLong(registrationId));
        web.perform(post("/api/v1/registration/orders/" + registrationId + "/check-in").header("Authorization", doctor))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CHECKED_IN"));
        web.perform(post("/api/v1/registration/orders/" + registrationId + "/visit-complete").header("Authorization", doctor))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("VISITED"));
        web.perform(get("/internal/v1/registration/orders/visit-valid")
                        .param("registrationId", registrationId).param("patientId", "2001")
                        .header("X-Service-Token", SECRET))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(true))
                .andExpect(jsonPath("$.data.status").value("VISITED"));

        // R022 爽约：预约成功且已过时段仍未签到。
        MvcResult second = web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "key-2").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"slotId\":5004}"))
                .andExpect(status().isCreated()).andReturn();
        long secondId = body(second).at("/data/registrationId").asLong();
        db.update("""
                UPDATE registration_order SET status='RESERVED', pay_status='PAID',
                    start_time=?, end_time=? WHERE id=?
                """, LocalDateTime.now(ZoneOffset.UTC).minusMinutes(40),
                LocalDateTime.now(ZoneOffset.UTC).minusMinutes(25), secondId);
        web.perform(post("/api/v1/registration/orders/" + secondId + "/no-show").header("Authorization", doctor))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("NO_SHOW"));
    }

    @Test
    void registrationSummaryIncludesOptionalUserId() throws Exception {
        String patient = login("demo_patient");
        MvcResult created = web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "summary-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"slotId\":5001}"))
                .andExpect(status().isCreated()).andReturn();
        String registrationId = body(created).at("/data/registrationId").asText();

        web.perform(get("/internal/v1/registration/orders/" + registrationId + "/summary")
                        .param("patientId", "2001").header("X-Service-Token", SECRET))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.registrationId").value(registrationId))
                .andExpect(jsonPath("$.data.patientId").value("2001"))
                .andExpect(jsonPath("$.data.userId").value("1002"));

        var withoutAccount = new RegistrationSummaryView(Long.parseLong(registrationId), 2001L, null, 3001L,
                201L, LocalDate.of(2026, 1, 1), Instant.parse("2026-01-01T01:00:00Z"),
                Instant.parse("2026-01-01T01:15:00Z"), "RESERVED");
        JsonNode summary = json.readTree(json.writeValueAsString(withoutAccount));
        assertThat(summary.has("userId")).isFalse();
        assertThat(summary.path("patientId").asText()).isEqualTo("2001");
    }

    @Test
    void paidCancelRefundsOnce() throws Exception {
        String patient = login("demo_patient");
        MvcResult created = web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "paid-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"slotId\":5003}"))
                .andExpect(status().isCreated()).andReturn();
        String id = body(created).at("/data/registrationId").asText();
        pay(body(created));
        web.perform(post("/api/v1/registration/orders/" + id + "/cancel").header("Authorization", patient)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"退号\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.payStatus").value("REFUNDED"))
                .andExpect(jsonPath("$.data.refundNo").isNotEmpty())
                .andExpect(jsonPath("$.data.refundAmount").value(10.0));
        assertThat(slotInt("booked_count", 5003)).isZero();
        // 重复退号不再释放。
        web.perform(post("/api/v1/registration/orders/" + id + "/cancel").header("Authorization", patient))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(42303));
        assertThat(slotInt("booked_count", 5003)).isZero();
    }

    @Test
    void waitlistRescheduleAndAddSlot() throws Exception {
        String patient = login("demo_patient");
        String doctor = login("demo_doctor");
        // 未满时不允许候补。
        web.perform(post("/api/v1/registration/waitlist").header("Authorization", patient)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"targetSlotId\":5001,\"type\":\"WAIT_FOR_RELEASE\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(42301));

        MvcResult order = web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "w-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"slotId\":5002}"))
                .andExpect(status().isCreated()).andReturn();
        String orderId = body(order).at("/data/registrationId").asText();
        MvcResult wait = web.perform(post("/api/v1/registration/waitlist").header("Authorization", patient)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"targetSlotId\":5002,\"type\":\"WAIT_FOR_RELEASE\"}"))
                .andExpect(status().isCreated()).andReturn();
        String waitId = body(wait).at("/data/waitlistId").asText();

        web.perform(post("/api/v1/registration/orders/" + orderId + "/cancel").header("Authorization", patient))
                .andExpect(status().isOk());
        web.perform(get("/api/v1/registration/waitlist").param("scheduleId", "4101").header("Authorization", patient))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].status").value("NOTIFIED"))
                .andExpect(jsonPath("$.data.items[0].assignedSlotId").value("5002"));
        assertThat(slotInt("held_count", 5002)).isEqualTo(1);
        assertThat(slotInt("booked_count", 5002)).isZero();

        web.perform(post("/api/v1/registration/waitlist/" + waitId + "/accept").header("Authorization", patient))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING_PAYMENT"));
        assertThat(slotInt("booked_count", 5002)).isEqualTo(1);
        assertThat(slotInt("held_count", 5002)).isZero();

        // R019 改约：新单成功，旧单取消并释放一次。
        MvcResult oldOrder = web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "r-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"slotId\":5003}"))
                .andExpect(status().isCreated()).andReturn();
        String oldId = body(oldOrder).at("/data/registrationId").asText();
        String rescheduleBody = """
                {"targetScheduleId":4101,"targetSlotId":5004,"reason":"改约"}
                """;
        MvcResult rescheduled = web.perform(post("/api/v1/registration/orders/" + oldId + "/reschedule")
                        .header("Authorization", patient).header("Idempotency-Key", "r-2")
                        .contentType(MediaType.APPLICATION_JSON).content(rescheduleBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.oldStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.data.newRegistration.status").value("PENDING_PAYMENT"))
                .andReturn();
        String newId = body(rescheduled).at("/data/newRegistration/registrationId").asText();
        web.perform(post("/api/v1/registration/orders/" + oldId + "/reschedule")
                        .header("Authorization", patient).header("Idempotency-Key", "r-2")
                        .contentType(MediaType.APPLICATION_JSON).content(rescheduleBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.newRegistration.registrationId").value(newId));
        assertThat(slotInt("booked_count", 5003)).isZero();
        assertThat(slotInt("booked_count", 5004)).isEqualTo(1);

        // R033 加号审批：ADD 增加容量并建单。
        MvcResult addWait = web.perform(post("/api/v1/registration/waitlist").header("Authorization", patient)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"targetSlotId\":5003,\"type\":\"ADD_SLOT\"}"))
                .andExpect(status().isCreated()).andReturn();
        String addWaitId = body(addWait).at("/data/waitlistId").asText();
        web.perform(post("/api/v1/registration/waitlist/" + addWaitId + "/audit").header("Authorization", doctor)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approved\":true,\"assignedSlotId\":5003}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.wait.status").value("CONVERTED"))
                .andExpect(jsonPath("$.data.registration.status").value("PENDING_PAYMENT"));
        assertThat(slotInt("capacity", 5003)).isEqualTo(2);
        assertThat(slotInt("booked_count", 5003)).isEqualTo(1);
    }

    @Test
    void suspensionCancelsOrdersRefundsAndExpiresWaitlist() throws Exception {
        String patient = login("demo_patient");
        MvcResult pending = web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "s-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"slotId\":5001}"))
                .andExpect(status().isCreated()).andReturn();
        String pendingId = body(pending).at("/data/registrationId").asText();

        MvcResult paid = web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "s-2").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"slotId\":5002}"))
                .andExpect(status().isCreated()).andReturn();
        String paidId = body(paid).at("/data/registrationId").asText();
        pay(body(paid));

        MvcResult full = web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "s-3").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"slotId\":5004}"))
                .andExpect(status().isCreated()).andReturn();
        web.perform(post("/api/v1/registration/waitlist").header("Authorization", patient)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"targetSlotId\":5004,\"type\":\"WAIT_FOR_RELEASE\"}"))
                .andExpect(status().isCreated());

        SuspensionResult result = suspensionService.cancelForSuspension(4101L, "医生临时停诊", 1001L);
        assertThat(result.affectedOrderCount()).isEqualTo(3);
        assertThat(db.queryForObject("SELECT status FROM registration_order WHERE id = ?", String.class,
                Long.parseLong(pendingId))).isEqualTo("SUSPENDED_CANCELLED");
        var refunded = db.queryForMap("SELECT status, pay_status, refund_no FROM registration_order WHERE id = ?",
                Long.parseLong(paidId));
        assertThat(refunded.get("status")).isEqualTo("SUSPENDED_CANCELLED");
        assertThat(refunded.get("pay_status")).isEqualTo("REFUNDED");
        assertThat(refunded.get("refund_no")).isNotNull();
        assertThat(db.queryForObject(
                "SELECT status FROM registration_waitlist WHERE schedule_id = 4101", String.class))
                .isEqualTo("EXPIRED");
        assertThat(db.queryForObject("SELECT SUM(booked_count + held_count) FROM schedule_slot WHERE schedule_id = 4101",
                Integer.class)).isZero();
        SuspensionResult repeated = suspensionService.cancelForSuspension(4101L, "医生临时停诊", 1001L);
        assertThat(repeated.suspensionId()).isEqualTo(result.suspensionId());
        assertThat(repeated.affectedOrderCount()).isEqualTo(3);
    }

    @Test
    void waitlistExpiryReleasesHoldAndOffersNext() throws Exception {
        String patient = login("demo_patient");
        MvcResult order = web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "exp-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"slotId\":5001}"))
                .andExpect(status().isCreated()).andReturn();
        String orderId = body(order).at("/data/registrationId").asText();
        MvcResult wait = web.perform(post("/api/v1/registration/waitlist").header("Authorization", patient)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"targetSlotId\":5001,\"type\":\"WAIT_FOR_RELEASE\"}"))
                .andExpect(status().isCreated()).andReturn();
        String waitId = body(wait).at("/data/waitlistId").asText();
        web.perform(post("/api/v1/registration/orders/" + orderId + "/cancel").header("Authorization", patient))
                .andExpect(status().isOk());
        assertThat(slotInt("held_count", 5001)).isEqualTo(1);

        // 第二位候补排队，验证过期释放后自动顺延给下一位。
        db.update("""
                INSERT INTO registration_waitlist (id, wait_no, user_id, patient_id, patient_name,
                    schedule_id, target_slot_id, type, status, version)
                VALUES (9001, 'WL-9001', 1002, 2002, '李四', 4101, 5001, 'WAIT_FOR_RELEASE', 'QUEUING', 0)
                """);
        db.update("UPDATE registration_waitlist SET expires_at = ? WHERE id = ?",
                LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1), Long.parseLong(waitId));

        // 通过定时任务同款扫描逻辑处理过期候补。
        new WaitlistExpiryJob(waitlistMapper, waitlistService).expireOverdue();
        assertThat(db.queryForObject("SELECT status FROM registration_waitlist WHERE id = ?",
                String.class, Long.parseLong(waitId))).isEqualTo("EXPIRED");
        var next = db.queryForMap("SELECT status, assigned_slot_id FROM registration_waitlist WHERE id = 9001");
        assertThat(next.get("status")).isEqualTo("NOTIFIED");
        assertThat(String.valueOf(next.get("assigned_slot_id"))).isEqualTo("5001");
        assertThat(slotInt("held_count", 5001)).isEqualTo(1);
        assertThat(slotInt("booked_count", 5001)).isZero();
        // 重复扫描不会重复释放。
        assertThat(waitlistService.expireOverdueById(Long.parseLong(waitId))).isFalse();
        assertThat(slotInt("held_count", 5001)).isEqualTo(1);
    }

    @Test
    void doctorQualificationRevokedCannotOperate() throws Exception {
        String patient = login("demo_patient");
        String doctor = login("demo_doctor");
        MvcResult created = web.perform(post("/api/v1/registration/orders").header("Authorization", patient)
                        .header("Idempotency-Key", "qual-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"scheduleId\":4101,\"slotId\":5002}"))
                .andExpect(status().isCreated()).andReturn();
        pay(body(created));
        db.update("UPDATE registration_order SET visit_date = ? WHERE id = ?",
                java.sql.Date.valueOf(LocalDate.now(HOSPITAL_ZONE)),
                Long.parseLong(body(created).at("/data/registrationId").asText()));

        // 关闭该医生在本科室的门诊资格后，不能再签到/完成就诊。
        db.update("UPDATE doctor_department SET outpatient_enabled = 0 WHERE doctor_id = 3001 AND department_id = 201");
        web.perform(post("/api/v1/registration/orders/" + body(created).at("/data/registrationId").asText() + "/check-in")
                        .header("Authorization", doctor))
                .andExpect(status().isForbidden());
        // 档案停用同样拒绝。
        db.update("UPDATE doctor_department SET outpatient_enabled = 1 WHERE doctor_id = 3001 AND department_id = 201");
        db.update("UPDATE doctor SET status = 'INACTIVE' WHERE id = 3001");
        web.perform(post("/api/v1/registration/orders/" + body(created).at("/data/registrationId").asText() + "/visit-complete")
                        .header("Authorization", doctor))
                .andExpect(status().isForbidden());
    }

    @Test
    void notificationsAndInternalPatientInterfaces() throws Exception {
        String patient = login("demo_patient");
        String svc = SECRET;
        Map<String, Object> send = Map.of("userIds", List.of("1002", "1002"), "templateCode", "PAYMENT",
                "params", Map.of("amount", 10), "bizType", "PAYMENT", "bizId", "999");
        MvcResult sent = web.perform(post("/internal/v1/notifications").header("X-Service-Token", svc)
                        .header("Idempotency-Key", "n-1").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(send)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.acceptedCount").value(1))
                .andReturn();
        String notificationId = body(sent).at("/data/items/0/notificationId").asText();
        web.perform(post("/internal/v1/notifications").header("X-Service-Token", svc)
                        .header("Idempotency-Key", "n-1").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(send)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].notificationId").value(notificationId));
        web.perform(post("/internal/v1/notifications").header("X-Service-Token", svc)
                        .header("Idempotency-Key", "n-1").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("userIds", List.of("1002"), "templateCode", "SYSTEM",
                                "bizType", "SYSTEM"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(45005));

        web.perform(get("/api/v1/notifications/unread-count").header("Authorization", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.unreadCount").value(1));
        web.perform(patch("/api/v1/notifications/" + notificationId + "/read").header("Authorization", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.isRead").value(true));
        web.perform(get("/api/v1/notifications/unread-count").header("Authorization", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.unreadCount").value(0));

        web.perform(get("/internal/v1/patients/2001/basic").param("purpose", "REGISTRATION")
                        .header("X-Service-Token", svc).header("X-Actor-User-Id", "1002"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.patientId").value("2001"));
        web.perform(get("/internal/v1/patients/2002/basic").param("purpose", "REGISTRATION")
                        .header("X-Service-Token", svc).header("X-Actor-User-Id", "1002"))
                .andExpect(status().isForbidden());
        web.perform(post("/internal/v1/patients/verify-access").header("X-Service-Token", svc)
                        .header("X-Actor-User-Id", "1002").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"2001\",\"purpose\":\"REGISTRATION\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.allowed").value(true));
        web.perform(post("/internal/v1/patients/batch").header("X-Service-Token", svc)
                        .header("X-Actor-User-Id", "1002").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"REGISTRATION\",\"items\":[{\"patientId\":\"2001\"},{\"patientId\":\"2002\"}]}"))
                .andExpect(status().isForbidden());
        web.perform(get("/internal/v1/patients/2001/self")
                        .header("X-Service-Token", svc).header("X-Actor-User-Id", "1002"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.isSelf").value(true));
        web.perform(get("/internal/v1/patients/2001/self")
                        .header("X-Service-Token", svc).header("X-Actor-User-Id", "1003"))
                .andExpect(status().isForbidden());
    }

    private int slotInt(String column, long slotId) {
        Integer value = db.queryForObject("SELECT " + column + " FROM schedule_slot WHERE id = ?", Integer.class, slotId);
        return value == null ? 0 : value;
    }
}
