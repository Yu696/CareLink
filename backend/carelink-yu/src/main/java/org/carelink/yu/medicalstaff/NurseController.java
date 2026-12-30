package org.carelink.yu.medicalstaff;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.PageResult;
import org.carelink.common.Result;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.medicalstaff.NurseService.NurseSave;
import org.carelink.yu.medicalstaff.NurseService.NurseStatus;
import org.carelink.yu.medicalstaff.NurseService.NurseView;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** C12 护士档案 · Web 查询与管理员维护（NUR-01~05）。 */
@RestController
@RequiredArgsConstructor
public class NurseController {
    private final NurseService nurses;

    public record NurseCreateRequest(Long userId, String employeeNo, Long departmentId, String gender,
                                     String nurseType, String title) {}

    public record NurseStatusRequest(String status) {}

    @GetMapping("/api/v1/nurses")
    @SecurityRequirement(name = "bearer")
    public Result<PageResult<NurseView>> list(@RequestParam(required = false) Long departmentId,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(required = false) String nurseType,
                                              @RequestParam(required = false) String status,
                                              @RequestParam(required = false) Integer page,
                                              @RequestParam(required = false) Integer size) {
        return Result.ok(nurses.search(SecurityUtils.currentUser(), departmentId, keyword, nurseType, status,
                page, size), MDC.get("traceId"));
    }

    @GetMapping("/api/v1/nurses/{id}")
    @SecurityRequirement(name = "bearer")
    public Result<NurseView> detail(@PathVariable long id) {
        return Result.ok(nurses.get(SecurityUtils.currentUser(), id), MDC.get("traceId"));
    }

    @PostMapping("/api/v1/nurses")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<NurseView> create(@RequestBody NurseCreateRequest input) {
        if (input == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        var save = new NurseSave(input.employeeNo(), input.departmentId(), input.gender(), input.nurseType(),
                input.title());
        return Result.ok(nurses.create(input.userId(), save), MDC.get("traceId"));
    }

    @PutMapping("/api/v1/nurses/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<NurseView> update(@PathVariable long id, @RequestBody NurseSave input) {
        return Result.ok(nurses.update(id, input), MDC.get("traceId"));
    }

    @PatchMapping("/api/v1/nurses/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<NurseStatus> changeStatus(@PathVariable long id, @RequestBody NurseStatusRequest input) {
        if (input == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        return Result.ok(nurses.updateStatus(id, input.status()), MDC.get("traceId"));
    }
}
