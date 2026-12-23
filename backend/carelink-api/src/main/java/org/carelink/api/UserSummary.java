package org.carelink.api;

/** COM-01 仅供职工显示，不能据此判断业务权限。 */
public record UserSummary(String userId, String realName, String status) {}
