package org.carelink.yu.medicalstaff;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 科室查询与维护。BASE-04 组内能力与 DEPT-01~05、COM-05/06 共用。 */
@Service
@RequiredArgsConstructor
public class DepartmentService {
    public static final String ENABLED = "ENABLED";
    public static final String DISABLED = "DISABLED";
    private static final int MAX_ANCESTOR_STEPS = 10_000;

    private final DepartmentMapper departments;

    /** DEPT-01/02 返回对象：DepartmentSave 字段加 departmentId、status。 */
    public record DepartmentView(Long departmentId, String departmentCode, String departmentName, Long parentId,
                                 String description, String serviceScope, List<String> keywords, String location,
                                 String phone, Integer sortOrder, String status) {
        public DepartmentView {
            keywords = keywords == null ? List.of() : List.copyOf(keywords);
        }
    }

    /** COM-05/06 返回对象。 */
    public record DepartmentBrief(Long departmentId, String departmentCode, String departmentName, Long parentId,
                                  String status) {}

    /** BASE-04 listEnabled 返回项，含导诊需要的诊疗范围与关键词。 */
    public record EnabledDepartment(Long departmentId, String departmentName, String status, String serviceScope,
                                   List<String> keywords) {
        public EnabledDepartment {
            keywords = keywords == null ? List.of() : List.copyOf(keywords);
        }
    }

    /** DEPT-03/04 入参。status 不在此维护，由 DEPT-05 修改。 */
    public record DepartmentSave(String departmentCode, String departmentName, Long parentId, String description,
                                 String serviceScope, List<String> keywords, String location, String phone,
                                 Integer sortOrder) {}

    /** DEPT-05 返回对象。 */
    public record DepartmentStatus(Long departmentId, String status) {}

    private record Normalized(String code, String name, Long parentId, String description, String serviceScope,
                              List<String> keywords, String location, String phone, Integer sortOrder) {}

    /** BASE-04：启用的科室，按 sortOrder、id 升序。 */
    public List<EnabledDepartment> listEnabled() {
        return departments.selectList(Wrappers.<Department>lambdaQuery()
                        .eq(Department::getStatus, ENABLED)
                        .orderByAsc(Department::getSortOrder).orderByAsc(Department::getId))
                .stream()
                .map(d -> new EnabledDepartment(d.getId(), d.getDepartmentName(), d.getStatus(),
                        d.getServiceScope(), d.getKeywords()))
                .toList();
    }

    /**
     * 按条件查询科室；status 为 null 时不限状态。keyword 匹配科室名称或编码。
     */
    public List<DepartmentView> list(Long parentId, String keyword, String status) {
        var query = Wrappers.<Department>lambdaQuery()
                .eq(parentId != null, Department::getParentId, parentId)
                .eq(status != null, Department::getStatus, status)
                .orderByAsc(Department::getSortOrder).orderByAsc(Department::getId);
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.strip();
            query.and(q -> q.like(Department::getDepartmentName, kw).or().like(Department::getDepartmentCode, kw));
        }
        return departments.selectList(query).stream().map(DepartmentService::view).toList();
    }

    /** 按 ID 查询科室，不存在返回 404；是否允许普通账号查看停用科室由调用方判断。 */
    public DepartmentView get(long departmentId) {
        return view(entity(departmentId));
    }

    /** COM-05：enabled 缺省或为 true 时只返回启用科室，为 false 时只返回停用科室。 */
    public List<DepartmentBrief> listBrief(Boolean enabled, String keyword) {
        String status = Boolean.FALSE.equals(enabled) ? DISABLED : ENABLED;
        return list(null, keyword, status).stream().map(DepartmentService::brief).toList();
    }

    /** COM-06：按 ID 返回科室摘要，不过滤启停状态；不存在返回 404。 */
    public DepartmentBrief getBrief(long departmentId) {
        return brief(view(entity(departmentId)));
    }

    /** DEPT-03：新增科室，初始启用。编码重复返回 409，上级科室无效返回 422。 */
    @Transactional
    public DepartmentView create(DepartmentSave save) {
        var input = normalize(save);
        ensureCodeAvailable(input.code(), null);
        if (input.parentId() != null && departments.selectById(input.parentId()) == null)
            throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE);
        var row = new Department();
        apply(row, input);
        row.setStatus(ENABLED);
        try {
            departments.insert(row);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        }
        return view(entity(row.getId()));
    }

    /** DEPT-04：整单更新科室资料（不改状态）。校验编码唯一、上级存在且不能形成环。 */
    @Transactional
    public DepartmentView update(long departmentId, DepartmentSave save) {
        var row = entity(departmentId);
        var input = normalize(save);
        ensureCodeAvailable(input.code(), departmentId);
        if (input.parentId() != null) {
            if (input.parentId().equals(departmentId) || departments.selectById(input.parentId()) == null)
                throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE);
            ensureNoCycle(departmentId, input.parentId());
        }
        apply(row, input);
        try {
            departments.updateById(row);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        }
        return view(entity(departmentId));
    }

    /** DEPT-05：启用 / 停用科室，重复设置同一状态幂等返回。 */
    @Transactional
    public DepartmentStatus updateStatus(long departmentId, String status) {
        if (!ENABLED.equals(status) && !DISABLED.equals(status))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        var row = entity(departmentId);
        if (!status.equals(row.getStatus())) {
            row.setStatus(status);
            departments.updateById(row);
        }
        return new DepartmentStatus(row.getId(), status);
    }

    private Department entity(long departmentId) {
        var row = departments.selectById(departmentId);
        if (row == null) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        return row;
    }

    private void ensureCodeAvailable(String code, Long selfId) {
        var existing = departments.selectOne(Wrappers.<Department>lambdaQuery()
                .eq(Department::getDepartmentCode, code));
        if (existing != null && !existing.getId().equals(selfId))
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
    }

    /** 沿新上级的祖先链向上查找，遇到自身说明会形成循环引用。 */
    private void ensureNoCycle(long departmentId, long newParentId) {
        Long cursor = newParentId;
        for (int steps = 0; cursor != null; steps++) {
            if (cursor == departmentId || steps > MAX_ANCESTOR_STEPS)
                throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE);
            var parent = departments.selectById(cursor);
            if (parent == null) return;
            cursor = parent.getParentId();
        }
    }

    private static Normalized normalize(DepartmentSave save) {
        if (save == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        String code = save.departmentCode() == null ? "" : save.departmentCode().strip();
        if (code.isEmpty() || code.length() > 32) throw new BusinessException(ErrorCode.COMMON_INVALID);
        String name = save.departmentName() == null ? "" : save.departmentName().strip();
        if (name.isEmpty() || name.length() > 100) throw new BusinessException(ErrorCode.COMMON_INVALID);
        String location = trimToNull(save.location());
        if (location != null && location.length() > 200) throw new BusinessException(ErrorCode.COMMON_INVALID);
        String phone = trimToNull(save.phone());
        if (phone != null && phone.length() > 20) throw new BusinessException(ErrorCode.COMMON_INVALID);
        List<String> keywords = new ArrayList<>();
        if (save.keywords() != null) {
            for (String keyword : save.keywords()) {
                if (keyword == null || keyword.isBlank()) throw new BusinessException(ErrorCode.COMMON_INVALID);
                keywords.add(keyword.strip());
            }
        }
        return new Normalized(code, name, save.parentId(), trimToNull(save.description()),
                trimToNull(save.serviceScope()), List.copyOf(keywords), location, phone,
                save.sortOrder() == null ? 0 : save.sortOrder());
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static void apply(Department row, Normalized input) {
        row.setDepartmentCode(input.code());
        row.setDepartmentName(input.name());
        row.setParentId(input.parentId());
        row.setDescription(input.description());
        row.setServiceScope(input.serviceScope());
        row.setKeywords(input.keywords());
        row.setLocation(input.location());
        row.setPhone(input.phone());
        row.setSortOrder(input.sortOrder());
    }

    private static DepartmentView view(Department d) {
        return new DepartmentView(d.getId(), d.getDepartmentCode(), d.getDepartmentName(), d.getParentId(),
                d.getDescription(), d.getServiceScope(), d.getKeywords(), d.getLocation(), d.getPhone(),
                d.getSortOrder(), d.getStatus());
    }

    private static DepartmentBrief brief(DepartmentView d) {
        return new DepartmentBrief(d.departmentId(), d.departmentCode(), d.departmentName(), d.parentId(),
                d.status());
    }
}
