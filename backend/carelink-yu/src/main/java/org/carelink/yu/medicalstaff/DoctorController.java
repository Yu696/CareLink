package org.carelink.yu.medicalstaff;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.PageResult;
import org.carelink.common.Result;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.medicalstaff.DoctorService.AffiliationInput;
import org.carelink.yu.medicalstaff.DoctorService.DoctorDepartments;
import org.carelink.yu.medicalstaff.DoctorService.DoctorSave;
import org.carelink.yu.medicalstaff.DoctorService.DoctorStatus;
import org.carelink.yu.medicalstaff.DoctorService.DoctorView;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** C06 医生 · Web 查询与管理（DOC-01~07）。 */
@RestController
@RequiredArgsConstructor
public class DoctorController {
    private final DoctorService doctors;

    public record DoctorCreateRequest(Long userId, String employeeNo, String gender, String title,
                                      String specialty, List<String> specialtyTags, String introduction,
                                      List<Long> departmentIds, Long primaryDepartmentId,
                                      List<Long> outpatientDepartmentIds) {}

    public record DoctorStatusRequest(String status) {}

    @GetMapping("/api/v1/doctors")
    @SecurityRequirement(name = "bearer")
    public Result<PageResult<DoctorView>> list(@RequestParam(required = false) Long departmentId,
                                               @RequestParam(required = false) String keyword,
                                               @RequestParam(required = false) String status,
                                               @RequestParam(required = false) String roleCode,
                                               @RequestParam(required = false) Boolean outpatientOnly,
                                               @RequestParam(required = false) Integer page,
                                               @RequestParam(required = false) Integer size) {
        return Result.ok(doctors.search(SecurityUtils.currentUser(), departmentId, keyword, status, roleCode,
                outpatientOnly, page, size), MDC.get("traceId"));
    }

    @GetMapping("/api/v1/doctors/me")
    @SecurityRequirement(name = "bearer")
    public Result<DoctorView> me() {
        return Result.ok(doctors.me(SecurityUtils.currentUser()), MDC.get("traceId"));
    }

    @GetMapping("/api/v1/doctors/{id}")
    @SecurityRequirement(name = "bearer")
    public Result<DoctorView> detail(@PathVariable long id) {
        return Result.ok(doctors.get(SecurityUtils.currentUser(), id), MDC.get("traceId"));
    }

    @PostMapping("/api/v1/doctors")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<DoctorView> create(@RequestBody DoctorCreateRequest input) {
        if (input == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        var save = new DoctorSave(input.employeeNo(), input.gender(), input.title(), input.specialty(),
                input.specialtyTags(), input.introduction());
        var affiliation = new AffiliationInput(input.departmentIds(), input.primaryDepartmentId(),
                input.outpatientDepartmentIds());
        return Result.ok(doctors.create(input.userId(), save, affiliation), MDC.get("traceId"));
    }

    @PutMapping("/api/v1/doctors/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<DoctorView> update(@PathVariable long id, @RequestBody DoctorSave input) {
        return Result.ok(doctors.updateProfile(id, input), MDC.get("traceId"));
    }

    @PatchMapping("/api/v1/doctors/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<DoctorStatus> changeStatus(@PathVariable long id, @RequestBody DoctorStatusRequest input) {
        if (input == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        return Result.ok(doctors.updateStatus(id, input.status()), MDC.get("traceId"));
    }

    @PutMapping("/api/v1/doctors/{id}/departments")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<DoctorDepartments> updateDepartments(@PathVariable long id,
                                                       @RequestBody AffiliationInput input) {
        return Result.ok(doctors.updateDepartments(id, input), MDC.get("traceId"));
    }
}
