package com.carelink.li.service;

import com.carelink.li.api.MedicalEquipmentStateApi;
import com.carelink.li.dto.EquipmentStateQuery;
import com.carelink.li.dto.EquipmentStateResponse;
import com.carelink.li.dto.EquipmentStateUpdateRequest;
import com.carelink.li.entity.MedicalEquipment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 仪器状态接口的本地实现，供工作站和内部查询暴露 onDuty。
 * 接入数据库后，将内存表替换为 Mapper 即可。
 */
public class MedicalEquipmentStateService implements MedicalEquipmentStateApi {

    private final Map<Long, MedicalEquipment> store = new LinkedHashMap<Long, MedicalEquipment>();
    private final Map<Long, Integer> waitingCount = new LinkedHashMap<Long, Integer>();

    public void save(MedicalEquipment equipment) {
        store.put(equipment.getId(), equipment);
    }

    public void setWaitingCount(Long equipmentId, int count) {
        waitingCount.put(equipmentId, count);
    }

    @Override
    public List<EquipmentStateResponse> listEquipmentStates(EquipmentStateQuery query) {
        List<EquipmentStateResponse> result = new ArrayList<EquipmentStateResponse>();
        for (MedicalEquipment equipment : store.values()) {
            if (matches(equipment, query)) {
                result.add(toResponse(equipment));
            }
        }
        return result;
    }

    @Override
    public EquipmentStateResponse getEquipment(Long equipmentId) {
        return toResponse(require(equipmentId));
    }

    @Override
    public EquipmentStateResponse getEquipmentState(Long equipmentId) {
        return toResponse(require(equipmentId));
    }

    @Override
    public EquipmentStateResponse updateEquipmentState(Long equipmentId, EquipmentStateUpdateRequest request) {
        if (request == null || request.getOnDuty() == null) {
            throw new IllegalArgumentException("onDuty 不能为空");
        }
        MedicalEquipment equipment = require(equipmentId);
        equipment.setOnDuty(request.getOnDuty());
        if (Boolean.FALSE.equals(request.getOnDuty())) {
            equipment.setDutyDoctorId(request.getDutyDoctorId());
        } else if (request.getDutyDoctorId() != null) {
            equipment.setDutyDoctorId(request.getDutyDoctorId());
        }
        equipment.setUpdatedAt(Instant.now());
        return toResponse(equipment);
    }

    @Override
    public List<EquipmentStateResponse> listAssignable(EquipmentStateQuery query) {
        EquipmentStateQuery actual = query == null ? new EquipmentStateQuery() : query;
        actual.setAssignableOnly(Boolean.TRUE);
        return listEquipmentStates(actual);
    }

    private MedicalEquipment require(Long equipmentId) {
        MedicalEquipment equipment = store.get(equipmentId);
        if (equipment == null) {
            throw new IllegalArgumentException("仪器不存在: " + equipmentId);
        }
        return equipment;
    }

    private boolean matches(MedicalEquipment equipment, EquipmentStateQuery query) {
        if (query == null) {
            return true;
        }
        if (query.getDepartmentId() != null && !query.getDepartmentId().equals(equipment.getDepartmentId())) {
            return false;
        }
        if (query.getEquipType() != null && !query.getEquipType().equals(equipment.getEquipType())) {
            return false;
        }
        if (query.getOnDuty() != null && !query.getOnDuty().equals(equipment.getOnDuty())) {
            return false;
        }
        if (Boolean.TRUE.equals(query.getAssignableOnly()) && !equipment.isAssignable()) {
            return false;
        }
        return true;
    }

    private EquipmentStateResponse toResponse(MedicalEquipment equipment) {
        EquipmentStateResponse response = new EquipmentStateResponse();
        response.setEquipmentId(equipment.getId() == null ? null : String.valueOf(equipment.getId()));
        response.setEquipCode(equipment.getEquipCode());
        response.setEquipName(equipment.getEquipName());
        response.setEquipType(equipment.getEquipType());
        response.setEquipState(equipment.getEquipState());
        response.setOnDuty(equipment.getOnDuty());
        response.setDutyDoctorId(equipment.getDutyDoctorId() == null ? null : String.valueOf(equipment.getDutyDoctorId()));
        response.setDepartmentId(equipment.getDepartmentId() == null ? null : String.valueOf(equipment.getDepartmentId()));
        response.setServiceZone(equipment.getServiceZone());
        response.setLocation(equipment.getLocation());
        response.setAssignable(equipment.isAssignable());
        Integer count = waitingCount.get(equipment.getId());
        response.setWaitingCount(count == null ? 0 : count);
        return response;
    }
}
