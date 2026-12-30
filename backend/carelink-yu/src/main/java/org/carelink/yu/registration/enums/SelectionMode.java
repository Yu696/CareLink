package org.carelink.yu.registration.enums;

public enum SelectionMode {
    DEPARTMENT, DOCTOR;

    public static boolean valid(String value) {
        if (value == null) return false;
        for (var item : values()) if (item.name().equals(value)) return true;
        return false;
    }
}
