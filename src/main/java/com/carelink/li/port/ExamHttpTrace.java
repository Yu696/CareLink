package com.carelink.li.port;

import com.carelink.li.common.Trace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;

import java.io.IOException;

/** 只记录接口编号和传输结果，避免输出患者路径、参数、凭据和上游正文。 */
final class ExamHttpTrace implements ClientHttpRequestInterceptor {
    private static final Logger log = LoggerFactory.getLogger(ExamHttpTrace.class);

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body,
                                        ClientHttpRequestExecution execution) throws IOException {
        String trace = Trace.accept(Trace.current());
        request.getHeaders().set(Trace.HEADER, trace);
        String endpoint = endpoint(request.getURI().getPath());
        try {
            var response = execution.execute(request, body);
            var status = response.getStatusCode();
            if (!status.is2xxSuccessful()) {
                log.warn("Exam dependency={} traceId={} httpStatus={}", endpoint, trace, status.value());
            }
            return response;
        } catch (IOException failure) {
            log.warn("Exam dependency={} traceId={} transport={}", endpoint, trace,
                    failure.getClass().getSimpleName());
            throw failure;
        }
    }

    static String endpoint(String path) {
        if (path.contains("/internal/v1/auth/")) return "AUTH-SSO";
        if (path.endsWith("/doctors/search")) return "COM-08";
        if (path.contains("/doctors/by-user/")) return "COM-09";
        if (path.contains("/doctors/")) return "COM-07";
        if (path.endsWith("/files")) return "COM-12";
        if (path.contains("/files/")) return "COM-11";
        if (path.endsWith("/execution")) return "SH-EXAM-05";
        if (path.endsWith("/check-in")) return "SH-CHK-02";
        if (path.endsWith("/allergies")) return "SH-EMR-01";
        if (path.endsWith("/emr-summary")) return "SH-EMR-02";
        if (path.endsWith("/emr-history")) return "SH-EMR-03";
        if (path.endsWith("/ai/structured")) return "AI-002";
        return "UNKNOWN";
    }
}
