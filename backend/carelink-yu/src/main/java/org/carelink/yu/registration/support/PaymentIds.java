package org.carelink.yu.registration.support;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicInteger;

/** 业务单号生成器，长度不超过 32。 */
public final class PaymentIds {
    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private PaymentIds() {}

    public static String next(String prefix) {
        String stamp = STAMP.format(LocalDateTime.now(ZoneOffset.UTC));
        int seq = Math.floorMod(SEQ.getAndIncrement(), 10000);
        return prefix + stamp + String.format("%04d", seq);
    }
}
