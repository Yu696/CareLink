package org.carelink.yu.schedule.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.schedule.dto.LevelSaveRequest;
import org.carelink.yu.schedule.dto.LevelStatusView;
import org.carelink.yu.schedule.dto.LevelView;
import org.carelink.yu.schedule.entity.RegistrationLevel;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.mapper.RegistrationLevelMapper;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 号别与标准挂号费服务：提供 BASE-08 组内取价能力与 LEVEL-01～05 管理能力。
 * 手排（S020）、智能生成（S021）、导入（S037/S038）及发布复核（S022）共用本服务的取价方法。
 */
@Service
@RequiredArgsConstructor
public class LevelService {

    private final RegistrationLevelMapper registrationLevelMapper;

    /** BASE-08：查询所有已启用且未逻辑删除的号别，按 sortOrder、id 升序。 */
    public List<LevelView> listEnabled() {
        return listByStatus(EnableStatus.ENABLED);
    }

    /** LEVEL-01 底层查询：status 为 null 时查询全部未删除号别。 */
    public List<LevelView> listByStatus(EnableStatus status) {
        var query = Wrappers.<RegistrationLevel>lambdaQuery()
                .eq(RegistrationLevel::getDeleted, false)
                .eq(status != null, RegistrationLevel::getStatus, status)
                .orderByAsc(RegistrationLevel::getSortOrder)
                .orderByAsc(RegistrationLevel::getId);
        return registrationLevelMapper.selectList(query).stream()
                .map(LevelService::toView)
                .toList();
    }

    /** LEVEL-02：按 ID 查询单个号别，不存在或已删除返回 404。 */
    public LevelView getById(Long id) {
        return toView(requireEntity(id));
    }

    /** LEVEL-03：新增号别，初始 ENABLED；编码唯一。 */
    @Transactional
    public LevelView create(LevelSaveRequest request) {
        NormalizedLevel input = normalize(request);
        ensureCodeAvailable(input.levelCode(), null);

        RegistrationLevel entity = new RegistrationLevel();
        apply(entity, input);
        entity.setStatus(EnableStatus.ENABLED);
        entity.setDeleted(false);
        try {
            registrationLevelMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        }
        return toView(requireEntity(entity.getId()));
    }

    /** LEVEL-04：更新号别与标准挂号费（不改状态，不影响已发布排班与历史订单金额）。 */
    @Transactional
    public LevelView update(Long id, LevelSaveRequest request) {
        RegistrationLevel entity = requireEntity(id);
        NormalizedLevel input = normalize(request);
        ensureCodeAvailable(input.levelCode(), id);

        apply(entity, input);
        try {
            registrationLevelMapper.updateById(entity);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        }
        return toView(requireEntity(id));
    }

    /** LEVEL-05：启停号别，重复设置同一状态幂等返回。 */
    @Transactional
    public LevelStatusView updateStatus(Long id, EnableStatus status) {
        if (status == null) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        RegistrationLevel entity = requireEntity(id);
        if (entity.getStatus() != status) {
            entity.setStatus(status);
            registrationLevelMapper.updateById(entity);
        }
        return new LevelStatusView(entity.getId(), status);
    }

    /**
     * 按号别 ID 取已启用的号别与标准价（手排 S020、智能生成 S021、发布复核 S022 共用）。
     * 号别不存在、已逻辑删除、已停用或价格非法时抛出 422 / 44008。
     */
    public RegistrationLevel requireEnabledById(Long registrationLevelId) {
        if (registrationLevelId == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "号别 ID 不能为空");
        }
        RegistrationLevel level = registrationLevelMapper.selectById(registrationLevelId);
        if (level == null || Boolean.TRUE.equals(level.getDeleted()) || level.getStatus() != EnableStatus.ENABLED) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "号别不存在或已停用，不能用于排班");
        }
        if (level.getRegistrationFee() == null || level.getRegistrationFee().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "号别标准挂号费配置无效");
        }
        return level;
    }

    /**
     * 按号别编码取已启用的号别与标准价（供导入校验/提交复用）。
     */
    public RegistrationLevel requireEnabledByCode(String levelCode) {
        if (levelCode == null || levelCode.isBlank()) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "号别编码不能为空");
        }
        RegistrationLevel level = registrationLevelMapper.selectOne(Wrappers.<RegistrationLevel>lambdaQuery()
                .eq(RegistrationLevel::getLevelCode, levelCode.strip())
                .eq(RegistrationLevel::getDeleted, false));
        if (level == null || level.getStatus() != EnableStatus.ENABLED) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "号别编码不存在或已停用：" + levelCode);
        }
        if (level.getRegistrationFee() == null || level.getRegistrationFee().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_CONFLICT, "号别标准挂号费配置无效：" + levelCode);
        }
        return level;
    }

    private RegistrationLevel requireEntity(Long id) {
        if (id == null) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        RegistrationLevel entity = registrationLevelMapper.selectById(id);
        if (entity == null || Boolean.TRUE.equals(entity.getDeleted())) {
            throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        }
        return entity;
    }

    private void ensureCodeAvailable(String code, Long selfId) {
        RegistrationLevel existing = registrationLevelMapper.selectOne(Wrappers.<RegistrationLevel>lambdaQuery()
                .eq(RegistrationLevel::getLevelCode, code));
        if (existing != null && !existing.getId().equals(selfId)) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        }
    }

    private record NormalizedLevel(String levelCode, String name, BigDecimal fee, String description, int sortOrder) {
    }

    private static NormalizedLevel normalize(LevelSaveRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        String code = request.levelCode() == null ? "" : request.levelCode().strip();
        if (code.isEmpty() || code.length() > 32) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        String name = request.registrationLevelName() == null ? "" : request.registrationLevelName().strip();
        if (name.isEmpty() || name.length() > 50) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        if (request.registrationFee() == null || request.registrationFee().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        BigDecimal fee = request.registrationFee().setScale(2, RoundingMode.HALF_UP);
        if (fee.compareTo(BigDecimal.ZERO) <= 0 || fee.precision() - fee.scale() > 8) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        String desc = trimToNull(request.description());
        if (desc != null && desc.length() > 255) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        int sortOrder = request.sortOrder() == null ? 0 : request.sortOrder();
        return new NormalizedLevel(code, name, fee, desc, sortOrder);
    }

    private static void apply(RegistrationLevel entity, NormalizedLevel input) {
        entity.setLevelCode(input.levelCode());
        entity.setRegistrationLevelName(input.name());
        entity.setRegistrationFee(input.fee());
        entity.setDescription(input.description());
        entity.setSortOrder(input.sortOrder());
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static LevelView toView(RegistrationLevel entity) {
        return new LevelView(
                entity.getId(),
                entity.getLevelCode(),
                entity.getRegistrationLevelName(),
                entity.getRegistrationFee(),
                entity.getDescription(),
                entity.getSortOrder(),
                entity.getStatus()
        );
    }
}
