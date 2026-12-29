package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.dto.EquipmentAdmin.*;
import com.carelink.li.entity.MedicalEquipment;
import com.carelink.li.mapper.*;
import com.carelink.li.port.ExamWorkstationClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EquipmentAdminServiceTest {
    final EquipmentAdminMapper mapper = mock(EquipmentAdminMapper.class);
    final ExamLineMapper line = mock(ExamLineMapper.class);
    final ExamWorkstationClient yu = mock(ExamWorkstationClient.class);
    final EquipmentAdminService service = new EquipmentAdminService(mapper,line,yu,
            new IdempotencyService(mock(IdempotencyRecordMapper.class),new ObjectMapper()),
            mock(PlatformTransactionManager.class), new InternalServiceAuth("reader"));
    final MedicalEquipment row = new MedicalEquipment();

    EquipmentAdminServiceTest() {
        row.setId(11L);
        row.setDepartmentId(20L);
        row.setEquipType("CT");
        row.setEquipState("IDLE");
        row.setEnabled(true);
        row.setDutyDoctorId(31L);
        when(mapper.lock(11L)).thenReturn(row);
        when(yu.equipmentAdmin("auth")).thenReturn(1L);
    }

    @Test void protectsActiveQueue() {
        when(line.load(11L)).thenReturn(1);
        assertThrows(BizException.class, () -> service.enable("auth","a",11,false));
        assertThrows(BizException.class, () -> service.bind("auth","b",11,null));
        assertThrows(BizException.class, () -> service.associate("auth","c",11,35,false));
        verify(mapper,never()).enable(anyLong(),anyBoolean());
        verify(mapper,never()).bind(anyLong(),any());
        verify(mapper,never()).unlink(anyLong(),anyLong());
    }

    @Test void refusesBusyOrIncompatibleDevice() {
        row.setEquipState("BUSY");
        assertThrows(BizException.class, () -> service.enable("auth","a",11,false));
        assertThrows(BizException.class, () -> service.associate("auth","b",11,36,true));
        verify(mapper,never()).link(anyLong(),anyLong(),anyLong());
    }

    @Test void cannotInvalidateExistingProjectMapping() {
        when(mapper.projects(11L)).thenReturn(List.of("35"));
        assertThrows(BizException.class, () -> service.save("auth","a",11L,new Form("20","01","机","US",null,null)));
        assertThrows(BizException.class, () -> service.save("auth","b",11L,new Form("21","01","机","CT",null,null)));
        verify(mapper,never()).edit(anyLong(),any());
    }

    @Test void separateReadCredential() {
        assertThrows(BizException.class, () -> service.requireInternal(null));
        assertThrows(BizException.class, () -> service.requireInternal("Bearer wrong"));
        service.requireInternal("reader");
    }

    @Test void validatesInputAndKey() {
        assertThrows(BizException.class, () -> new Form("20"," ","name","CT",null,null));
        assertThrows(BizException.class, () -> new Form("20","CT","name","CT","x".repeat(33),null));
        assertThrows(BizException.class, () -> new Switch(null));
        assertThrows(BizException.class, () -> service.enable("auth",null,11,false));
        verify(mapper,never()).enable(anyLong(),anyBoolean());
    }
}
