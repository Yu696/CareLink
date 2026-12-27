package com.carelink.li;

import com.carelink.li.dto.EquipmentStateQuery;
import com.carelink.li.dto.EquipmentStateResponse;
import com.carelink.li.dto.EquipmentStateUpdateRequest;
import com.carelink.li.entity.MedicalEquipment;
import com.carelink.li.service.MedicalEquipmentStateService;

import java.util.List;

/**
 * 本地校验仪器状态接口：onDuty 与 equipState。
 */
public class EquipmentStateDemo {

    public static void main(String[] args) {
        MedicalEquipmentStateService service = new MedicalEquipmentStateService();

        service.save(equipment(11L, "CT-01", "CT 1号机", "CT", "IDLE", Boolean.TRUE, 31L));
        service.save(equipment(13L, "CT-03", "CT 3号机", "CT", "MAINTENANCE", Boolean.FALSE, null));
        service.save(equipment(14L, "US-01", "超声 1号机", "超声", "IDLE", Boolean.FALSE, null));
        service.setWaitingCount(11L, 2);

        EquipmentStateResponse ct1 = service.getEquipmentState(11L);
        assertTrue(Boolean.TRUE.equals(ct1.getOnDuty()));
        assertTrue(Boolean.TRUE.equals(ct1.getAssignable()));

        EquipmentStateQuery query = new EquipmentStateQuery();
        query.setEquipType("CT");
        List<EquipmentStateResponse> assignable = service.listAssignable(query);
        if (assignable.size() != 1 || !"11".equals(assignable.get(0).getEquipmentId())) {
            throw new IllegalStateException("可分配 CT 仪器过滤失败");
        }

        EquipmentStateUpdateRequest request = new EquipmentStateUpdateRequest();
        request.setOnDuty(Boolean.FALSE);
        request.setRemark("值守医生离岗");
        EquipmentStateResponse offDuty = service.updateEquipmentState(11L, request);
        assertTrue(Boolean.FALSE.equals(offDuty.getOnDuty()));
        assertTrue(Boolean.FALSE.equals(offDuty.getAssignable()));

        System.out.println("equipment state api ok");
        System.out.println("CT-01 onDuty => " + offDuty.getOnDuty());
        System.out.println("assignable CT count after off duty => " + service.listAssignable(query).size());
    }

    private static MedicalEquipment equipment(Long id, String code, String name, String type,
                                              String equipState, Boolean onDuty, Long doctorId) {
        MedicalEquipment equipment = new MedicalEquipment();
        equipment.setId(id);
        equipment.setEquipCode(code);
        equipment.setEquipName(name);
        equipment.setEquipType(type);
        equipment.setEquipState(equipState);
        equipment.setOnDuty(onDuty);
        equipment.setDutyDoctorId(doctorId);
        equipment.setDepartmentId(20L);
        equipment.setEnabled(Boolean.TRUE);
        return equipment;
    }

    private static void assertTrue(boolean value) {
        if (!value) {
            throw new IllegalStateException("assertion failed");
        }
    }
}
