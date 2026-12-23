package org.carelink.yu.medicalstaff;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.Result;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.medicalstaff.DepartmentService.DepartmentView;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

/** C05 科室 · 患者端与管理端查询（DEPT-01、DEPT-02）。 */
@RestController
@RequiredArgsConstructor
public class DepartmentController {
    private final DepartmentService departments;

    @GetMapping("/api/v1/departments")
    @SecurityRequirement(name = "bearer")
    public Result<List<DepartmentView>> list(@RequestParam(required = false) Long parentId,
                                             @RequestParam(required = false) String keyword,
                                             @RequestParam(required = false) String status) {
        if (status != null && !DepartmentService.ENABLED.equals(status) && !DepartmentService.DISABLED.equals(status))
            throw new BusinessException(ErrorCode.INVALID);
        if (!SecurityUtils.currentUser().hasRole("ADMIN")) {
            if (DepartmentService.DISABLED.equals(status)) return Result.ok(List.of(), MDC.get("traceId"));
            status = DepartmentService.ENABLED;
        }
        return Result.ok(departments.list(parentId, keyword, status), MDC.get("traceId"));
    }

    @GetMapping("/api/v1/departments/{id}")
    @SecurityRequirement(name = "bearer")
    public Result<DepartmentView> detail(@PathVariable long id) {
        var view = departments.get(id);
        if (!SecurityUtils.currentUser().hasRole("ADMIN") && !DepartmentService.ENABLED.equals(view.status()))
            throw new BusinessException(ErrorCode.NOT_FOUND);
        return Result.ok(view, MDC.get("traceId"));
    }
}
