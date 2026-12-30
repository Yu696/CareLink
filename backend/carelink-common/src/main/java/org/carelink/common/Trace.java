package org.carelink.common;

import java.util.UUID;

public final class Trace {
    public static final String HEADER = "X-Request-Id";
    private Trace() {}

    public static String accept(String value) {
        return value != null && value.matches("[a-zA-Z0-9._:-]{1,64}")
                ? value : UUID.randomUUID().toString();
    }
}
