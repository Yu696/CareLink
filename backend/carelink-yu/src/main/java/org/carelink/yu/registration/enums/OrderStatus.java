package org.carelink.yu.registration.enums;

public enum OrderStatus {
    PENDING_PAYMENT, RESERVED, CHECKED_IN, VISITED, CANCELLED, SUSPENDED_CANCELLED, NO_SHOW;

    public boolean occupiesSlot() {
        return this == PENDING_PAYMENT || this == RESERVED;
    }

    public boolean activeForDuplicateCheck() {
        return this == PENDING_PAYMENT || this == RESERVED || this == CHECKED_IN || this == VISITED;
    }

    public boolean validForVisit() {
        return this == RESERVED || this == CHECKED_IN || this == VISITED;
    }
}
