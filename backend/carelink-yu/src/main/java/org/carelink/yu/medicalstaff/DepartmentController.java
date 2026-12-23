package org.carelink.yu.medicalstaff;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.Result;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.medicalstaff.DepartmentService.DepartmentSave;
import org.carelink.yu.medicalstaff.DepartmentService.DepartmentStatus;
import org.carelink.yu.medicalstaff.DepartmentService.DepartmentView;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** C05 科室 · 患者端查询与管理员维护（DEPT-01~05）。 */
@RestController
@RequiredArgsConstructor
public class DepartmentController {
    private final DepartmentService departments;

    public record DepartmentStatusRequest(String status) {}

    @GetMapping("/api/v1/departments")
    @SecurityRequirement(name = "bearer")
    public Result<List<DepartmentView>> list(@RequestParam(required = false) Long parentId,
                                             @RequestParam(required = false) String keyword,
                                             @RequestParam(required = false) String status) {
        if (status != null && !DepartmentService.ENABLED.equals(status) && !DepartmentService.DISABLED.equals(status))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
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
            throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        return Result.ok(view, MDC.get("traceId"));
    }

    @PostMapping("/api/v1/departments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<DepartmentView> create(@RequestBody DepartmentSave input) {
        return Result.ok(departments.create(input), MDC.get("traceId"));
    }

    @PutMapping("/api/v1/departments/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<DepartmentView> update(@PathVariable long id, @RequestBody DepartmentSave input) {
        return Result.ok(departments.update(id, input), MDC.get("traceId"));
    }

    @PatchMapping("/api/v1/departments/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<DepartmentStatus> changeStatus(@PathVariable long id, @RequestBody DepartmentStatusRequest input) {
        if (input == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        return Result.ok(departments.updateStatus(id, input.status()), MDC.get("traceId"));
    }
}
