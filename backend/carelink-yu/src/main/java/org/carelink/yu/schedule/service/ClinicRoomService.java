package org.carelink.yu.schedule.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.yu.medicalstaff.DepartmentService;
import org.carelink.yu.schedule.dto.RoomSaveRequest;
import org.carelink.yu.schedule.dto.RoomView;
import org.carelink.yu.schedule.entity.ClinicRoom;
import org.carelink.yu.schedule.entity.Schedule;
import org.carelink.yu.schedule.enums.EnableStatus;
import org.carelink.yu.schedule.mapper.ClinicRoomMapper;
import org.carelink.yu.schedule.mapper.ScheduleMapper;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 诊室管理服务（S001～S004）。
 */
@Service
@RequiredArgsConstructor
public class ClinicRoomService {

    private final ClinicRoomMapper clinicRoomMapper;
    private final ScheduleMapper scheduleMapper;
    private final DepartmentService departmentService;

    /** S001：查询诊室列表，按 sortOrder、id 升序。 */
    public List<RoomView> list(Long departmentId, EnableStatus status, String keyword) {
        var query = Wrappers.<ClinicRoom>lambdaQuery()
                .eq(departmentId != null, ClinicRoom::getDepartmentId, departmentId)
                .eq(status != null, ClinicRoom::getStatus, status)
                .orderByAsc(ClinicRoom::getSortOrder)
                .orderByAsc(ClinicRoom::getId);
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.strip();
            query.and(q -> q.like(ClinicRoom::getName, kw).or().like(ClinicRoom::getCode, kw));
        }
        return clinicRoomMapper.selectList(query).stream().map(ClinicRoomService::toView).toList();
    }

    /** S002：新增诊室，初始 ENABLED；科室内编码唯一。 */
    @Transactional
    public RoomView create(RoomSaveRequest request) {
        NormalizedRoom input = normalize(request);
        requireEnabledDepartment(input.departmentId());
        ensureCodeAvailable(input.departmentId(), input.code(), null);

        ClinicRoom entity = new ClinicRoom();
        apply(entity, input);
        entity.setStatus(EnableStatus.ENABLED);
        try {
            clinicRoomMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "同一科室内诊室编码已存在");
        }
        return toView(requireEntity(entity.getId()));
    }

    /** S003：更新诊室；已被排班引用的诊室不可更换科室。 */
    @Transactional
    public RoomView update(Long roomId, RoomSaveRequest request) {
        ClinicRoom entity = requireEntity(roomId);
        NormalizedRoom input = normalize(request);
        if (!Objects.equals(entity.getDepartmentId(), input.departmentId())) {
            long refCount = scheduleMapper.selectCount(Wrappers.<Schedule>lambdaQuery()
                    .eq(Schedule::getRoomId, roomId));
            if (refCount > 0) {
                throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "已被排班引用的诊室不可更换科室");
            }
            requireEnabledDepartment(input.departmentId());
        }
        ensureCodeAvailable(input.departmentId(), input.code(), roomId);

        apply(entity, input);
        try {
            clinicRoomMapper.updateById(entity);
        } catch (DuplicateKeyException e) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "同一科室内诊室编码已存在");
        }
        return toView(requireEntity(roomId));
    }

    /** S004：启停诊室，返回最新诊室视图。 */
    @Transactional
    public RoomView updateStatus(Long roomId, EnableStatus status) {
        if (status == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "status 不能为空");
        }
        ClinicRoom entity = requireEntity(roomId);
        if (entity.getStatus() != status) {
            entity.setStatus(status);
            clinicRoomMapper.updateById(entity);
        }
        return toView(entity);
    }

    private ClinicRoom requireEntity(Long roomId) {
        if (roomId == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "roomId 不能为空");
        }
        ClinicRoom room = clinicRoomMapper.selectById(roomId);
        if (room == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "诊室不存在");
        }
        return room;
    }

    private void requireEnabledDepartment(Long departmentId) {
        try {
            DepartmentService.DepartmentView dept = departmentService.get(departmentId);
            if (!DepartmentService.ENABLED.equals(dept.status())) {
                throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "所属科室已停用");
            }
        } catch (BusinessException e) {
            throw new ScheduleException(ScheduleErrorCode.UNPROCESSABLE, "所属科室不存在");
        }
    }

    private void ensureCodeAvailable(Long departmentId, String code, Long selfId) {
        ClinicRoom existing = clinicRoomMapper.selectOne(Wrappers.<ClinicRoom>lambdaQuery()
                .eq(ClinicRoom::getDepartmentId, departmentId)
                .eq(ClinicRoom::getCode, code));
        if (existing != null && !existing.getId().equals(selfId)) {
            throw new ScheduleException(ScheduleErrorCode.SCHEDULE_DUPLICATE, "同一科室内诊室编码已存在");
        }
    }

    private record NormalizedRoom(Long departmentId, String code, String name, String location,
                                  int sortOrder, String remark) {
    }

    private static NormalizedRoom normalize(RoomSaveRequest request) {
        if (request == null || request.departmentId() == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "departmentId 不能为空");
        }
        String code = request.code() == null ? "" : request.code().strip();
        if (code.isEmpty() || code.length() > 32) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "诊室编码长度须为 1～32");
        }
        String name = request.name() == null ? "" : request.name().strip();
        if (name.isEmpty() || name.length() > 100) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "诊室名称长度须为 1～100");
        }
        String location = trimToNull(request.location());
        if (location != null && location.length() > 200) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "诊室位置长度不能超过 200");
        }
        String remark = trimToNull(request.remark());
        if (remark != null && remark.length() > 500) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "备注长度不能超过 500");
        }
        int sortOrder = request.sortOrder() == null ? 0 : request.sortOrder();
        return new NormalizedRoom(request.departmentId(), code, name, location, sortOrder, remark);
    }

    private static void apply(ClinicRoom entity, NormalizedRoom input) {
        entity.setDepartmentId(input.departmentId());
        entity.setCode(input.code());
        entity.setName(input.name());
        entity.setLocation(input.location());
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

    public static RoomView toView(ClinicRoom entity) {
        return new RoomView(
                entity.getId(),
                entity.getDepartmentId(),
                entity.getCode(),
                entity.getName(),
                entity.getLocation(),
                entity.getSortOrder(),
                entity.getStatus(),
                entity.getRemark()
        );
    }
}
