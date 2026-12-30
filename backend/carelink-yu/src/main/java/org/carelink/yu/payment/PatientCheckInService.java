package org.carelink.yu.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** SH-CHK-01 / SH-CHK-03. The destination verifies the patient JWT and owns the check-in record. */
@Service
public class PatientCheckInService {
    public record Receipt(String checkInStatus, Instant checkedInAt) {}

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json;
    private final String origin;

    public PatientCheckInService(ObjectMapper json, @Value("${carelink.shen.checkin.url:}") String url) {
        this.json = json;
        origin = url.strip().replaceFirst("/+$", "");
        if (!origin.isEmpty()) {
            URI uri = URI.create(origin);
            String host = uri.getHost();
            boolean privateHttp = "http".equals(uri.getScheme()) && host != null &&
                    (host.equals("127.0.0.1") || host.equals("localhost") || host.matches("100[.](6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])[.][0-9]+[.][0-9]+"));
            if (host == null || !(privateHttp || "https".equals(uri.getScheme())) || !uri.getPath().isEmpty()
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null)
                throw new IllegalArgumentException("签到地址须为 HTTPS、Tailscale 或本机服务根地址");
        }
    }

    boolean enabled() { return !origin.isEmpty(); }

    public record Rx(String prescriptionNo, String pharmacyStatus, BigDecimal totalAmount) {}

    List<Rx> prescriptions(Long registration, Long patient, String bearer) {
        if (!enabled()) throw unavailable("处方服务尚未开通，请联系药房。");
        var request = HttpRequest.newBuilder(URI.create(origin + "/api/inpatient/v1/outpatient-visits/"
                + registration + "/prescriptions")).timeout(Duration.ofSeconds(5))
                .header("Authorization", bearer).GET().build();
        var data = send(request, false);
        if (!data.isArray()) throw unavailable("未取得处方列表，请刷新。");
        var rows = new ArrayList<Rx>();
        for (var row : data) {
            var no = row.path("prescriptionNo").asText("");
            if (!no.matches("[a-zA-Z0-9_-]{1,64}") || !registration.toString().equals(row.path("registrationId").asText())
                    || !patient.toString().equals(row.path("patientId").asText()))
                throw unavailable("处方与本次就诊不符，请联系工作人员。");
            rows.add(new Rx(no, row.path("pharmacyStatus").asText(),
                    row.path("totalAmount").isNumber() ? row.get("totalAmount").decimalValue() : null));
        }
        return rows;
    }

    Receipt checkInRx(Long registration, Long patient, String no, String bearer) {
        Rx rx = prescriptions(registration, patient, bearer).stream()
                .filter(r -> r.prescriptionNo().equals(no)).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.FORBIDDEN));
        if (!"CONFIRMED".equals(rx.pharmacyStatus()))
            throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT, "处方状态已变化，请刷新查看。");
        return submit(false, no, patient, registration, "yu-rx-" + java.util.UUID.nameUUIDFromBytes(
                (registration + "/" + no).getBytes(java.nio.charset.StandardCharsets.UTF_8)), bearer);
    }

    public Receipt submit(PaymentOrder order, Long sourceId, String bearer) {
        if (origin.isEmpty()) throw unavailable("线上签到尚未开通，请到对应窗口签到。缴费结果不受影响。");
        boolean exam = PaymentService.EXAM.equals(order.getBizType());
        String ref = exam ? sourceId.toString() : order.getBizOrderNo();
        return submit(exam, ref, order.getPatientId(), null,
                "yu-checkin-" + order.getId() + "-" + (exam ? ref : "rx"), bearer);
    }

    private Receipt submit(boolean exam, String ref, Long patient, Long registration, String key, String bearer) {
        if (!ref.matches("[a-zA-Z0-9_-]{1,64}")) throw new BusinessException(ErrorCode.INVALID);
        String path = exam ? "/exam-requests/" : "/prescriptions/";
        var request = HttpRequest.newBuilder(URI.create(origin + "/api/inpatient/v1" + path + ref + "/check-in"))
                .timeout(Duration.ofSeconds(registration == null ? 8 : 5)).header("Authorization", bearer)
                .header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        var data = send(request, exam);
        if (!"CHECKED_IN".equals(data.path("checkInStatus").asText())
                || !ref.equals(data.path(exam ? "examRequestId" : "prescriptionNo").asText())
                || (exam && !"PAID".equals(data.path("payStatus").asText()))
                || (!exam && !patient.toString().equals(data.path("patientId").asText()))
                || (registration != null && !registration.toString().equals(data.path("registrationId").asText())))
            throw unavailable("签到回执与本单不符，请到窗口核实。");
        try {
            return new Receipt("CHECKED_IN", Instant.parse(data.path("checkedInAt").asText()));
        } catch (DateTimeParseException e) {
            throw unavailable("签到时间无效，请刷新核实。");
        }
    }

    private JsonNode send(HttpRequest request, boolean exam) {
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            int status = response.statusCode();
            if (status == 401 || status == 403) throw unavailable("签到服务未通过身份核验，请联系工作人员。");
            if (status == 409) throw new BusinessException(ErrorCode.PAY_STATE_CONFLICT,
                    exam ? "检查状态暂不允许签到，请先确认缴费已同步或是否已签到。" : "处方状态暂不允许签到，请联系药房核实。");
            if (status != 200) throw unavailable("签到未确认，请稍后重试或到窗口核实。");
            var result = json.readTree(response.body());
            if (result.path("code").asInt() != 200) throw unavailable("服务暂不可用，请刷新核实。");
            return result.path("data");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable("签到已中断，请重新核实。");
        } catch (IOException e) {
            throw unavailable("暂时无法确认签到结果，请稍后重试或到窗口核实。");
        }
    }

    private BusinessException unavailable(String message) {
        return new BusinessException(ErrorCode.DEPENDENCY_UNAVAILABLE, message);
    }
}
