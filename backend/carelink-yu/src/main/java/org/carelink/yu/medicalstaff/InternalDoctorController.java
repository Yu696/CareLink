package org.carelink.yu.medicalstaff;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.PageResult;
import org.carelink.common.Result;
import org.carelink.yu.medicalstaff.DoctorService.DoctorBrief;
import org.carelink.yu.medicalstaff.DoctorService.DoctorFilter;
import org.carelink.yu.medicalstaff.DoctorService.DoctorUserMapping;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

/** COM-07、COM-08、COM-09 跨组医生查询，仅受信服务通过 X-Service-Token 调用。 */
@RestController
@RequiredArgsConstructor
public class InternalDoctorController {
    private final DoctorService doctors;

    public record DoctorSearchRequest(List<Long> doctorIds, List<Long> departmentIds, Boolean enabled,
                                      String roleCode, Boolean outpatientOnly, Integer page, Integer size) {}

    @SecurityRequirement(name = "internal")
    @GetMapping("/internal/v1/doctors/by-user/{userId}")
    public Result<DoctorUserMapping> byUser(@PathVariable long userId) {
        return Result.ok(doctors.getByUserId(userId), MDC.get("traceId"));
    }

    @SecurityRequirement(name = "internal")
    @GetMapping("/internal/v1/doctors/{doctorId}")
    public Result<DoctorBrief> detail(@PathVariable long doctorId,
                                      @RequestParam(required = false) Long departmentId,
                                      @RequestParam(required = false) String roleCode,
                                      @RequestParam(required = false) Boolean outpatientOnly) {
        return Result.ok(doctors.getBrief(doctorId, departmentId, roleCode, outpatientOnly), MDC.get("traceId"));
    }

    @SecurityRequirement(name = "internal")
    @PostMapping("/internal/v1/doctors/search")
    public Result<PageResult<DoctorBrief>> search(@RequestBody(required = false) DoctorSearchRequest input) {
        var filter = input == null ? null : new DoctorFilter(input.doctorIds(), input.departmentIds(),
                input.enabled(), input.roleCode(), input.outpatientOnly(), input.page(), input.size());
        return Result.ok(doctors.searchBrief(filter), MDC.get("traceId"));
    }
}
