package org.carelink.yu.medicalstaff;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.PageResult;
import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.system.Role;
import org.carelink.yu.system.RoleMapper;
import org.carelink.yu.system.UserAccount;
import org.carelink.yu.system.UserMapper;
import org.carelink.yu.system.UserRole;
import org.carelink.yu.system.UserRoleMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 护士档案查询与维护。BASE-12/13 组内能力与 NUR-01~05、COM-14~16 共用。 */
@Service
@RequiredArgsConstructor
public class NurseService {
    public static final List<String> NURSE_STATUSES = List.of("ACTIVE", "INACTIVE", "LEFT");
    public static final List<String> NURSE_TYPES = List.of("OUTPATIENT", "INPATIENT", "BOTH");
    public static final List<String> GENDERS = List.of("MALE", "FEMALE", "UNKNOWN");
    public static final String NURSE_ROLE = "NURSE";
    public static final String HEAD_NURSE_ROLE = "HEAD_NURSE";

    private final NurseMapper nurses;
    private final DepartmentMapper departments;
    private final UserMapper users;
    private final RoleMapper roles;
    private final UserRoleMapper userRoles;

    /** NUR-01/02 返回对象；title 为空时不输出。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record NurseView(Long nurseId, Long userId, String nurseName, String employeeNo, Long departmentId,
                            String departmentName, String gender, String nurseType, String title, String status) {}

    /** COM-14/15、BASE-12 返回对象。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record NurseBrief(Long nurseId, Long userId, String employeeNo, String nurseName, Long departmentId,
                             String departmentName, String nurseType, String title, String status) {}

    /** COM-16、BASE-13 返回对象。 */
    public record NurseUserMapping(Long nurseId, Long departmentId, String nurseType, String status) {}

    /** NUR-03/04 入参。账号在 NUR-03 单独传入，NUR-04 禁止改绑。 */
    public record NurseSave(String employeeNo, Long departmentId, String gender, String nurseType, String title) {}

    /** NUR-05 返回对象。 */
    public record NurseStatus(Long nurseId, String status) {}

    /** BASE-12 组内/跨组查询条件。 */
    public record NurseFilter(Long departmentId, String nurseType, String status, String keyword,
                              Integer page, Integer size) {}

    private record NurseRow(Nurse nurse, UserAccount user, Department department) {}

    // ---------------------------------------------------------------- Web

    /** NUR-01：管理员看全部；护士长限定本科室。 */
    public PageResult<NurseView> search(LoginUser actor, Long departmentId, String keyword, String nurseType,
                                        String status, Integer page, Integer size) {
        int p = page == null ? 1 : page;
        int s = size == null ? 20 : size;
        validatePage(p, s);
        validateFilter(nurseType, status);
        boolean admin = actor.hasRole("ADMIN");
        Long scopedDepartment = null;
        if (!admin) {
            if (!actor.hasRole(HEAD_NURSE_ROLE) || !actor.hasRole(NURSE_ROLE))
                throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
            var me = nurses.selectOne(Wrappers.<Nurse>lambdaQuery().eq(Nurse::getUserId, actor.userId()));
            if (me == null) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
            scopedDepartment = me.getDepartmentId();
            if (departmentId != null && !departmentId.equals(scopedDepartment))
                return new PageResult<>(List.of(), p, s, 0);
            departmentId = scopedDepartment;
        }
        return slice(filterRows(departmentId, keyword, nurseType, status).stream().map(NurseService::view).toList(),
                p, s);
    }

    /** NUR-02：管理员、本人或同科室护士长可读。 */
    public NurseView get(LoginUser actor, long nurseId) {
        var row = findRow(nurseId);
        boolean admin = actor.hasRole("ADMIN");
        boolean self = Objects.equals(row.nurse().getUserId(), actor.userId());
        boolean headSameDepartment = false;
        if (!admin && !self && actor.hasRole(HEAD_NURSE_ROLE) && actor.hasRole(NURSE_ROLE)) {
            var me = nurses.selectOne(Wrappers.<Nurse>lambdaQuery().eq(Nurse::getUserId, actor.userId()));
            headSameDepartment = me != null
                    && Objects.equals(me.getDepartmentId(), row.nurse().getDepartmentId());
        }
        if (!admin && !self && !headSameDepartment) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        return view(row);
    }

    // ----------------------------------------------------------- 维护

    /** NUR-03：为具备 NURSE 角色的启用账号建档，初始 ACTIVE。 */
    @Transactional
    public NurseView create(Long userId, NurseSave save) {
        if (userId == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        var input = normalize(save);
        var user = users.selectById(userId);
        if (user == null || !"ENABLED".equals(user.getStatus()) || !enabledRoles(userId).contains(NURSE_ROLE))
            throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE);
        requireDepartment(input.departmentId());
        if (nurses.selectCount(Wrappers.<Nurse>lambdaQuery().eq(Nurse::getUserId, userId)) > 0)
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        ensureEmployeeNoAvailable(input.employeeNo(), null);
        var row = new Nurse();
        row.setUserId(userId);
        apply(input, row);
        row.setStatus("ACTIVE");
        try {
            nurses.insert(row);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        }
        return view(findRow(row.getId()));
    }

    /** NUR-04：更新护士档案，禁止改绑账号。 */
    @Transactional
    public NurseView update(long nurseId, NurseSave save) {
        var input = normalize(save);
        var row = nurseEntity(nurseId);
        requireDepartment(input.departmentId());
        ensureEmployeeNoAvailable(input.employeeNo(), nurseId);
        apply(input, row);
        try {
            nurses.updateById(row);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        }
        return view(findRow(nurseId));
    }

    /** NUR-05：修改护士状态，重复设置幂等。 */
    @Transactional
    public NurseStatus updateStatus(long nurseId, String status) {
        if (status == null || !NURSE_STATUSES.contains(status))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        var row = nurseEntity(nurseId);
        if (!status.equals(row.getStatus())) {
            row.setStatus(status);
            nurses.updateById(row);
        }
        return new NurseStatus(row.getId(), status);
    }

    // ------------------------------------------------------- 跨组 / BASE

    /** BASE-12、COM-15：分页查询护士摘要；护士类型筛选 INPATIENT / OUTPATIENT 时包含 BOTH。 */
    public PageResult<NurseBrief> searchBrief(NurseFilter filter) {
        var query = filter == null ? new NurseFilter(null, null, null, null, null, null) : filter;
        int p = query.page() == null ? 1 : query.page();
        int s = query.size() == null ? 20 : query.size();
        validatePage(p, s);
        validateFilter(query.nurseType(), query.status());
        return slice(filterRows(query.departmentId(), query.keyword(), query.nurseType(), query.status())
                .stream().map(NurseService::brief).toList(), p, s);
    }

    /** BASE-12 别名：组内按同一过滤器查询。 */
    public PageResult<NurseBrief> search(NurseFilter filter) {
        return searchBrief(filter);
    }

    /** BASE-12、COM-14：按 nurseId 返回护士摘要。 */
    public NurseBrief getBrief(long nurseId) {
        return brief(findRow(nurseId));
    }

    /** BASE-13、COM-16：按账号映射护士档案，不存在返回 404。 */
    public NurseUserMapping getByUserId(long userId) {
        var row = nurses.selectOne(Wrappers.<Nurse>lambdaQuery().eq(Nurse::getUserId, userId));
        if (row == null) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        return new NurseUserMapping(row.getId(), row.getDepartmentId(), row.getNurseType(), row.getStatus());
    }

    // ------------------------------------------------------------- internals

    private static void validatePage(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new BusinessException(ErrorCode.COMMON_INVALID);
    }

    private static void validateFilter(String nurseType, String status) {
        if (nurseType != null && !NURSE_TYPES.contains(nurseType))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        if (status != null && !NURSE_STATUSES.contains(status))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
    }

    private List<NurseRow> allRows() {
        var all = nurses.selectList(null);
        if (all.isEmpty()) return List.of();
        Map<Long, Department> deptById = departments.selectList(null).stream()
                .collect(Collectors.toMap(Department::getId, Function.identity()));
        Set<Long> userIds = all.stream().map(Nurse::getUserId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, UserAccount> userById = userIds.isEmpty() ? Map.of()
                : users.selectBatchIds(userIds).stream()
                        .collect(Collectors.toMap(UserAccount::getId, Function.identity()));
        return all.stream()
                .sorted(Comparator.comparing(Nurse::getId))
                .map(n -> new NurseRow(n, userById.get(n.getUserId()), deptById.get(n.getDepartmentId())))
                .toList();
    }

    private List<NurseRow> filterRows(Long departmentId, String keyword, String nurseType, String status) {
        String kw = keyword == null || keyword.isBlank() ? null : keyword.strip().toLowerCase(Locale.ROOT);
        List<NurseRow> result = new ArrayList<>();
        for (var row : allRows()) {
            Nurse n = row.nurse();
            if (departmentId != null && !departmentId.equals(n.getDepartmentId())) continue;
            if (status != null && !status.equals(n.getStatus())) continue;
            if (nurseType != null && !nurseType.equals(n.getNurseType())
                    && !"BOTH".equals(n.getNurseType())) continue;
            if (kw != null && !(contains(n.getEmployeeNo(), kw) || contains(n.getTitle(), kw)
                    || (row.user() != null && contains(row.user().getRealName(), kw)))) continue;
            result.add(row);
        }
        return result;
    }

    private static boolean contains(String value, String lowerKeyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    private NurseRow findRow(long nurseId) {
        return allRows().stream().filter(r -> r.nurse().getId() == nurseId).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.COMMON_NOT_FOUND));
    }

    private Nurse nurseEntity(long nurseId) {
        var row = nurses.selectById(nurseId);
        if (row == null) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        return row;
    }

    private void requireDepartment(long departmentId) {
        var department = departments.selectById(departmentId);
        if (department == null || !DepartmentService.ENABLED.equals(department.getStatus()))
            throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE);
    }

    private void ensureEmployeeNoAvailable(String employeeNo, Long selfId) {
        var existing = nurses.selectOne(Wrappers.<Nurse>lambdaQuery().eq(Nurse::getEmployeeNo, employeeNo));
        if (existing != null && !existing.getId().equals(selfId))
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
    }

    private Set<String> enabledRoles(long userId) {
        Map<Long, String> codeById = roles.selectList(Wrappers.<Role>lambdaQuery()
                        .eq(Role::getStatus, "ENABLED")).stream()
                .collect(Collectors.toMap(Role::getId, Role::getRoleCode));
        Set<String> result = new HashSet<>();
        for (UserRole link : userRoles.selectList(Wrappers.<UserRole>lambdaQuery()
                .eq(UserRole::getUserId, userId))) {
            String code = codeById.get(link.getRoleId());
            if (code != null) result.add(code);
        }
        return result;
    }

    private record NormalizedNurse(String employeeNo, Long departmentId, String gender, String nurseType,
                                   String title) {}

    private static NormalizedNurse normalize(NurseSave save) {
        if (save == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        String employeeNo = save.employeeNo() == null ? "" : save.employeeNo().strip();
        if (employeeNo.isEmpty() || employeeNo.length() > 32)
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        if (save.departmentId() == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        if (save.gender() == null || !GENDERS.contains(save.gender()))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        if (save.nurseType() == null || !NURSE_TYPES.contains(save.nurseType()))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        String title = save.title() == null ? null : save.title().strip();
        if (title != null && title.isEmpty()) title = null;
        if (title != null && title.length() > 50) throw new BusinessException(ErrorCode.COMMON_INVALID);
        return new NormalizedNurse(employeeNo, save.departmentId(), save.gender(), save.nurseType(), title);
    }

    private static void apply(NormalizedNurse input, Nurse row) {
        row.setEmployeeNo(input.employeeNo());
        row.setDepartmentId(input.departmentId());
        row.setGender(input.gender());
        row.setNurseType(input.nurseType());
        row.setTitle(input.title());
    }

    private static NurseView view(NurseRow row) {
        Nurse n = row.nurse();
        return new NurseView(n.getId(), n.getUserId(), row.user() == null ? null : row.user().getRealName(),
                n.getEmployeeNo(), n.getDepartmentId(),
                row.department() == null ? null : row.department().getDepartmentName(),
                n.getGender(), n.getNurseType(), n.getTitle(), n.getStatus());
    }

    private static NurseBrief brief(NurseRow row) {
        Nurse n = row.nurse();
        return new NurseBrief(n.getId(), n.getUserId(), n.getEmployeeNo(),
                row.user() == null ? null : row.user().getRealName(), n.getDepartmentId(),
                row.department() == null ? null : row.department().getDepartmentName(),
                n.getNurseType(), n.getTitle(), n.getStatus());
    }

    private static <T> PageResult<T> slice(List<T> all, int page, int size) {
        int from = Math.min((page - 1) * size, all.size());
        int to = Math.min(from + size, all.size());
        return new PageResult<>(all.subList(from, to), page, size, all.size());
    }
}
