package org.carelink.yu.auth;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {
    private final AuthService auth;

    public record Register(@NotBlank @Pattern(regexp = "[a-zA-Z0-9_.-]{3,64}") String username,
                           @NotBlank @Size(min=8, max=72) String password,
                           @Pattern(regexp = "[+]?[0-9]{6,19}") String phone) {
        @Override public String toString() { return "Register[redacted]"; }
    }
    public record Credentials(@NotBlank @Size(max=64) String username,
                              @NotBlank @Size(max=72) String password) {
        @Override public String toString() { return "Credentials[redacted]"; }
    }
    public record ChangePassword(@NotBlank @Size(max=72) String oldPassword,
                                 @NotBlank @Size(min=8, max=72) String newPassword) {
        @Override public String toString() { return "ChangePassword[redacted]"; }
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public Result<AuthService.Registered> register(@Valid @RequestBody Register input) {
        return Result.ok(auth.register(input.username(), input.password(), input.phone()), MDC.get("traceId"));
    }

    @PostMapping("/login")
    public Result<AuthService.Login> login(@Valid @RequestBody Credentials input) {
        return Result.ok(auth.login(input.username(), input.password()), MDC.get("traceId"));
    }

    @SecurityRequirement(name="bearer")
    @GetMapping("/me")
    public Result<AuthService.Account> me() {
        return Result.ok(auth.current(), MDC.get("traceId"));
    }

    @SecurityRequirement(name="bearer")
    @PostMapping("/logout")
    public Result<Void> logout() {
        auth.logout();
        return Result.ok(null, MDC.get("traceId"));
    }

    @SecurityRequirement(name="bearer")
    @PutMapping("/password")
    public Result<Void> changePassword(@Valid @RequestBody ChangePassword input) {
        auth.password(input.oldPassword(), input.newPassword());
        return Result.ok(null, MDC.get("traceId"));
    }
}
