package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.PaymentCloseRequest;
import com.carelink.li.dto.PaymentCreateRequest;
import com.carelink.li.dto.PaymentRefundRequest;
import com.carelink.li.dto.PharmacyStatusWriteback;
import com.carelink.li.dto.ai.DiagnosisAiInput;
import com.carelink.li.dto.ref.DoctorBriefView;
import com.carelink.li.dto.ref.PharmacyCheckInView;
import com.carelink.li.dto.ref.PharmacyCheckInPage;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.dto.ref.RegistrationSummaryView;
import com.carelink.li.port.ExamReportClient;
import com.carelink.li.port.ExamWorkstationClient;
import com.carelink.li.service.SiteAuthService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class CrossGroupHttpAdaptersTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CareLinkClientProperties properties = new CareLinkClientProperties();
    private final AtomicReference<HttpExchange> last = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> reply = new AtomicReference<>();
    private final AtomicReference<Integer> replyStatus = new AtomicReference<>(200);
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        properties.getYu().setBaseUrl(base);
        properties.getYu().setServiceToken("yu-li-token");
        properties.getShen().setBaseUrl(base);
        properties.getShen().setServiceToken("shen-li-token");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void diagnosisSendsReferenceOnlyWhenProvided() throws Exception {
        properties.getAi().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.getAi().setServiceToken("test-ai-token");
        reply.set(json("{\"output\":{\"diagnosisAdvice\":\"待复核\",\"evidence\":\"测试\",\"missingFields\":[]}}"));
        var input = new DiagnosisAiInput(List.of(
                new DiagnosisAiInput.ResultItem("胸部CT", "影像描述", null),
                new DiagnosisAiInput.ResultItem("血常规", "检验结果", ""),
                new DiagnosisAiInput.ResultItem("测试指标", "5", "1-10")
        ), "联调", "测试摘要", "NONE_KNOWN");

        new HttpAiStructuredAdapter(properties, mapper).invoke("test-request", "DIAGNOSIS", input);

        var results = mapper.readTree(body.get()).at("/input/results");
        assertThat(results.size()).isEqualTo(3);
        assertThat(results.get(0).has("reference")).isFalse();
        assertThat(results.get(1).has("reference")).isFalse();
        assertThat(results.get(2).get("reference").asText()).isEqualTo("1-10");
        assertThat(results.get(0).get("name").asText()).isEqualTo("胸部CT");
        assertThat(results.get(0).get("value").asText()).isEqualTo("影像描述");
    }

    @Test
    void emrSummaryIncludesExamDiagnosisPurpose() {
        reply.set(json(data("{\"registrationId\":\"1001\",\"chiefComplaint\":\"测试摘要\"}")));
        var summary = new HttpEmrSummaryAdapter(properties, mapper).getSummary("1001");

        assertThat(last.get().getRequestMethod()).isEqualTo("GET");
        assertThat(last.get().getRequestURI().getPath())
                .isEqualTo("/internal/shen/v1/outpatient-visits/1001/emr-summary");
        assertThat(last.get().getRequestURI().getRawQuery()).isEqualTo("purpose=EXAM_DIAGNOSIS");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("shen-li-token");
        assertThat(summary.getChiefComplaint()).isEqualTo("测试摘要");
    }

    @Test
    void emrSummaryPreservesNotFoundWhenNoRecordIsShareable() {
        replyStatus.set(404);
        reply.set("{\"code\":404,\"message\":\"没有可共享的门诊病历\",\"data\":null}");
        var adapter = new HttpEmrSummaryAdapter(properties, mapper);

        assertThatThrownBy(() -> adapter.getSummary("1002"))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void staffDirectoryUsesCom07AndServiceToken() throws Exception {
        reply.set(json(data("{\"doctorId\":\"3003\",\"doctorName\":\"吴清扬\",\"status\":\"ACTIVE\"," +
                "\"departments\":[{\"departmentId\":\"204\",\"departmentName\":\"检验科\"}]}")));
        HttpStaffDirectoryAdapter adapter = new HttpStaffDirectoryAdapter(properties, mapper);

        Optional<DoctorBriefView> doctor = adapter.findDoctor("3003", "EXAM_DOCTOR", "204");

        assertThat(doctor).isPresent();
        assertThat(doctor.get().doctorId()).isEqualTo("3003");
        assertThat(doctor.get().departments().get(0).departmentId()).isEqualTo("204");
        assertThat(last.get().getRequestMethod()).isEqualTo("GET");
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/v1/doctors/3003");
        assertThat(last.get().getRequestURI().getQuery()).contains("roleCode=EXAM_DOCTOR").contains("departmentId=204");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("yu-li-token");

        replyStatus.set(404);
        reply.set("{}");
        assertThat(adapter.findDoctor("3003", "PHARMACIST", "206")).isEmpty();
    }

    @Test
    void paymentAdapterUsesYuInternalPathsAndIdempotencyKey() throws Exception {
        HttpPaymentAdapter adapter = new HttpPaymentAdapter(properties, mapper);

        reply.set(json(data("{\"payOrderNo\":\"PAY-1\",\"bizType\":\"PRESCRIPTION\"," +
                "\"bizOrderNo\":\"RX1\",\"amount\":18.50,\"status\":\"PENDING_PAYMENT\"}")));
        var created = adapter.createOrder(new PaymentCreateRequest("PRESCRIPTION", "RX1", "1006", "2001",
                "处方药费", new BigDecimal("18.50"), List.of(new PaymentCreateRequest.Item(
                        "10001", "DRUG_FEE", "阿莫西林", new BigDecimal("18.50"), BigDecimal.ONE,
                        new BigDecimal("18.50")))), "pay-key-1");
        assertThat(created.payOrderNo()).isEqualTo("PAY-1");
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/v1/pay/orders");
        assertThat(last.get().getRequestHeaders().getFirst("Idempotency-Key")).isEqualTo("pay-key-1");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("yu-li-token");
        assertThat(body.get()).contains("bizOrderNo").contains("RX1").doesNotContain("doctorId");

        reply.set(json(data("{\"payOrderNo\":\"PAY-1\",\"bizType\":\"PRESCRIPTION\"," +
                "\"bizOrderNo\":\"RX1\",\"patientId\":\"2001\",\"amount\":18.50,\"paidAmount\":18.50," +
                "\"refundedAmount\":0,\"status\":\"PAID\"}")));
        var order = adapter.getOrder("PAY-1");
        assertThat(order.status()).isEqualTo("PAID");
        assertThat(last.get().getRequestMethod()).isEqualTo("GET");
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/v1/pay/orders/PAY-1");

        reply.set(json(data("{\"refundNo\":\"RF-1\",\"payOrderNo\":\"PAY-1\",\"refundAmount\":18.50," +
                "\"refundedAt\":\"2026-12-28T10:00:00Z\",\"status\":\"SUCCESS\"}")));
        var refund = adapter.refund(new PaymentRefundRequest("PAY-1", "PRESCRIPTION", "RX1", "OUT_OF_STOCK",
                "缺药退款"), "refund-key");
        assertThat(refund.refundNo()).isEqualTo("RF-1");
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/v1/pay/refunds");

        reply.set(json(data("{\"payOrderNo\":\"PAY-1\",\"status\":\"CLOSED\"," +
                "\"closedAt\":\"2026-12-28T10:00:00Z\"}")));
        var closed = adapter.closeOrder(new PaymentCloseRequest("PAY-1", "PRESCRIPTION", "RX1", "OUT_OF_STOCK"),
                "close-key");
        assertThat(closed.status()).isEqualTo("CLOSED");
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/v1/pay/orders/PAY-1/close");
        assertThat(body.get()).contains("bizType").contains("reasonCode").doesNotContain("payOrderNo");

        replyStatus.set(409);
        reply.set(json("{\"code\":409,\"message\":\"conflict\",\"data\":null}"));
        assertThatThrownBy(() -> adapter.closeOrder(new PaymentCloseRequest("PAY-1", "PRESCRIPTION", "RX1",
                "OUT_OF_STOCK"), "close-key-2")).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    void shenPharmacyAdaptersUseServiceTokenAndPaths() throws Exception {
        HttpPharmacyCheckInAdapter checkIn = new HttpPharmacyCheckInAdapter(properties, mapper);
        reply.set(json(data("{\"prescriptionNo\":\"RX1\",\"registrationId\":\"7001\"," +
                "\"checkInStatus\":\"CHECKED_IN\",\"checkedInAt\":\"2026-12-28T09:00:00+08:00\"," +
                "\"pharmacyStatus\":\"CHECKED_IN\"}")));
        PharmacyCheckInView view = checkIn.getCheckIn("RX1");
        assertThat(view.getCheckInStatus()).isEqualTo("CHECKED_IN");
        assertThat(last.get().getRequestURI().getPath())
                .isEqualTo("/internal/shen/v1/prescriptions/RX1/check-in");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("shen-li-token");

        HttpPrescriptionQueryAdapter query = new HttpPrescriptionQueryAdapter(properties, mapper);
        reply.set(json(data("{\"prescriptionNo\":\"RX1\",\"patientId\":\"2001\",\"pharmacyStatus\":\"CHECKED_IN\"," +
                "\"payerUserId\":\"8001\"," +
                "\"items\":[{\"prescriptionItemId\":\"10001\",\"drugId\":\"5\",\"drugName\":\"阿莫西林胶囊\"," +
                "\"drugNumber\":2,\"drugPrice\":18.50,\"amount\":37.00}]}")));
        PrescriptionView prescription = query.getPrescription("RX1");
        assertThat(prescription.getPrescriptionNo()).isEqualTo("RX1");
        assertThat(prescription.getPayerUserId()).isEqualTo("8001");
        assertThat(prescription.getItems().get(0).getPrescriptionItemId()).isEqualTo("10001");
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/shen/v1/prescriptions/RX1");

        HttpPrescriptionWritebackAdapter writeback = new HttpPrescriptionWritebackAdapter(properties, mapper);
        reply.set(json("{\"code\":200,\"message\":\"操作成功\",\"data\":null}"));
        writeback.writePharmacyStatus("RX1", new PharmacyStatusWriteback("REVIEWED", null, null,
                null, "3004", "PASS", "同意", null, null, null, null, null, null, null), "wb-key");
        assertThat(last.get().getRequestMethod()).isEqualTo("POST");
        assertThat(last.get().getRequestURI().getPath())
                .isEqualTo("/internal/shen/v1/prescriptions/RX1/pharmacy-status");
        assertThat(last.get().getRequestHeaders().getFirst("Idempotency-Key")).isEqualTo("wb-key");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("shen-li-token");

        replyStatus.set(404);
        reply.set("{}");
        assertThat(query.getPrescription("missing")).isNull();
        assertThat(checkIn.getCheckIn("missing")).isNull();
    }

    @Test
    void pharmacyCheckInListUsesSupplementalShenEndpointAndFilters() {
        reply.set(json(data("{\"items\":[{\"prescriptionNo\":\"RX1\",\"registrationId\":\"7001\"," +
                "\"patientId\":\"5001\",\"patientName\":\"演示患者甲\",\"checkInStatus\":\"CHECKED_IN\"," +
                "\"checkedInAt\":\"2026-12-30T08:00:00+08:00\",\"pharmacyStatus\":\"CHECKED_IN\"}]," +
                "\"page\":1,\"size\":20,\"total\":1}")));

        PharmacyCheckInPage page = new HttpPharmacyCheckInListAdapter(properties, mapper)
                .listCheckedIn(1, 20);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).singleElement().satisfies(item -> {
            assertThat(item.getPrescriptionNo()).isEqualTo("RX1");
            assertThat(item.getPatientId()).isEqualTo("5001");
            assertThat(item.getPatientName()).isEqualTo("演示患者甲");
            assertThat(item.getCheckInStatus()).isEqualTo("CHECKED_IN");
        });
        assertThat(last.get().getRequestURI().getPath())
                .isEqualTo("/internal/shen/v1/pharmacy-check-ins");
        assertThat(last.get().getRequestURI().getRawQuery())
                .isEqualTo("checkInStatus=CHECKED_IN&pharmacyStatus=CHECKED_IN&page=1&size=20");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("shen-li-token");
    }

    @Test
    void pharmacyCheckInListMissingEndpointIsUnavailableInsteadOfEmpty() {
        replyStatus.set(404);
        reply.set("{\"code\":404,\"message\":\"未找到\",\"data\":null}");

        assertThatThrownBy(() -> new HttpPharmacyCheckInListAdapter(properties, mapper).listCheckedIn(1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.UNAVAILABLE));
    }

    @Test
    void registrationSummaryReadsPayerAccountFromR035() {
        reply.set(json(data("{\"registrationId\":\"1001\",\"patientId\":\"2001\"," +
                "\"userId\":\"8001\",\"status\":\"CHECKED_IN\"}")));

        RegistrationSummaryView summary = new HttpRegistrationSummaryAdapter(properties, mapper)
                .getSummary("1001", "2001");

        assertThat(summary.getUserId()).isEqualTo("8001");
        assertThat(summary.getPatientId()).isEqualTo("2001");
        assertThat(last.get().getRequestURI().getPath())
                .isEqualTo("/internal/v1/registration/orders/1001/summary");
        assertThat(last.get().getRequestURI().getRawQuery()).isEqualTo("patientId=2001");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("yu-li-token");
        assertThat(last.get().getRequestHeaders().getFirst("Authorization")).isNull();
    }

    @Test
    void yuAuthClientUsesInternalSsoExchangeMeLogoutAndCom09() throws Exception {
        YuAuthClient client = new YuAuthClient(properties, mapper);
        String code = "A".repeat(43);
        reply.set(json(data("{\"token\":\"workspace-jwt\",\"user\":{\"userId\":\"1005\"," +
                "\"username\":\"demo_exam\",\"realName\":\"吴清扬\",\"roles\":[\"EXAM_DOCTOR\"]," +
                "\"target\":\"exam\",\"expiresAt\":\"2026-12-29T08:00:00Z\"}}")));
        YuAuthClient.Exchange exchange = client.exchange(code);
        assertThat(exchange.token()).isEqualTo("workspace-jwt");
        assertThat(exchange.user().userId()).isEqualTo("1005");
        assertThat(exchange.user().target()).isEqualTo("exam");
        assertThat(exchange.user().expiresAt()).isEqualTo(Instant.parse("2026-12-29T08:00:00Z"));
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/v1/auth/exchange");
        assertThat(last.get().getRequestMethod()).isEqualTo("POST");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("yu-li-token");
        assertThat(last.get().getRequestHeaders().getFirst("Authorization")).isNull();
        assertThat(body.get()).contains(code);

        reply.set(json(data("{\"userId\":\"1005\",\"username\":\"demo_exam\",\"realName\":\"吴清扬\"," +
                "\"roles\":[\"EXAM_DOCTOR\"],\"target\":\"exam\",\"expiresAt\":\"2026-12-29T08:00:00Z\"}")));
        YuAuthClient.Account account = client.me("workspace-jwt");
        assertThat(account.userId()).isEqualTo("1005");
        assertThat(account.target()).isEqualTo("exam");
        assertThat(account.roles()).containsExactly("EXAM_DOCTOR");
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/v1/auth/me");
        assertThat(last.get().getRequestHeaders().getFirst("X-Workspace-Token")).isEqualTo("workspace-jwt");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("yu-li-token");
        assertThat(last.get().getRequestHeaders().getFirst("Authorization")).isNull();

        reply.set(json(data("{\"doctorId\":\"3003\",\"status\":\"ACTIVE\"}")));
        var mapping = client.mapDoctor("1005");
        assertThat(mapping).isPresent();
        assertThat(mapping.get().doctorId()).isEqualTo("3003");
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/v1/doctors/by-user/1005");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("yu-li-token");

        reply.set(json("{\"code\":200,\"message\":\"操作成功\",\"data\":null}"));
        client.logout("workspace-jwt");
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/v1/auth/logout");
        assertThat(last.get().getRequestMethod()).isEqualTo("POST");
        assertThat(last.get().getRequestHeaders().getFirst("X-Workspace-Token")).isEqualTo("workspace-jwt");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("yu-li-token");
        assertThat(last.get().getRequestHeaders().getFirst("Authorization")).isNull();
    }

    @Test
    void yuExchangeMapsConsumedOrExpiredCodeToUnauthorized() throws Exception {
        YuAuthClient client = new YuAuthClient(properties, mapper);
        replyStatus.set(401);
        reply.set("{\"code\":401,\"message\":\"请重新登录\",\"data\":null}");

        assertThatThrownBy(() -> client.exchange("A".repeat(43)))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).errorCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED));
    }

    @Test
    void existingExamClientsSendLiCredentialsAsServiceToken() throws Exception {
        ExamWorkstationClient workstation = new ExamWorkstationClient(properties,
                mock(SiteAuthService.class));
        reply.set(json(data("{\"examRequestId\":\"7001\",\"registrationId\":\"1001\"," +
                "\"checkInStatus\":\"CHECKED_IN\",\"examState\":\"CHECKED_IN\",\"payStatus\":\"PAID\"," +
                "\"checkedInAt\":\"2026-12-28T09:00:00+08:00\"}")));
        workstation.checkIn(7001, 1001);
        assertThat(last.get().getRequestURI().getPath())
                .isEqualTo("/internal/shen/v1/exam-requests/7001/check-in");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("shen-li-token");
        assertThat(last.get().getRequestHeaders().getFirst("Authorization")).isNull();

        ExamReportClient reports = new ExamReportClient(properties);
        reply.set(json(data("{\"fixture\":\"ok\"}")));
        reports.sync(701, Map.of("examState", "EXECUTING"), "EXECUTING-701");
        assertThat(last.get().getRequestMethod()).isEqualTo("POST");
        assertThat(last.get().getRequestURI().getPath())
                .isEqualTo("/internal/shen/v1/exam-requests/701/execution");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("shen-li-token");
        assertThat(last.get().getRequestHeaders().getFirst("Authorization")).isNull();
        assertThat(last.get().getRequestHeaders().getFirst("Idempotency-Key")).isEqualTo("EXECUTING-701");

        reply.set(json(data("{\"fileId\":\"9001\",\"bizType\":\"REPORT\",\"bizId\":\"701\"}")));
        reports.checkFile(701, "9001");
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/v1/files/9001");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("yu-li-token");
        assertThat(last.get().getRequestHeaders().getFirst("Authorization")).isNull();

        reply.set(json(data("{\"departmentId\":\"20\",\"status\":\"ENABLED\"}")));
        workstation.requireDepartment(20);
        assertThat(last.get().getRequestURI().getPath()).isEqualTo("/internal/v1/departments/20");
        assertThat(last.get().getRequestHeaders().getFirst("X-Service-Token")).isEqualTo("yu-li-token");
        assertThat(last.get().getRequestHeaders().getFirst("Authorization")).isNull();
    }

    private void handle(HttpExchange exchange) throws IOException {
        last.set(exchange);
        body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        byte[] bytes = reply.get().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(replyStatus.get(), bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String json(String data) {
        return "{\"code\":200,\"message\":\"操作成功\",\"data\":" + data + "}";
    }

    private static String data(String object) {
        return object;
    }
}
