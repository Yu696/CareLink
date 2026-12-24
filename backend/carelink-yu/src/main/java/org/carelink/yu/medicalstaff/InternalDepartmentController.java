package org.carelink.yu.medicalstaff;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.carelink.yu.medicalstaff.DepartmentService.DepartmentBrief;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

/** COM-05、COM-06 跨组科室查询，仅受信服务通过 X-Service-Token 调用。 */
@RestController
@RequiredArgsConstructor
public class InternalDepartmentController {
    private final DepartmentService departments;

    public record DepartmentBriefList(List<DepartmentBrief> items) {}

    @SecurityRequirement(name = "internal")
    @GetMapping("/internal/v1/departments")
    public Result<DepartmentBriefList> list(@RequestParam(required = false) Boolean enabled,
                                            @RequestParam(required = false) String keyword) {
        return Result.ok(new DepartmentBriefList(departments.listBrief(enabled, keyword)), MDC.get("traceId"));
    }

    @SecurityRequirement(name = "internal")
    @GetMapping("/internal/v1/departments/{departmentId}")
    public Result<DepartmentBrief> detail(@PathVariable long departmentId) {
        return Result.ok(departments.getBrief(departmentId), MDC.get("traceId"));
    }
}
