package com.carelink.li.common;

import org.slf4j.MDC;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 链路追踪号。沿用余组约定：请求头 X-Request-Id，MDC key=traceId。
 */
public final class Trace {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "traceId";
    private static final Pattern ACCEPTABLE = Pattern.compile("[a-zA-Z0-9._:-]{1,64}");

    private Trace() {
    }

    /** 调用方传入的追踪号合法则沿用，否则生成新的 UUID。 */
    public static String accept(String value) {
        return value != null && ACCEPTABLE.matcher(value).matches() ? value : UUID.randomUUID().toString();
    }

    public static String current() {
        String traceId = MDC.get(MDC_KEY);
        return traceId == null ? UUID.randomUUID().toString() : traceId;
    }
}
