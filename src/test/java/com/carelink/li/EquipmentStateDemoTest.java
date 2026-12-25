package com.carelink.li;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class EquipmentStateDemoTest {

    @Test
    void equipmentStateDemoRuns() {
        assertDoesNotThrow(() -> EquipmentStateDemo.main(new String[0]));
    }
}
