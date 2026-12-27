package com.carelink.li.port;

import com.carelink.li.common.Trace;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.*;

class ExamHttpTraceTest {
    @Test
    void forwardsOnlyOneTraceId() throws Exception {
        var request = new MockClientHttpRequest(HttpMethod.GET, URI.create("http://localhost/internal/v1/doctors/31"));
        request.getHeaders().add(Trace.HEADER,"old");
        try (var ignored = MDC.putCloseable(Trace.MDC_KEY,"review-123")) {
            new ExamHttpTrace().intercept(request,new byte[0],(r,b) -> {
                assertEquals(java.util.List.of("review-123"),r.getHeaders().get(Trace.HEADER));
                return new MockClientHttpResponse(new byte[0], HttpStatus.NOT_FOUND);
            });
        }
    }

    @Test
    void endpointLabelsDoNotIncludeIdentifiers() {
        assertEquals("COM-09",ExamHttpTrace.endpoint("/internal/v1/doctors/by-user/123"));
        assertEquals("SH-EMR-01",ExamHttpTrace.endpoint("/internal/shen/v1/patients/88/allergies"));
        assertEquals("UNKNOWN",ExamHttpTrace.endpoint("/unregistered/123"));
    }
}
