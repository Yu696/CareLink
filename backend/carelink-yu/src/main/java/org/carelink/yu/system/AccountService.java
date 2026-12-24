package org.carelink.yu.system;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.nio.charset.StandardCharsets;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.carelink.common.*;
import org.carelink.yu.auth.AuthService;
import org.carelink.yu.auth.AuthService.Account;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.file.FileService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AccountService {
    private final UserMapper users;
    private final RoleMapper roles;
    private final UserRoleMapper links;
    private final PasswordEncoder encoder;
    private final FileService files;
    private final JdbcTemplate db;

    public PageResult<Account> list(String keyword, String status, String roleCode, int page, int size) {
        if (page < 1 || size < 1 || size > 100 || status != null && !Set.of("ENABLED","DISABLED").contains(status))
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        var query = Wrappers.<UserAccount>lambdaQuery().eq(status != null, UserAccount::getStatus, status);
        if (keyword != null && !keyword.isBlank())
            query.and(q -> q.like(UserAccount::getUsername, keyword.strip()).or().like(UserAccount::getRealName, keyword.strip()));
        if (roleCode != null && !roleCode.isBlank())
            query.apply("id in (select ur.user_id from sys_user_role ur join sys_role r on ur.role_id=r.id " +
                    "where r.status='ENABLED' and r.role_code={0})", roleCode);
        var rows = users.selectPage(new Page<>(page, size), query.orderByAsc(UserAccount::getId));
        return new PageResult<>(rows.getRecords().stream().map(this::view).toList(), page, size, rows.getTotal());
    }

    private UserAccount find(long id, boolean lock) {
        var user = users.selectOne(Wrappers.<UserAccount>lambdaQuery().eq(UserAccount::getId,id).last(lock,"FOR UPDATE"));
        if (user == null) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        return user;
    }

    public Account detail(long id) { return view(find(id,false)); }
    private Account view(UserAccount user) { return AuthService.account(user, roles.enabledCodes(user.getId())); }

    private String hash(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw new BusinessException(ErrorCode.COMMON_INVALID);
        return encoder.encode(password);
    }

    @Transactional
    public Account create(UserController.Create input) {
        var user = new UserAccount();
        user.setUsername(input.username().toLowerCase(Locale.ROOT));
        user.setPassword(hash(input.password()));
        user.setRealName(input.realName().strip());
        user.setPhone(input.phone());
        user.setStatus("ENABLED");
        if (input.avatarFileId()!=null) files.requireAvatar(input.avatarFileId(), null);
        user.setAvatar(input.avatarFileId());
        try { users.insert(user); }
        catch (DuplicateKeyException e) { throw new BusinessException(ErrorCode.COMMON_CONFLICT); }
        replace(user.getId(), input.roleIds());
        return detail(user.getId());
    }

    @Transactional
    public Account edit(long id, UserController.Edit input) {
        find(id,true);
        if (input.avatarFileId()!=null) files.requireAvatar(input.avatarFileId(), id);
        users.update(null, Wrappers.<UserAccount>lambdaUpdate().eq(UserAccount::getId,id)
                .set(UserAccount::getRealName,input.realName().strip()).set(input.phone()!=null,UserAccount::getPhone,input.phone())
                .set(UserAccount::getAvatar,input.avatarFileId()));
        return detail(id);
    }

    @Transactional
    public void reset(long id, String password) {
        find(id,true);
        users.update(null, Wrappers.<UserAccount>lambdaUpdate().eq(UserAccount::getId,id)
                .set(UserAccount::getPassword, hash(password)));
    }

    @Transactional
    public void status(long id, String status) {
        find(id,true);
        if (SecurityUtils.userId() == id && status.equals("DISABLED"))
            throw new BusinessException(ErrorCode.COMMON_CONFLICT, "不能停用当前管理员");
        users.update(null, Wrappers.<UserAccount>lambdaUpdate().eq(UserAccount::getId,id).set(UserAccount::getStatus,status));
    }

    @Transactional
    public List<String> replace(long id, List<Long> ids) {
        find(id,true);
        var selected = roles.selectList(Wrappers.<Role>lambdaQuery().in(Role::getId,ids)
                .eq(Role::getStatus,"ENABLED").orderByAsc(Role::getId));
        if (ids.size() != selected.size()) throw new BusinessException(ErrorCode.COMMON_INVALID);
        var codes = selected.stream().map(Role::getRoleCode).toList();
        if (id == SecurityUtils.userId() && !codes.contains("ADMIN"))
            throw new BusinessException(ErrorCode.COMMON_CONFLICT, "不能移除当前管理员权限");
        if (!codes.contains("DOCTOR") && roles.enabledCodes(id).contains("DOCTOR"))
            db.update("UPDATE doctor_department SET outpatient_enabled=0 WHERE doctor_id IN (SELECT id FROM doctor WHERE user_id=?)", id);
        links.delete(Wrappers.<UserRole>lambdaQuery().eq(UserRole::getUserId,id));
        for (var roleId : ids) {
            var link = new UserRole();
            link.setUserId(id);
            link.setRoleId(roleId);
            links.insert(link);
        }
        return codes;
    }
}
