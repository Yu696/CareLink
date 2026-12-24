package org.carelink.yu.system;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.*;
import org.carelink.yu.auth.AuthService.Account;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

@RestController
@RequestMapping("/api/v1/users")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class UserController {
    private final AccountService accounts;

    public record Create(@NotBlank @Pattern(regexp="[a-zA-Z0-9_.-]{3,64}") String username,
                         @NotBlank @Size(min=8,max=72) String password,
                         @NotBlank @Size(max=100) String realName, @Pattern(regexp="[+]?[0-9]{6,19}") String phone,
                         Long avatarFileId, @NotEmpty List<@NotNull Long> roleIds) {
        @Override public String toString() { return "Create[redacted]"; }
    }
    public record Edit(@NotBlank @Size(max=100) String realName, @Pattern(regexp="[+]?[0-9]{6,19}") String phone,
                       Long avatarFileId) {}
    public record Status(@NotNull @Pattern(regexp="ENABLED|DISABLED") String status) {}
    public record Password(@NotBlank @Size(min=8,max=72) String newPassword) {
        @Override public String toString() { return "Password[redacted]"; }
    }
    public record Roles(@NotEmpty List<@NotNull Long> roleIds) {}
    public record StatusView(Long userId, String status) {}
    public record RolesView(Long userId, List<String> roles) {}

    private static <T> Result<T> ok(T value) { return Result.ok(value, MDC.get("traceId")); }

    @GetMapping
    public Result<PageResult<Account>> list(@RequestParam(required=false) String keyword,
            @RequestParam(required=false) String status, @RequestParam(required=false) String roleCode,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size) {
        return ok(accounts.list(keyword, status, roleCode, page, size));
    }

    @GetMapping("/{id}")
    public Result<Account> get(@PathVariable Long id) { return ok(accounts.detail(id)); }

    @PostMapping
    public Result<Account> create(@Valid @RequestBody Create input) { return ok(accounts.create(input)); }

    @PutMapping("/{id}")
    public Result<Account> edit(@PathVariable Long id, @Valid @RequestBody Edit input) {
        return ok(accounts.edit(id, input));
    }

    @PatchMapping("/{id}/status")
    public Result<StatusView> status(@PathVariable Long id, @Valid @RequestBody Status input) {
        accounts.status(id, input.status());
        return ok(new StatusView(id, input.status()));
    }

    @PutMapping("/{id}/password")
    public Result<Void> reset(@PathVariable Long id, @Valid @RequestBody Password input) {
        accounts.reset(id, input.newPassword());
        return ok(null);
    }

    @PutMapping("/{id}/roles")
    public Result<RolesView> replace(@PathVariable Long id, @Valid @RequestBody Roles input) {
        return ok(new RolesView(id, accounts.replace(id, input.roleIds())));
    }
}
