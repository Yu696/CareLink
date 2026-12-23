package org.carelink.yu.payment;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.carelink.yu.system.Role;
import org.carelink.yu.system.RoleMapper;
import org.carelink.yu.system.UserRole;
import org.carelink.yu.system.UserRoleMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * BASE-02 交付前的临时实现：只读 patient / user_patient_relation / 角色表，校验有效授权且非医务人员账号。
 * 不写患者模块数据；患者模块提供 PatientService.verifyAccess 后改为调用它。
 */
@Component
@RequiredArgsConstructor
class JdbcPatientAccessPort implements PatientAccessPort {
    private static final Set<String> STAFF_ROLES = Set.of(
            "DOCTOR", "EXAM_DOCTOR", "PHARMACIST", "NURSE", "HEAD_NURSE", "RESIDENT", "ATTENDING", "CHIEF");

    private final JdbcTemplate jdbc;
    private final RoleMapper roles;
    private final UserRoleMapper userRoles;

    @Override
    public boolean canPay(long userId, long patientId) {
        if (isStaff(userId)) return false;
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM user_patient_relation r
                JOIN patient p ON p.id = r.patient_id
                JOIN sys_user u ON u.id = r.user_id
                WHERE r.user_id = ? AND r.patient_id = ? AND r.status = 'ACTIVE'
                  AND p.status = 'ENABLED' AND p.deleted = 0
                  AND u.status = 'ENABLED' AND u.deleted = 0
                """, Integer.class, userId, patientId);
        return count != null && count > 0;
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
