package org.carelink.yu.payment;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.carelink.yu.patient.enums.AccessPurpose;
import org.carelink.yu.patient.service.PatientService;
import org.carelink.yu.system.Role;
import org.carelink.yu.system.RoleMapper;
import org.carelink.yu.system.UserMapper;
import org.carelink.yu.system.UserRole;
import org.carelink.yu.system.UserRoleMapper;
import org.springframework.stereotype.Component;

/**
 * 通过 BASE-02 PatientService.verifyAccess 校验付款权限：账号须启用、对 patientId 存在 ACTIVE 授权关系
 * （本人或有效代办），且不能是接诊医务人员账号。付款用途按患者模块现有 relation 类用途 REGISTRATION 校验。
 */
@Component
@RequiredArgsConstructor
class PatientAccessAdapter implements PatientAccessPort {
    private static final Set<String> STAFF_ROLES = Set.of(
            "DOCTOR", "EXAM_DOCTOR", "PHARMACIST", "NURSE", "HEAD_NURSE", "RESIDENT", "ATTENDING", "CHIEF");

    private final PatientService patients;
    private final UserMapper users;
    private final RoleMapper roles;
    private final UserRoleMapper userRoles;

    @Override
    public boolean canPay(long userId, long patientId) {
        var user = users.selectById(userId);
        if (user == null || !"ENABLED".equals(user.getStatus())) return false;
        if (isStaff(userId)) return false;
        return patients.verifyAccess(userId, patientId, AccessPurpose.REGISTRATION, null, null, null).allowed();
    }

    @Override
    public boolean isSelf(long userId, long patientId) {
        return patients.isSelf(userId, patientId);
    }

    private boolean isStaff(long userId) {
        var codeById = roles.selectList(Wrappers.<Role>lambdaQuery().eq(Role::getStatus, "ENABLED"))
                .stream().collect(Collectors.toMap(Role::getId, Role::getRoleCode));
        List<UserRole> links = userRoles.selectList(Wrappers.<UserRole>lambdaQuery()
                .eq(UserRole::getUserId, userId));
        return links.stream().map(l -> codeById.get(l.getRoleId()))
                .anyMatch(code -> code != null && STAFF_ROLES.contains(code));
    }
}
