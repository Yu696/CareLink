package org.carelink.yu.medicalstaff;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.springframework.stereotype.Service;

/** 科室查询。BASE-04 组内能力与 DEPT-01/02、COM-05/06 共用。 */
@Service
@RequiredArgsConstructor
public class DepartmentService {
    public static final String ENABLED = "ENABLED";
    public static final String DISABLED = "DISABLED";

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

    private Department entity(long departmentId) {
        var row = departments.selectById(departmentId);
        if (row == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return row;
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
