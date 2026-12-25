package org.carelink.yu.patient.enums;

public enum RelationType {
    SELF, PARENT, CHILD, SPOUSE, OTHER;

    public static boolean valid(String value) {
        if (value == null) return false;
        for (var item : values()) if (item.name().equals(value)) return true;
        return false;
    }
}
