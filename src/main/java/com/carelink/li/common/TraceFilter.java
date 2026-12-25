package com.carelink.li.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 为每个请求建立 traceId，写入响应头 X-Request-Id 与日志 MDC，响应体里的 traceId 取自同一值。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = Trace.accept(request.getHeader(Trace.HEADER));
        response.setHeader(Trace.HEADER, traceId);
        try (MDC.MDCCloseable ignored = MDC.putCloseable(Trace.MDC_KEY, traceId)) {
            chain.doFilter(request, response);
        }
    }
}
