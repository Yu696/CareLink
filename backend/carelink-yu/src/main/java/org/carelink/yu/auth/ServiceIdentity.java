package org.carelink.yu.auth;

import java.util.Set;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.springframework.security.core.context.SecurityContextHolder;

public enum ServiceIdentity {
    SHEN(Set.of("EXAM_ORDER", "INPATIENT_SETTLEMENT")),
    LI(Set.of("PRESCRIPTION"));

    private final Set<String> paymentTypes;
    ServiceIdentity(Set<String> types) { this.paymentTypes = types; }

    public static ServiceIdentity current() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof ServiceIdentity id) return id;
        throw new BusinessException(ErrorCode.FORBIDDEN);
    }

    public void requirePayment(String type) {
        if (type == null) throw new BusinessException(ErrorCode.INVALID);
        if (!paymentTypes.contains(type)) throw new BusinessException(ErrorCode.FORBIDDEN);
    }
}
