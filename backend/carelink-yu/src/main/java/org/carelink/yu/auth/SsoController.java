package org.carelink.yu.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.carelink.common.Result;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class SsoController {
    private final SsoService sso;

    public record Selection(@NotBlank String target) {}
    public record ExchangeRequest(@NotBlank @Pattern(regexp = "[a-zA-Z0-9_-]{43}") String code) {
        @Override public String toString() { return "ExchangeRequest[redacted]"; }
    }

    @GetMapping("/api/v1/auth/sso/targets")
    public Result<List<String>> targets() {
        var user = SecurityUtils.currentUser();
        return Result.ok(sso.targets(user.userId(), user.roles()), MDC.get("traceId"));
    }

    @PostMapping("/api/v1/auth/sso/code")
    public Result<SsoService.Ticket> issue(@Valid @RequestBody Selection selection,
                                           @RequestHeader("Authorization") String bearer) {
        return Result.ok(sso.issue(selection.target(), bearer), MDC.get("traceId"));
    }

    @PostMapping("/internal/v1/auth/exchange")
    public Result<SsoService.Exchange> exchange(@Valid @RequestBody ExchangeRequest request) {
        return Result.ok(sso.exchange(request.code()), MDC.get("traceId"));
    }

    @GetMapping("/internal/v1/auth/me")
    public Result<SsoService.Profile> profile(@RequestHeader("X-Workspace-Token") String token) {
        return Result.ok(sso.profile(token), MDC.get("traceId"));
    }

    @PostMapping("/internal/v1/auth/logout")
    public Result<Void> logout(@RequestHeader("X-Workspace-Token") String token) {
        sso.logout(token);
        return Result.ok(null, MDC.get("traceId"));
    }
}
