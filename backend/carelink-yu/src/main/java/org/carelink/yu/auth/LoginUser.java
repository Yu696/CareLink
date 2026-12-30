package org.carelink.yu.auth;

import java.util.List;

public record LoginUser(Long userId, String username, List<String> roles, String sessionId) {
    public LoginUser {
        roles = List.copyOf(roles);
    }
    public boolean hasRole(String role) { return roles.contains(role); }
}
