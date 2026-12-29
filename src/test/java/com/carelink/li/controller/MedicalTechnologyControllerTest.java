package com.carelink.li.controller;

import com.carelink.li.common.GlobalExceptionHandler;
import com.carelink.li.common.TraceFilter;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.entity.MedicalTechnology;
import com.carelink.li.mapper.MedicalTechnologyMapper;
import com.carelink.li.mapper.TechEquipmentRelMapper;
import com.carelink.li.mapper.TechEquipmentRelMapper.EquipmentCount;
import com.carelink.li.service.MedicalTechnologyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MedicalTechnologyControllerTest {
    private static final String PATH = "/internal/li/v1/medical-technologies";
    private final String token = UUID.randomUUID().toString();
    private final MedicalTechnologyMapper catalog = mock(MedicalTechnologyMapper.class);
    private final TechEquipmentRelMapper relations = mock(TechEquipmentRelMapper.class);
    private final MedicalTechnologyService service = new MedicalTechnologyService(catalog, relations);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new MedicalTechnologyController(service, new InternalServiceAuth(token)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceFilter())
                .defaultRequest(get("/").header("X-Service-Token", token))
                .build();
    }

    private MedicalTechnology technology(long id, boolean enabled) {
        MedicalTechnology t = new MedicalTechnology();
        t.setId(id);
        t.setTechName("胸部CT平扫");
        t.setTechType("CHECK");
        t.setTechPrice(new BigDecimal("280.00"));
        t.setRequiredEquipType("CT");
        t.setDepartmentId(20L);
        t.setEnabled(enabled);
        return t;
    }

    @Test
    void listBatchesCountsAndKeepsUnavailableItems() throws Exception {
        when(catalog.countCatalog(null, null, true)).thenReturn(3L);
        when(catalog.findPage(null, null, true, 0, 20))
                .thenReturn(List.of(technology(1, true), technology(2, true), technology(3, true)));
        when(relations.countEquipment(List.of(1L, 2L, 3L)))
                .thenReturn(List.of(new EquipmentCount(1L, 3, 2, 1), new EquipmentCount(2L, 2, 2, 0)));
        mvc.perform(get(PATH).header("X-Request-Id", "cat-list"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.traceId").value("cat-list"))
                .andExpect(jsonPath("$.data.page").value(1)).andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.items.length()").value(3))
                .andExpect(jsonPath("$.data.items[0].orderable").value(true))
                .andExpect(jsonPath("$.data.items[0].unavailableReason").value(nullValue()))
                .andExpect(jsonPath("$.data.items[1].enabled").value(true))
                .andExpect(jsonPath("$.data.items[1].orderable").value(false))
                .andExpect(jsonPath("$.data.items[1].unavailableReason").value("ALL_EQUIPMENT_MAINTENANCE"))
                .andExpect(jsonPath("$.data.items[2].unavailableReason").value("NO_EQUIPMENT"));
        verify(relations).countEquipment(List.of(1L, 2L, 3L));
        verifyNoMoreInteractions(relations);
    }

    @Test
    void distinguishesOffDutyAndMixedUnavailability() throws Exception {
        when(catalog.selectById(35L)).thenReturn(technology(35, true));
        when(relations.countEquipment(List.of(35L)))
                .thenReturn(List.of(new EquipmentCount(35L, 2, 0, 0)))
                .thenReturn(List.of(new EquipmentCount(35L, 2, 1, 0)));
        mvc.perform(get(PATH + "/35")).andExpect(jsonPath("$.data.orderable").value(false))
                .andExpect(jsonPath("$.data.unavailableReason").value("ALL_OFF_DUTY"));
        mvc.perform(get(PATH + "/35")).andExpect(jsonPath("$.data.orderable").value(false))
                .andExpect(jsonPath("$.data.unavailableReason").value("ALL_UNAVAILABLE"));
    }

    @Test
    void detailRechecksAfterListAndDoesNotExposeDevices() throws Exception {
        var t = technology(35, true);
        when(catalog.countCatalog(null, null, true)).thenReturn(1L);
        when(catalog.findPage(null, null, true, 0, 20)).thenReturn(List.of(t));
        when(catalog.selectById(35L)).thenReturn(t);
        when(relations.countEquipment(List.of(35L)))
                .thenReturn(List.of(new EquipmentCount(35L, 2, 1, 1)))
                .thenReturn(List.of(new EquipmentCount(35L, 2, 2, 0)));
        mvc.perform(get(PATH)).andExpect(jsonPath("$.data.items[0].orderable").value(true));
        mvc.perform(get(PATH + "/35")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.medicalTechnologyId").value("35"))
                .andExpect(jsonPath("$.data.departmentId").value("20"))
                .andExpect(jsonPath("$.data.techName").value("胸部CT平扫"))
                .andExpect(jsonPath("$.data.techPrice").value(280.0))
                .andExpect(jsonPath("$.data.requiredEquipType").value("CT"))
                .andExpect(jsonPath("$.data.techType").value("CHECK"))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.orderable").value(false))
                .andExpect(jsonPath("$.data.unavailableReason").value("ALL_EQUIPMENT_MAINTENANCE"))
                .andExpect(jsonPath("$.data.equipState").doesNotExist())
                .andExpect(jsonPath("$.data.onDuty").doesNotExist());
    }

    @Test
    void disabledTakesPriorityAndSupportsFilters() throws Exception {
        var disabled = technology(1, false);
        when(catalog.countCatalog("CHECK", "CT", false)).thenReturn(4L);
        when(catalog.findPage("CHECK", "CT", false, 3, 3)).thenReturn(List.of(disabled));
        when(catalog.selectById(1L)).thenReturn(disabled);
        mvc.perform(get(PATH).param("techType","CHECK").param("keyword"," CT ")
                        .param("enabled","false").param("page","2").param("size","3"))
                .andExpect(jsonPath("$.data.total").value(4))
                .andExpect(jsonPath("$.data.items[0].unavailableReason").value("DISABLED"));
        mvc.perform(get(PATH + "/1")).andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.orderable").value(false))
                .andExpect(jsonPath("$.data.unavailableReason").value("DISABLED"));
        verifyNoInteractions(relations);
    }

    @Test
    void emptyPagePreservesTotal() throws Exception {
        when(catalog.countCatalog("INSPECTION", null, true)).thenReturn(1L);
        mvc.perform(get(PATH + "?page=2147483647&size=100&techType=INSPECTION"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items").isEmpty());
        verifyNoInteractions(relations);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/0", "/-1", "/abc", "?page=0", "?size=0", "?size=101",
            "?page=a", "?techType=INVALID", "?enabled=maybe"})
    void rejectsInvalidInput(String suffix) throws Exception {
        mvc.perform(get(PATH + suffix)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        verifyNoInteractions(catalog, relations);
    }

    @Test
    void missingProjectIsNotDisabled() throws Exception {
        mvc.perform(get(PATH + "/99")).andExpect(status().isNotFound());
    }

    @Test
    void serviceIdentityIsRequired() throws Exception {
        MockMvc client = MockMvcBuilders.standaloneSetup(
                        new MedicalTechnologyController(service, new InternalServiceAuth(token)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        client.perform(get(PATH)).andExpect(status().isUnauthorized());
        client.perform(get(PATH + "/35").header("X-Service-Token", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(catalog, relations);
    }
}
