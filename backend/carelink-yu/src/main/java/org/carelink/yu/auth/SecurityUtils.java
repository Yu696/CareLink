package org.carelink.yu.auth;

import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.springframework.security.core.context.SecurityContextHolder;

/** BASE-01. Only trusted, revalidated accounts reach this context. */
public final class SecurityUtils {
    private SecurityUtils() {}

    public static LoginUser currentUser() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof LoginUser user) {
            return user;
        }
        throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }

    public static Long userId() { return currentUser().userId(); }

    public static void requireRole(String role) {
        if (!currentUser().hasRole(role)) throw new BusinessException(ErrorCode.FORBIDDEN);
    }
}
