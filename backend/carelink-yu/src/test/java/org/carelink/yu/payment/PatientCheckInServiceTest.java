package org.carelink.yu.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;
import org.carelink.common.BusinessException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PatientCheckInServiceTest {
    @Test
    void prescriptionBeforeBillingRequiresMatchingConfirmedVisit() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var requests = new ConcurrentLinkedQueue<String>();
        var state = new AtomicReference<>("CONFIRMED");
        server.createContext("/api/inpatient/v1/", exchange -> {
            boolean post = exchange.getRequestMethod().equals("POST");
            requests.add(exchange.getRequestMethod()+" "+exchange.getRequestURI()+" "+exchange.getRequestHeaders().getFirst("Authorization"));
            String body = post ? """
                    {"code":200,"data":{"prescriptionNo":"RX-3","patientId":"5","registrationId":"7","checkInStatus":"CHECKED_IN","checkedInAt":"2026-12-29T01:00:00Z"}}
                    """ : """
                    {"code":200,"data":[{"prescriptionNo":"RX-3","patientId":"5","registrationId":"7","pharmacyStatus":"%s","totalAmount":23.50}]}
                    """.formatted(state.get());
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        try {
            var service = new PatientCheckInService(new ObjectMapper(), "http://127.0.0.1:"+server.getAddress().getPort());
            assertEquals("CHECKED_IN", service.checkInRx(7L,5L,"RX-3","Bearer demo").checkInStatus());
            assertEquals("GET /api/inpatient/v1/outpatient-visits/7/prescriptions Bearer demo", requests.remove());
            assertEquals("POST /api/inpatient/v1/prescriptions/RX-3/check-in Bearer demo", requests.remove());
            assertThrows(BusinessException.class, () -> service.checkInRx(7L,5L,"RX-4","Bearer demo"));
            assertThrows(BusinessException.class, () -> service.checkInRx(8L,5L,"RX-3","Bearer demo"));
            assertThrows(BusinessException.class, () -> service.checkInRx(7L,6L,"RX-3","Bearer demo"));
            state.set("REVIEWED");
            assertThrows(BusinessException.class, () -> service.checkInRx(7L,5L,"RX-3","Bearer demo"));
            assertTrue(requests.stream().allMatch(x -> x.startsWith("GET ")));
        } finally { server.stop(0); }
    }

    @Test
    void forwardsPatientAndStableKeyAndValidatesReceipts() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var requests = new ConcurrentLinkedQueue<String>();
        var payload = new AtomicReference<>("""
                {"code":200,"data":{"examRequestId":"501","payStatus":"PAID","checkInStatus":"CHECKED_IN",
                  "checkedInAt":"2026-12-29T09:00:00+08:00"}}
                """);
        server.createContext("/", exchange -> {
            var headers = exchange.getRequestHeaders();
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + headers.getFirst("Authorization") + " " + headers.getFirst("Idempotency-Key"));
            byte[] bytes = payload.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        try {
            var service = new PatientCheckInService(new ObjectMapper(), "http://127.0.0.1:" + server.getAddress().getPort());
            var order = new PaymentOrder();
            order.setId(42L);
            order.setPatientId(2001L);
            order.setBizType("EXAM_ORDER");
            var receipt = service.submit(order, 501L, "Bearer test");
            assertEquals(Instant.parse("2026-12-29T01:00:00Z"), receipt.checkedInAt());
            assertEquals(receipt, service.submit(order, 501L, "Bearer test"));
            String first = requests.remove();
            assertEquals("POST /api/inpatient/v1/exam-requests/501/check-in Bearer test yu-checkin-42-501", first);
            assertEquals(first, requests.remove());
            assertThrows(BusinessException.class, () -> service.submit(order, 502L, "Bearer test"));
            requests.remove();
            order.setBizType("PRESCRIPTION");
            order.setBizOrderNo("RX-01");
            payload.set("""
                    {"code":200,"data":{"patientId":"2001","prescriptionNo":"RX-01",
                      "checkInStatus":"CHECKED_IN","checkedInAt":"2026-12-29T01:00:00Z"}}
                    """);
            assertEquals(receipt, service.submit(order, null, "Bearer test"));
            assertEquals("POST /api/inpatient/v1/prescriptions/RX-01/check-in Bearer test yu-checkin-42-rx", requests.remove());
            order.setPatientId(2002L);
            assertThrows(BusinessException.class, () -> service.submit(order, null, "Bearer test"));
            payload.set("not json");
            assertThrows(BusinessException.class, () -> service.submit(order, null, "Bearer test"));
        } finally {
            server.stop(0);
        }
    }
}
