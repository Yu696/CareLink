package com.carelink.li.api;

import com.carelink.li.dto.EquipmentStateQuery;
import com.carelink.li.dto.EquipmentStateResponse;
import com.carelink.li.dto.EquipmentStateUpdateRequest;

import java.util.List;

/**
 * 检查检验仪器状态对外接口。
 * 工作站：/api/li/v1/medical-equipments
 * 跨组内部：/internal/li/v1/medical-equipments
 */
public interface MedicalEquipmentStateApi {

    /**
     * GET /api/li/v1/medical-equipments
     * GET /internal/li/v1/medical-equipments
     */
    List<EquipmentStateResponse> listEquipmentStates(EquipmentStateQuery query);

    /**
     * GET /api/li/v1/medical-equipments/{equipmentId}
     * GET /internal/li/v1/medical-equipments/{equipmentId}
     */
    EquipmentStateResponse getEquipment(Long equipmentId);

    /**
     * GET /api/li/v1/medical-equipments/{equipmentId}/state
     * GET /internal/li/v1/medical-equipments/{equipmentId}/state
     */
    EquipmentStateResponse getEquipmentState(Long equipmentId);

    /**
     * PUT /api/li/v1/medical-equipments/{equipmentId}/state
     * 仅本组工作站可改 onDuty；内部接口只读。
     */
    EquipmentStateResponse updateEquipmentState(Long equipmentId, EquipmentStateUpdateRequest request);

    /**
     * GET /internal/li/v1/medical-equipments/assignable
     * 供分诊读取当前可分配仪器。
     */
    List<EquipmentStateResponse> listAssignable(EquipmentStateQuery query);
}
