package com.carelink.li.config;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SiteBoundaryInterceptorTest {

    private final SiteBoundaryInterceptor interceptor = new SiteBoundaryInterceptor(8081, 8082);

    @Test
    void pharmacyRootRedirectsToPharmacySite() throws Exception {
        MockHttpServletRequest request = request("GET", "/", 8081);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, new Object()));
        assertEquals("/pharmacy/index.html?v=20261230b", response.getRedirectedUrl());
    }

    @Test
    void examRootRedirectsToExamSite() throws Exception {
        MockHttpServletRequest request = request("GET", "/", 8082);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, new Object()));
        assertEquals("/exam/index.html?v=20261230b", response.getRedirectedUrl());
    }

    @Test
    void pharmacyPortAllowsPharmacyPagesApisAndSharedResources() throws Exception {
        for (String path : new String[] {
                "/pharmacy/index.html", "/pharmacy/drugs.html",
                "/api/li/v1/pharmacy-queue", "/api/li/v1/pharmacy-reviews/ai",
                "/internal/li/v1/drugs", "/internal/li/v1/drugs/stock-check",
                "/health", "/li/assets/ui.js"}) {
            MockHttpServletRequest request = request("GET", path, 8081);
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertTrue(interceptor.preHandle(request, response, new Object()), path);
            assertEquals(200, response.getStatus(), path);
        }
    }

    @Test
    void pharmacyPortBlocksExamPagesAndExamApis() throws Exception {
        for (String path : new String[] {
                "/exam/index.html", "/equipment/index.html",
                "/api/li/v1/exam-station/equipment", "/api/li/v1/exam-queue/call",
                "/api/li/v1/exam-results", "/api/li/v1/exam-queue/assign",
                "/api/li/v1/admin/medical-equipments", "/api/li/v1/medical-equipments/11"}) {
            MockHttpServletRequest request = request("GET", path, 8081);
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertFalse(interceptor.preHandle(request, response, new Object()), path);
            assertEquals(HttpServletResponse.SC_NOT_FOUND, response.getStatus(), path);
        }
    }

    @Test
    void examPortAllowsExamPagesApisAndSharedResources() throws Exception {
        for (String path : new String[] {
                "/exam/index.html", "/equipment/index.html",
                "/api/li/v1/exam-station/equipment", "/api/li/v1/exam-queue/call",
                "/api/li/v1/exam-results", "/api/li/v1/admin/medical-equipments",
                "/api/li/v1/medical-equipments/11",
                "/internal/li/v1/exam-executions", "/internal/li/v1/exam-reports",
                "/internal/li/v1/medical-technologies",
                "/health", "/li/assets/ui.css"}) {
            MockHttpServletRequest request = request("GET", path, 8082);
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertTrue(interceptor.preHandle(request, response, new Object()), path);
            assertEquals(200, response.getStatus(), path);
        }
    }

    @Test
    void examPortBlocksPharmacyPagesAndPharmacyApis() throws Exception {
        for (String path : new String[] {
                "/pharmacy/index.html", "/pharmacy/drugs.html",
                "/api/li/v1/pharmacy-queue", "/api/li/v1/pharmacy-queue/call",
                "/api/li/v1/pharmacy-reviews/ai", "/api/li/v1/pharmacy-payments",
                "/api/li/v1/pharmacy-dispenses"}) {
            MockHttpServletRequest request = request("GET", path, 8082);
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertFalse(interceptor.preHandle(request, response, new Object()), path);
            assertEquals(HttpServletResponse.SC_NOT_FOUND, response.getStatus(), path);
        }
    }

    @Test
    void mutatingRootRequestIsNotRedirected() throws Exception {
        MockHttpServletRequest request = request("POST", "/", 8081);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(request, response, new Object()));
        assertNull(response.getRedirectedUrl());
    }

    @Test
    void crossGroupInternalRoutesAreReachableOnBothPorts() throws Exception {
        for (int port : new int[]{8081, 8082}) {
            for (String path : new String[] {
                    "/internal/li/v1/drugs", "/internal/li/v1/drugs/stock-check",
                    "/internal/li/v1/medical-technologies", "/internal/li/v1/exam-executions",
                    "/internal/li/v1/exam-reports", "/internal/li/v1/lis-results",
                    "/internal/li/v1/medical-equipments", "/internal/li/v1/exam-orders/7001/diagnosis-advice"}) {
                MockHttpServletRequest request = request("GET", path, port);
                MockHttpServletResponse response = new MockHttpServletResponse();
                assertTrue(interceptor.preHandle(request, response, new Object()), port + " " + path);
                assertEquals(200, response.getStatus(), port + " " + path);
            }
        }
    }

    @Test
    void unrelatedPortIsNotClassifiedAsEitherSite() throws Exception {
        MockHttpServletRequest request = request("GET", "/", 18080);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(request, response, new Object()));
        assertNull(response.getRedirectedUrl());
        assertEquals(200, response.getStatus());
    }

    private static MockHttpServletRequest request(String method, String path, int localPort) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setLocalPort(localPort);
        return request;
    }
}
