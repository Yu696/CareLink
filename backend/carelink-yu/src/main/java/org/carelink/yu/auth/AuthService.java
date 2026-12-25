package org.carelink.yu.auth;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.system.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AuthService {
    private final UserMapper users;
    private final RoleMapper roles;
    private final UserRoleMapper links;
    private final PasswordEncoder encoder;
    private final JwtUtils tokens;

    public record Registered(String userId, String username) {}
    public record Login(String token, String userId, String username, String realName, List<String> roles) {}
    public record Account(String userId, String username, String realName, String phone, String avatar,
                          String status, List<String> roles, java.time.Instant lastLoginTime) {}

    private static String normalize(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    private static void validatePassword(String password) {
        if (password.isBlank() || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new BusinessException(ErrorCode.INVALID);
    }

    @Transactional
    public Registered register(String username, String password, String phone) {
        validatePassword(password);
        var role = roles.selectOne(Wrappers.<Role>lambdaQuery().eq(Role::getRoleCode, "PATIENT")
                .eq(Role::getStatus, "ENABLED"));
        if (role == null) throw new BusinessException(ErrorCode.UNAVAILABLE);
        var user = new UserAccount();
        user.setUsername(normalize(username));
        user.setPassword(encoder.encode(password));
        user.setPhone(phone);
        user.setStatus("ENABLED");
        try {
            users.insert(user);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.TAKEN);
        }
        var link = new UserRole();
        link.setUserId(user.getId());
        link.setRoleId(role.getId());
        links.insert(link);
        return new Registered(user.getId().toString(), user.getUsername());
    }

    public Login login(String username, String password) {
        validatePassword(password);
        var user = users.selectOne(Wrappers.<UserAccount>lambdaQuery()
                .eq(UserAccount::getUsername, normalize(username)));
        if (user == null || !"ENABLED".equals(user.getStatus()) || !encoder.matches(password, user.getPassword()))
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        var codes = roles.enabledCodes(user.getId());
        if (users.update(null, Wrappers.<UserAccount>lambdaUpdate()
                .eq(UserAccount::getId, user.getId()).eq(UserAccount::getStatus, "ENABLED")
                .eq(UserAccount::getPassword, user.getPassword())
                .set(UserAccount::getLastLoginTime, LocalDateTime.now(ZoneOffset.UTC))) != 1)
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        return new Login(tokens.issue(user), user.getId().toString(), user.getUsername(), user.getRealName(), codes);
    }

    public LoginUser authenticate(String authorization) {
        var identity = tokens.parse(authorization);
        var user = users.selectById(identity.userId());
        tokens.check(identity.sessionId(), user);
        return new LoginUser(user.getId(), user.getUsername(), roles.enabledCodes(user.getId()), identity.sessionId());
    }

    public Account current() {
        var login = SecurityUtils.currentUser();
        var user = users.selectById(login.userId());
        tokens.check(login.sessionId(), user);
        return account(user, login.roles());
    }

    public static Account account(UserAccount user, List<String> roleCodes) {
        var phone = user.getPhone();
        String masked = phone == null ? null : (phone.length() < 8 ? "****"
                : phone.substring(0,3) + "****" + phone.substring(phone.length()-4));
        return new Account(user.getId().toString(), user.getUsername(), user.getRealName(), masked,
                user.getAvatar() == null ? null : "/api/v1/files/" + user.getAvatar() + "/download",
                user.getStatus(), roleCodes,
                user.getLastLoginTime() == null ? null : user.getLastLoginTime().toInstant(ZoneOffset.UTC));
    }

    public void logout() { tokens.revoke(SecurityUtils.currentUser().sessionId()); }

    public void password(String oldPassword, String newPassword) {
        validatePassword(oldPassword);
        validatePassword(newPassword);
        var login = SecurityUtils.currentUser();
        var user = users.selectById(login.userId());
        tokens.check(login.sessionId(), user);
        if (!encoder.matches(oldPassword, user.getPassword()) || oldPassword.equals(newPassword))
            throw new BusinessException(ErrorCode.PASSWORD);
        int updated = users.update(null, Wrappers.<UserAccount>lambdaUpdate()
                .eq(UserAccount::getId, user.getId()).eq(UserAccount::getPassword, user.getPassword())
                .set(UserAccount::getPassword, encoder.encode(newPassword)));
        if (updated != 1) throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
}
