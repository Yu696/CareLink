package org.carelink.yu.system;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.*;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class RoleController {
    private final RoleMapper roles;

    public record RoleView(String roleId, String roleCode, String roleName, String description, String status) {}

    @GetMapping("/api/v1/roles")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearer")
    public Result<List<RoleView>> list(@RequestParam(required = false) String status) {
        if (status != null && !List.of("ENABLED", "DISABLED").contains(status))
            throw new BusinessException(ErrorCode.INVALID);
        var rows = roles.selectList(Wrappers.<Role>lambdaQuery()
                .eq(status != null, Role::getStatus, status).orderByAsc(Role::getId));
        return Result.ok(rows.stream().map(r -> new RoleView(r.getId().toString(),
                r.getRoleCode(), r.getRoleName(), r.getDescription(), r.getStatus())).toList(), MDC.get("traceId"));
    }
}
