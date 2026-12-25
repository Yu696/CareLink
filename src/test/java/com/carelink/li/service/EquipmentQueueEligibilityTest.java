package com.carelink.li.service;

import com.carelink.li.dto.EquipmentStateQuery;
import com.carelink.li.entity.MedicalEquipment;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EquipmentQueueEligibilityTest {
    private MedicalEquipment device(long id, String state) {
        var equipment = new MedicalEquipment();
        equipment.setId(id);
        equipment.setEnabled(true);
        equipment.setOnDuty(true);
        equipment.setEquipType("CT");
        equipment.setEquipState(state);
        return equipment;
    }

    @Test
    void allMaintenanceCannotReceivePatients() {
        var service = new MedicalEquipmentStateService();
        service.save(device(1, "MAINTENANCE"));
        service.save(device(2, "MAINTENANCE"));
        assertTrue(service.listAssignable(new EquipmentStateQuery()).isEmpty());
    }

    @Test
    void busyWithWaitingPatientsStillAcceptsQueueWhileMaintenanceDoesNot() {
        var service = new MedicalEquipmentStateService();
        service.save(device(1, "MAINTENANCE"));
        service.save(device(2, "BUSY"));
        service.setWaitingCount(2L, 4);
        var candidates = service.listAssignable(new EquipmentStateQuery());
        assertEquals(1, candidates.size());
        assertEquals("2", candidates.getFirst().getEquipmentId());
    }

    @Test
    void allBusyStillAcceptQueueWhenOnDuty() {
        var service = new MedicalEquipmentStateService();
        service.save(device(1, "BUSY"));
        service.save(device(2, "BUSY"));
        assertEquals(2, service.listAssignable(new EquipmentStateQuery()).size());
        var offDuty = device(3, "BUSY");
        offDuty.setOnDuty(false);
        assertFalse(offDuty.isAssignable());
    }
}
