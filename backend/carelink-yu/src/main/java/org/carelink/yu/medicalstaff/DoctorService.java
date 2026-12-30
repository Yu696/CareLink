package org.carelink.yu.medicalstaff;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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

/**
 * 医生 / 执业关系查询。BASE-05~07 组内能力与 DOC-01/02/07、COM-07~09 共用。
 *
 * <p>有效关系：doctor_department.status=ENABLED 且科室存在、未删除、已启用。
 * 门诊资格：账号已启用且有有效 DOCTOR 角色、档案 ACTIVE、该有效关系的 outpatientEnabled=true。
 */
@Service
@RequiredArgsConstructor
public class DoctorService {
    public static final String ACTIVE = "ACTIVE";
    public static final List<String> DOCTOR_STATUSES = List.of("ACTIVE", "INACTIVE", "LEFT");
    public static final List<String> GENDERS = List.of("MALE", "FEMALE", "UNKNOWN");
    public static final List<String> STAFF_ROLES = List.of("DOCTOR", "EXAM_DOCTOR", "PHARMACIST");
    public static final String DOCTOR_ROLE = "DOCTOR";

    private final DoctorMapper doctors;
    private final DoctorDepartmentMapper affiliations;
    private final DepartmentMapper departments;
    private final UserMapper users;
    private final RoleMapper roles;
    private final UserRoleMapper userRoles;

    /** 医生在科室中的展示项。 */
    public record DepartmentRef(Long departmentId, String departmentName, Boolean isPrimary,
                                Boolean outpatientEnabled) {}

    /** DOC-01/02/07 返回对象；userId、employeeNo、gender 仅管理员与本人可见，其余 null 字段不输出。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DoctorView(Long doctorId, String doctorName, Long avatar, String title, String specialty,
                             List<String> specialtyTags, String introduction, String status,
                             List<DepartmentRef> departments, Long userId, String employeeNo, String gender) {}

    /** COM-07/08、BASE-05/06 返回对象。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DoctorBrief(Long doctorId, String doctorName, String title, String specialty,
                              List<String> specialtyTags, String status, List<DepartmentRef> departments) {}

    /** COM-09、BASE-07 返回对象。 */
    public record DoctorUserMapping(Long doctorId, String status) {}

    /** COM-08 查询条件；数组为空视为不按该项过滤。 */
    public record DoctorFilter(List<Long> doctorIds, List<Long> departmentIds, Boolean enabled, String roleCode,
                               Boolean outpatientOnly, Integer page, Integer size) {}

    /** DOC-03/04 医生资料字段。 */
    public record DoctorSave(String employeeNo, String gender, String title, String specialty,
                             List<String> specialtyTags, String introduction) {}

    /** DOC-03/06 执业关系与门诊开关。 */
    public record AffiliationInput(List<Long> departmentIds, Long primaryDepartmentId,
                                   List<Long> outpatientDepartmentIds) {}

    /** DOC-05 返回对象。 */
    public record DoctorStatus(Long doctorId, String status) {}

    /** DOC-06 返回对象。 */
    public record DoctorDepartments(Long doctorId, List<DepartmentRef> departments) {}

    private record NormalizedDoctor(String employeeNo, String gender, String title, String specialty,
                                    List<String> specialtyTags, String introduction) {}

    private record AffiliationPlan(Set<Long> departmentIds, Long primaryId, Set<Long> outpatientIds,
                                   boolean outpatientProvided) {}

    private record Affiliation(DoctorDepartment link, Department department) {}

    private record DoctorRow(Doctor doctor, UserAccount user, Set<String> roleCodes,
                             List<Affiliation> relations) {}

    // ---------------------------------------------------------------- Web

    /** DOC-01：管理员可按全部条件筛选；其他账号强制只看到具备门诊资格的医生与科室。 */
    public PageResult<DoctorView> search(LoginUser actor, Long departmentId, String keyword, String status,
                                         String roleCode, Boolean outpatientOnly, Integer page, Integer size) {
        int p = page == null ? 1 : page;
        int s = size == null ? 20 : size;
        validatePage(p, s);
        if (status != null && !DOCTOR_STATUSES.contains(status))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        validateRoleCode(roleCode);
        boolean admin = actor.hasRole("ADMIN");
        String wantedStatus = admin ? status : ACTIVE;
        String wantedRole = admin ? roleCode : null;
        boolean wantedOutpatient = admin ? Boolean.TRUE.equals(outpatientOnly) : true;
        boolean relationFiltered = departmentId != null || wantedRole != null || wantedOutpatient;

        List<DoctorView> matched = new ArrayList<>();
        for (var row : loadDirectory()) {
            if (wantedStatus != null && !wantedStatus.equals(row.doctor().getStatus())) continue;
            if (!matchesKeyword(row, keyword)) continue;
            var visible = visibleRelations(row, departmentId, wantedRole, wantedOutpatient);
            if (relationFiltered && visible.isEmpty()) continue;
            matched.add(toView(row, visible, admin));
        }
        matched.sort(Comparator.comparing(DoctorView::doctorId));
        return slice(matched, p, s);
    }

    /** DOC-02：管理员看全部；其他账号只能看具备门诊资格的医生，且只返回其有门诊资格的科室。 */
    public DoctorView get(LoginUser actor, long doctorId) {
        boolean admin = actor.hasRole("ADMIN");
        var row = findRow(doctorId);
        var visible = visibleRelations(row, null, null, !admin);
        if (!admin && visible.isEmpty()) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        return toView(row, visible, admin);
    }

    /** DOC-07：当前登录账号对应的医生档案，含管理字段。 */
    public DoctorView me(LoginUser actor) {
        if (actor.roles().stream().noneMatch(STAFF_ROLES::contains))
            throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        var row = loadDirectory().stream()
                .filter(r -> Objects.equals(r.doctor().getUserId(), actor.userId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.COMMON_NOT_FOUND));
        return toView(row, row.relations(), true);
    }

    // ------------------------------------------------------------- 跨组 / BASE

    /** BASE-05、COM-08：按条件分页查询医生摘要，按医生去重。 */
    public PageResult<DoctorBrief> searchBrief(DoctorFilter filter) {
        var query = filter == null ? new DoctorFilter(null, null, null, null, null, null, null) : filter;
        int p = query.page() == null ? 1 : query.page();
        int s = query.size() == null ? 20 : query.size();
        validatePage(p, s);
        validateRoleCode(query.roleCode());
        Set<Long> doctorIds = query.doctorIds() == null || query.doctorIds().isEmpty()
                ? null : new HashSet<>(query.doctorIds());
        Set<Long> departmentIds = query.departmentIds() == null || query.departmentIds().isEmpty()
                ? null : new HashSet<>(query.departmentIds());
        boolean outpatientOnly = Boolean.TRUE.equals(query.outpatientOnly());
        boolean relationFiltered = departmentIds != null || outpatientOnly || query.roleCode() != null;

        List<DoctorBrief> matched = new ArrayList<>();
        for (var row : loadDirectory()) {
            if (doctorIds != null && !doctorIds.contains(row.doctor().getId())) continue;
            if (query.enabled() != null && query.enabled() != accountActive(row)) continue;
            var visible = filterAffiliations(row, departmentIds, query.roleCode(), outpatientOnly);
            if (relationFiltered && visible.isEmpty()) continue;
            matched.add(toBrief(row, visible));
        }
        matched.sort(Comparator.comparing(DoctorBrief::doctorId));
        return slice(matched, p, s);
    }

    /** BASE-05 别名：组内按同一过滤器查询。 */
    public PageResult<DoctorBrief> search(DoctorFilter filter) {
        return searchBrief(filter);
    }

    /** COM-07：按角色、科室、门诊资格复核单个医生；不匹配返回 404。 */
    public DoctorBrief getBrief(long doctorId, Long departmentId, String roleCode, Boolean outpatientOnly) {
        validateRoleCode(roleCode);
        boolean onlyOutpatient = Boolean.TRUE.equals(outpatientOnly);
        boolean filtered = departmentId != null || roleCode != null || onlyOutpatient;
        var row = findRow(doctorId);
        Set<Long> departmentIds = departmentId == null ? null : Set.of(departmentId);
        var visible = filterAffiliations(row, departmentIds, roleCode, onlyOutpatient);
        if (filtered && visible.isEmpty()) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        return toBrief(row, visible);
    }

    /** BASE-06：复核医生在指定科室的门诊资格，不通过则拒绝。 */
    public DoctorBrief getInDepartment(long doctorId, long departmentId) {
        return getBrief(doctorId, departmentId, null, true);
    }

    /** COM-09、BASE-07 / BASE-13 风格账号映射：按账号取医生档案，不存在返回 404。 */
    public DoctorUserMapping getByUserId(long userId) {
        var row = doctors.selectOne(Wrappers.<Doctor>lambdaQuery().eq(Doctor::getUserId, userId));
        if (row == null) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        return new DoctorUserMapping(row.getId(), row.getStatus());
    }

    // ------------------------------------------------------------- 管理员维护

    /** DOC-03：为已有职工账号建立医生档案和执业关系。 */
    @Transactional
    public DoctorView create(Long userId, DoctorSave save, AffiliationInput affiliation) {
        if (userId == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        var input = normalize(save);
        var plan = validateAffiliation(affiliation);
        var user = users.selectById(userId);
        if (user == null) throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE);
        var codes = enabledRoles(userId);
        if (codes.stream().noneMatch(STAFF_ROLES::contains))
            throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE);
        if (!plan.outpatientIds().isEmpty() && !codes.contains(DOCTOR_ROLE))
            throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE);
        if (doctors.selectCount(Wrappers.<Doctor>lambdaQuery().eq(Doctor::getUserId, userId)) > 0)
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        ensureEmployeeNoAvailable(input.employeeNo(), null);

        var row = new Doctor();
        row.setUserId(userId);
        apply(input, row);
        row.setStatus(ACTIVE);
        try {
            doctors.insert(row);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        }
        for (Long departmentId : plan.departmentIds()) {
            var link = new DoctorDepartment();
            link.setDoctorId(row.getId());
            link.setDepartmentId(departmentId);
            link.setIsPrimary(departmentId.equals(plan.primaryId()));
            link.setOutpatientEnabled(plan.outpatientIds().contains(departmentId));
            link.setStatus(DepartmentService.ENABLED);
            affiliations.insert(link);
        }
        return adminView(row.getId());
    }

    /** DOC-04：更新医生资料（工号唯一），不改账号、状态和执业关系。 */
    @Transactional
    public DoctorView updateProfile(long doctorId, DoctorSave save) {
        var input = normalize(save);
        var row = doctorEntity(doctorId);
        ensureEmployeeNoAvailable(input.employeeNo(), doctorId);
        apply(input, row);
        try {
            doctors.updateById(row);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        }
        return adminView(doctorId);
    }

    /** DOC-05：修改档案状态，重复设置幂等。 */
    @Transactional
    public DoctorStatus updateStatus(long doctorId, String status) {
        if (status == null || !DOCTOR_STATUSES.contains(status))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        var row = doctorEntity(doctorId);
        if (!status.equals(row.getStatus())) {
            row.setStatus(status);
            doctors.updateById(row);
        }
        return new DoctorStatus(row.getId(), status);
    }

    /**
     * DOC-06：整体更新执业关系与门诊开关。不在新集合内的关系停用并关闭开关；
     * 省略 outpatientDepartmentIds 时保留原有效关系的开关，新建或重新启用的关系默认关闭。
     */
    @Transactional
    public DoctorDepartments updateDepartments(long doctorId, AffiliationInput affiliation) {
        var doctor = doctorEntity(doctorId);
        var plan = validateAffiliation(affiliation);
        boolean canOutpatient = enabledRoles(doctor.getUserId()).contains(DOCTOR_ROLE);
        if (plan.outpatientProvided() && !plan.outpatientIds().isEmpty() && !canOutpatient)
            throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE);

        var existing = affiliations.selectList(Wrappers.<DoctorDepartment>lambdaQuery()
                .eq(DoctorDepartment::getDoctorId, doctorId));
        Map<Long, DoctorDepartment> existingByDept = new HashMap<>();
        // 先清除全部主科室标记，避免唯一索引冲突，再按新关系写回。
        for (DoctorDepartment link : existing) {
            boolean keep = plan.departmentIds().contains(link.getDepartmentId());
            link.setIsPrimary(false);
            if (!keep) {
                link.setStatus(DepartmentService.DISABLED);
                link.setOutpatientEnabled(false);
            } else if (!canOutpatient) {
                link.setOutpatientEnabled(false);
            }
            existingByDept.put(link.getDepartmentId(), link);
            affiliations.updateById(link);
        }
        for (Long departmentId : plan.departmentIds()) {
            boolean outpatient;
            if (plan.outpatientProvided()) {
                outpatient = plan.outpatientIds().contains(departmentId) && canOutpatient;
            } else {
                var old = existingByDept.get(departmentId);
                outpatient = canOutpatient && old != null && DepartmentService.ENABLED.equals(old.getStatus())
                        && Boolean.TRUE.equals(old.getOutpatientEnabled());
            }
            boolean primary = departmentId.equals(plan.primaryId());
            var old = existingByDept.get(departmentId);
            if (old != null) {
                old.setStatus(DepartmentService.ENABLED);
                old.setIsPrimary(primary);
                old.setOutpatientEnabled(outpatient);
                affiliations.updateById(old);
            } else {
                var link = new DoctorDepartment();
                link.setDoctorId(doctorId);
                link.setDepartmentId(departmentId);
                link.setIsPrimary(primary);
                link.setOutpatientEnabled(outpatient);
                link.setStatus(DepartmentService.ENABLED);
                affiliations.insert(link);
            }
        }
        return new DoctorDepartments(doctorId, adminView(doctorId).departments());
    }

    private DoctorView adminView(long doctorId) {
        var row = findRow(doctorId);
        return toView(row, row.relations(), true);
    }

    private Doctor doctorEntity(long doctorId) {
        var row = doctors.selectById(doctorId);
        if (row == null) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        return row;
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

    private void ensureEmployeeNoAvailable(String employeeNo, Long selfId) {
        var existing = doctors.selectOne(Wrappers.<Doctor>lambdaQuery()
                .eq(Doctor::getEmployeeNo, employeeNo));
        if (existing != null && !existing.getId().equals(selfId))
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
    }

    private static NormalizedDoctor normalize(DoctorSave save) {
        if (save == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        String employeeNo = save.employeeNo() == null ? "" : save.employeeNo().strip();
        if (employeeNo.isEmpty() || employeeNo.length() > 32)
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        if (save.gender() == null || !GENDERS.contains(save.gender()))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        String title = trimToNull(save.title());
        if (title != null && title.length() > 50) throw new BusinessException(ErrorCode.COMMON_INVALID);
        List<String> tags = new ArrayList<>();
        if (save.specialtyTags() != null) {
            for (String tag : save.specialtyTags()) {
                if (tag == null || tag.isBlank()) throw new BusinessException(ErrorCode.COMMON_INVALID);
                tags.add(tag.strip());
            }
        }
        return new NormalizedDoctor(employeeNo, save.gender(), title, trimToNull(save.specialty()),
                List.copyOf(tags), trimToNull(save.introduction()));
    }

    private static void apply(NormalizedDoctor input, Doctor row) {
        row.setEmployeeNo(input.employeeNo());
        row.setGender(input.gender());
        row.setTitle(input.title());
        row.setSpecialty(input.specialty());
        row.setSpecialtyTags(input.specialtyTags());
        row.setIntroduction(input.introduction());
    }

    private AffiliationPlan validateAffiliation(AffiliationInput input) {
        if (input == null || input.departmentIds() == null || input.departmentIds().isEmpty())
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        Set<Long> departmentsSet = new LinkedHashSet<>();
        for (Long id : input.departmentIds()) {
            if (id == null || !departmentsSet.add(id))
                throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        if (input.primaryDepartmentId() == null || !departmentsSet.contains(input.primaryDepartmentId()))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        Set<Long> outpatient = new LinkedHashSet<>();
        boolean provided = input.outpatientDepartmentIds() != null;
        if (provided) {
            for (Long id : input.outpatientDepartmentIds()) {
                if (id == null || !outpatient.add(id))
                    throw new BusinessException(ErrorCode.COMMON_INVALID);
            }
            if (!departmentsSet.containsAll(outpatient))
                throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        for (Long id : departmentsSet) {
            var department = departments.selectById(id);
            if (department == null || !DepartmentService.ENABLED.equals(department.getStatus()))
                throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE);
        }
        return new AffiliationPlan(departmentsSet, input.primaryDepartmentId(), outpatient, provided);
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    // ------------------------------------------------------------- internals

    private static void validatePage(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new BusinessException(ErrorCode.COMMON_INVALID);
    }

    private static void validateRoleCode(String roleCode) {
        if (roleCode != null && !STAFF_ROLES.contains(roleCode))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
    }

    private DoctorRow findRow(long doctorId) {
        return loadDirectory().stream()
                .filter(r -> r.doctor().getId() == doctorId)
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.COMMON_NOT_FOUND));
    }

    private List<DoctorRow> loadDirectory() {
        var docs = doctors.selectList(null);
        if (docs.isEmpty()) return List.of();
        Set<Long> userIds = docs.stream().map(Doctor::getUserId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, UserAccount> userMap = userIds.isEmpty() ? Map.of()
                : users.selectBatchIds(userIds).stream()
                        .collect(Collectors.toMap(UserAccount::getId, Function.identity()));
        Map<Long, String> roleCodeById = roles.selectList(Wrappers.<Role>lambdaQuery()
                        .eq(Role::getStatus, "ENABLED")).stream()
                .collect(Collectors.toMap(Role::getId, Role::getRoleCode));
        Map<Long, Set<String>> codesByUser = new HashMap<>();
        if (!userIds.isEmpty()) {
            for (UserRole link : userRoles.selectList(Wrappers.<UserRole>lambdaQuery()
                    .in(UserRole::getUserId, userIds))) {
                String code = roleCodeById.get(link.getRoleId());
                if (code != null) codesByUser.computeIfAbsent(link.getUserId(), k -> new HashSet<>()).add(code);
            }
        }
        Map<Long, Department> departmentById = departments.selectList(null).stream()
                .collect(Collectors.toMap(Department::getId, Function.identity()));
        Map<Long, List<Affiliation>> relationsByDoctor = new HashMap<>();
        for (DoctorDepartment link : affiliations.selectList(null)) {
            if (!DepartmentService.ENABLED.equals(link.getStatus())) continue;
            Department dep = departmentById.get(link.getDepartmentId());
            if (dep == null || !DepartmentService.ENABLED.equals(dep.getStatus())) continue;
            relationsByDoctor.computeIfAbsent(link.getDoctorId(), k -> new ArrayList<>())
                    .add(new Affiliation(link, dep));
        }
        return docs.stream().map(d -> new DoctorRow(d, userMap.get(d.getUserId()),
                codesByUser.getOrDefault(d.getUserId(), Set.of()),
                relationsByDoctor.getOrDefault(d.getId(), List.of()))).toList();
    }

    private static boolean accountActive(DoctorRow row) {
        return row.user() != null && "ENABLED".equals(row.user().getStatus())
                && ACTIVE.equals(row.doctor().getStatus());
    }

    private static boolean outpatientQualified(DoctorRow row, Affiliation a) {
        return accountActive(row) && row.roleCodes().contains(DOCTOR_ROLE)
                && Boolean.TRUE.equals(a.link().getOutpatientEnabled());
    }

    /**
     * 按条件筛选可见科室关联：科室必须在允许集合内；outpatientOnly 时只保留有门诊资格的关联；
     * 指定 roleCode 时还要求账号启用、档案在职并具备该有效角色；指定 roleCode 或 outpatientOnly
     * 时至少存在一条有效关联，否则返回空列表。
     */
    private static List<Affiliation> filterAffiliations(DoctorRow row, Set<Long> departmentIds, String roleCode,
                                                        boolean outpatientOnly) {
        if (roleCode != null || outpatientOnly) {
            if (!accountActive(row)) return List.of();
            if (roleCode != null && !row.roleCodes().contains(roleCode)) return List.of();
            if (outpatientOnly && !row.roleCodes().contains(DOCTOR_ROLE)) return List.of();
        }
        return row.relations().stream()
                .filter(a -> departmentIds == null || departmentIds.contains(a.department().getId()))
                .filter(a -> !outpatientOnly || Boolean.TRUE.equals(a.link().getOutpatientEnabled()))
                .sorted(AFFILIATION_ORDER)
                .toList();
    }

    /** Web 可见范围：非管理员只保留门诊资格关联；按条件过滤关联。 */
    private static List<Affiliation> visibleRelations(DoctorRow row, Long departmentId, String roleCode,
                                                      boolean outpatientOnly) {
        Set<Long> departmentIds = departmentId == null ? null : Set.of(departmentId);
        return filterAffiliations(row, departmentIds, roleCode, outpatientOnly);
    }

    private static final Comparator<Affiliation> AFFILIATION_ORDER = Comparator
            .comparing((Affiliation a) -> !Boolean.TRUE.equals(a.link().getIsPrimary()))
            .thenComparing(a -> a.department().getId());

    private static boolean matchesKeyword(DoctorRow row, String keyword) {
        if (keyword == null || keyword.isBlank()) return true;
        String kw = keyword.strip().toLowerCase(Locale.ROOT);
        return contains(row.doctor().getEmployeeNo(), kw) || contains(row.doctor().getSpecialty(), kw)
                || contains(row.doctor().getTitle(), kw)
                || (row.user() != null && contains(row.user().getRealName(), kw));
    }

    private static boolean contains(String value, String lowerKeyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    private static DoctorView toView(DoctorRow row, List<Affiliation> visible, boolean includePrivate) {
        Doctor d = row.doctor();
        List<String> tags = d.getSpecialtyTags() == null ? List.of() : List.copyOf(d.getSpecialtyTags());
        return new DoctorView(d.getId(), row.user() == null ? null : row.user().getRealName(),
                row.user() == null ? null : row.user().getAvatar(), d.getTitle(), d.getSpecialty(), tags,
                d.getIntroduction(), d.getStatus(), toDepartmentRefs(visible),
                includePrivate ? d.getUserId() : null, includePrivate ? d.getEmployeeNo() : null,
                includePrivate ? d.getGender() : null);
    }

    private static DoctorBrief toBrief(DoctorRow row, List<Affiliation> visible) {
        Doctor d = row.doctor();
        List<String> tags = d.getSpecialtyTags() == null ? List.of() : List.copyOf(d.getSpecialtyTags());
        return new DoctorBrief(d.getId(), row.user() == null ? null : row.user().getRealName(), d.getTitle(),
                d.getSpecialty(), tags, d.getStatus(), toDepartmentRefs(visible));
    }

    private static List<DepartmentRef> toDepartmentRefs(List<Affiliation> visible) {
        return visible.stream().sorted(AFFILIATION_ORDER)
                .map(a -> new DepartmentRef(a.department().getId(), a.department().getDepartmentName(),
                        Boolean.TRUE.equals(a.link().getIsPrimary()),
                        Boolean.TRUE.equals(a.link().getOutpatientEnabled())))
                .toList();
    }

    private static <T> PageResult<T> slice(List<T> all, int page, int size) {
        int from = Math.min((page - 1) * size, all.size());
        int to = Math.min(from + size, all.size());
        return new PageResult<>(all.subList(from, to), page, size, all.size());
    }
}
