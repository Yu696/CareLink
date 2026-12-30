package org.carelink.yu.patient.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.carelink.yu.patient.dto.*;
import org.carelink.yu.patient.service.PatientService;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** PAT-01 ~ PAT-08：患者档案与就诊人授权。 */
@RestController
@RequestMapping("/api/v1/patients")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearer")
public class PatientController {
    private final PatientService patients;

    @GetMapping
    public Result<List<RelationView>> list(@RequestParam(required = false) String view,
                                           @RequestParam(required = false) String status) {
        return Result.ok(patients.listRelations(view, status), MDC.get("traceId"));
    }

    @GetMapping("/{id}")
    public Result<PatientView> detail(@PathVariable Long id) {
        return Result.ok(patients.getPatient(id), MDC.get("traceId"));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Result<PatientCreated> create(@Valid @RequestBody PatientCreateRequest input) {
        return Result.ok(patients.create(input), MDC.get("traceId"));
    }

    @PutMapping("/{id}")
    public Result<PatientView> update(@PathVariable Long id, @Valid @RequestBody PatientEditRequest input) {
        return Result.ok(patients.update(id, input), MDC.get("traceId"));
    }

    @DeleteMapping("/{id}/relation")
    public Result<Void> revoke(@PathVariable Long id, @RequestParam(required = false) Long relationId) {
        patients.revokeRelation(id, relationId);
        return Result.ok(null, MDC.get("traceId"));
    }

    @PatchMapping("/{id}/default")
    public Result<DefaultResult> setDefault(@PathVariable Long id) {
        return Result.ok(patients.setDefault(id), MDC.get("traceId"));
    }

    @PostMapping("/bind")
    @ResponseStatus(HttpStatus.CREATED)
    public Result<RelationResult> bind(@Valid @RequestBody BindRequest input) {
        return Result.ok(patients.bind(input), MDC.get("traceId"));
    }

    @PostMapping("/relations/{id}/confirm")
    public Result<RelationResult> confirm(@PathVariable Long id, @Valid @RequestBody ConfirmRequest input) {
        return Result.ok(patients.confirm(id, input.approved()), MDC.get("traceId"));
    }
}
