package com.carelink.li;

import com.carelink.li.dto.EquipmentStateQuery;
import com.carelink.li.dto.EquipmentStateResponse;
import com.carelink.li.dto.EquipmentStateUpdateRequest;
import com.carelink.li.entity.MedicalEquipment;
import com.carelink.li.enums.EquipmentWorkState;
import com.carelink.li.service.MedicalEquipmentStateService;

import java.util.List;

/**
 * 本地校验仪器状态接口：可用 / 未在岗 / 维修。
 */
public class EquipmentStateDemo {

    public static void main(String[] args) {
        MedicalEquipmentStateService service = new MedicalEquipmentStateService();

        service.save(equipment(11L, "CT-01", "CT 1号机", "CT", "IDLE", EquipmentWorkState.AVAILABLE, 31L));
        service.save(equipment(13L, "CT-03", "CT 3号机", "CT", "MAINTENANCE", EquipmentWorkState.MAINTENANCE, null));
        service.save(equipment(14L, "US-01", "超声 1号机", "超声", "IDLE", EquipmentWorkState.OFF_DUTY, null));
        service.setWaitingCount(11L, 2);

        EquipmentStateResponse ct1 = service.getEquipmentState(11L);
        assertEqual("AVAILABLE", ct1.getState());
        assertEqual("可用", ct1.getStateLabel());
        assertTrue(Boolean.TRUE.equals(ct1.getAssignable()));

        EquipmentStateQuery query = new EquipmentStateQuery();
        query.setEquipType("CT");
        List<EquipmentStateResponse> assignable = service.listAssignable(query);
        if (assignable.size() != 1 || !"11".equals(assignable.get(0).getEquipmentId())) {
            throw new IllegalStateException("可分配 CT 仪器过滤失败");
        }

        EquipmentStateUpdateRequest request = new EquipmentStateUpdateRequest();
        request.setState("MAINTENANCE");
        request.setRemark("球管保养");
        EquipmentStateResponse maintained = service.updateEquipmentState(11L, request);
        assertEqual("MAINTENANCE", maintained.getState());
        assertEqual("维修", maintained.getStateLabel());
        assertEqual("MAINTENANCE", maintained.getEquipState());
        assertTrue(Boolean.FALSE.equals(maintained.getAssignable()));

        System.out.println("equipment state api ok");
        System.out.println("CT-01 => " + maintained.getState() + " / " + maintained.getStateLabel());
        System.out.println("assignable CT count after maintain => " + service.listAssignable(query).size());
    }

    private static MedicalEquipment equipment(Long id, String code, String name, String type,
                                              String equipState, EquipmentWorkState state, Long doctorId) {
        MedicalEquipment equipment = new MedicalEquipment();
        equipment.setId(id);
        equipment.setEquipCode(code);
        equipment.setEquipName(name);
        equipment.setEquipType(type);
        equipment.setEquipState(equipState);
        equipment.setState(state);
        equipment.setDutyDoctorId(doctorId);
        equipment.setDepartmentId(20L);
        equipment.setEnabled(Boolean.TRUE);
        return equipment;
    }

    private static void assertEqual(String expected, String actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new IllegalStateException("expected " + expected + " but was " + actual);
        }
    }

    private static void assertTrue(boolean value) {
        if (!value) {
            throw new IllegalStateException("assertion failed");
        }
    }
}
