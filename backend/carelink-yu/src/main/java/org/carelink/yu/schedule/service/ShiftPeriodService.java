package org.carelink.yu.schedule.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.carelink.yu.schedule.dto.ShiftSaveRequest;
import org.carelink.yu.schedule.dto.ShiftView;
import org.carelink.yu.schedule.entity.ShiftPeriod;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.mapper.ShiftPeriodMapper;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalTime;
import java.util.List;

/**
 * 班次模板管理服务（S005～S008）。
 */
@Service
@RequiredArgsConstructor
public class ShiftPeriodService {

    private final ShiftPeriodMapper shiftPeriodMapper;

    /** S005：查询班次模板列表，按 sortOrder、id 升序。 */
    public List<ShiftView> list(EnableStatus status) {
        var query = Wrappers.<ShiftPeriod>lambdaQuery()
                .eq(status != null, ShiftPeriod::getStatus, status)
                .orderByAsc(ShiftPeriod::getSortOrder)
                .orderByAsc(ShiftPeriod::getId);
        return shiftPeriodMapper.selectList(query).stream().map(ShiftPeriodService::toView).toList();
    }

    /** S006：新增班次模板，初始 ENABLED；编码唯一。 */
    @Transactional
    public ShiftView create(ShiftSaveRequest request) {
        NormalizedShift input = normalize(request);
        ensureCodeAvailable(input.code(), null);

        ShiftPeriod entity = new ShiftPeriod();
        apply(entity, input);
        entity.setStatus(EnableStatus.ENABLED);
        try {
            shiftPeriodMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "班次编码已存在");
        }
        return toView(requireEntity(entity.getId()));
    }

    /** S007：更新班次模板（不改状态）。 */
    @Transactional
    public ShiftView update(Long shiftPeriodId, ShiftSaveRequest request) {
        ShiftPeriod entity = requireEntity(shiftPeriodId);
        NormalizedShift input = normalize(request);
        ensureCodeAvailable(input.code(), shiftPeriodId);

        apply(entity, input);
        try {
            shiftPeriodMapper.updateById(entity);
        } catch (DuplicateKeyException e) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "班次编码已存在");
        }
        return toView(requireEntity(shiftPeriodId));
    }

    /** S008：启停班次模板。 */
    @Transactional
    public ShiftView updateStatus(Long shiftPeriodId, EnableStatus status) {
        if (status == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "status 不能为空");
        }
        ShiftPeriod entity = requireEntity(shiftPeriodId);
        if (entity.getStatus() != status) {
            entity.setStatus(status);
            shiftPeriodMapper.updateById(entity);
        }
        return toView(entity);
    }

    private ShiftPeriod requireEntity(Long shiftPeriodId) {
        if (shiftPeriodId == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "shiftPeriodId 不能为空");
        }
        ShiftPeriod entity = shiftPeriodMapper.selectById(shiftPeriodId);
        if (entity == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "班次模板不存在");
        }
        return entity;
    }

    private void ensureCodeAvailable(String code, Long selfId) {
        ShiftPeriod existing = shiftPeriodMapper.selectOne(Wrappers.<ShiftPeriod>lambdaQuery()
                .eq(ShiftPeriod::getCode, code));
        if (existing != null && !existing.getId().equals(selfId)) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "班次编码已存在");
        }
    }

    private record NormalizedShift(String code, String name, LocalTime startTime, LocalTime endTime,
                                   boolean crossDay, int sortOrder, String remark) {
    }

    private static NormalizedShift normalize(ShiftSaveRequest request) {
        if (request == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "请求体不能为空");
        }
        String code = request.code() == null ? "" : request.code().strip();
        if (code.isEmpty() || code.length() > 32) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "班次编码长度须为 1～32");
        }
        String name = request.name() == null ? "" : request.name().strip();
        if (name.isEmpty() || name.length() > 100) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "班次名称长度须为 1～100");
        }
        if (request.startTime() == null || request.endTime() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "startTime 和 endTime 不能为空");
        }
        boolean crossDay = Boolean.TRUE.equals(request.crossDay());
        if (!crossDay && !request.endTime().isAfter(request.startTime())) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "非跨日班次结束时间必须晚于开始时间");
        }
        String remark = trimToNull(request.remark());
        if (remark != null && remark.length() > 500) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "备注长度不能超过 500");
        }
        int sortOrder = request.sortOrder() == null ? 0 : request.sortOrder();
        return new NormalizedShift(code, name, request.startTime(), request.endTime(), crossDay, sortOrder, remark);
    }

    private static void apply(ShiftPeriod entity, NormalizedShift input) {
        entity.setCode(input.code());
        entity.setName(input.name());
        entity.setStartTime(input.startTime());
        entity.setEndTime(input.endTime());
        entity.setCrossDay(input.crossDay());
        entity.setSortOrder(input.sortOrder());
        entity.setRemark(input.remark());
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static ShiftView toView(ShiftPeriod entity) {
        return new ShiftView(
                entity.getId(),
                entity.getCode(),
                entity.getName(),
                entity.getStartTime(),
                entity.getEndTime(),
                entity.getCrossDay(),
                entity.getSortOrder(),
                entity.getStatus(),
                entity.getRemark()
        );
    }
}
