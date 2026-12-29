package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.common.GlobalExceptionHandler;
import com.carelink.li.common.TraceFilter;
import com.carelink.li.config.SiteApiAuthInterceptor;
import com.carelink.li.dto.DrugImportResult;
import com.carelink.li.dto.DrugStockInPage;
import com.carelink.li.dto.DrugStockInRequest;
import com.carelink.li.dto.DrugStockInView;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.service.DrugImportService;
import com.carelink.li.service.DrugService;
import com.carelink.li.service.DrugStockInService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PharmacyDrugControllerTest {

    private final DrugService drugService = mock(DrugService.class);
    private final DrugImportService drugImportService = mock(DrugImportService.class);
    private final DrugStockInService drugStockInService = mock(DrugStockInService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(
                        new PharmacyDrugController(drugService, drugImportService, drugStockInService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceFilter())
                .build();
    }

    @Test
    void importsUploadedExcelAndReturnsImportSummary() throws Exception {
        when(drugImportService.importExcel(any())).thenReturn(
                new DrugImportResult(2, 1, 1, true, List.of()));
        MockMultipartFile file = new MockMultipartFile("file", "drugs.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1, 2, 3});

        mvc.perform(multipart("/api/li/v1/pharmacy-drugs/import").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.imported").value(true))
                .andExpect(jsonPath("$.data.totalRows").value(2))
                .andExpect(jsonPath("$.data.createdCount").value(1))
                .andExpect(jsonPath("$.data.updatedCount").value(1))
                .andExpect(jsonPath("$.data.errors").isEmpty());

        verify(drugImportService).importExcel(any());
    }

    @Test
    void invalidUploadIsMappedToUnified400Response() throws Exception {
        when(drugImportService.importExcel(any())).thenThrow(
                new BizException(ErrorCode.INVALID, "只支持 .xlsx 或 .xls 格式的 Excel 文件"));
        MockMultipartFile file = new MockMultipartFile("file", "drugs.csv", "text/csv", new byte[]{1});

        mvc.perform(multipart("/api/li/v1/pharmacy-drugs/import").file(file))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("只支持 .xlsx 或 .xls 格式的 Excel 文件"));
    }

    @Test
    void stockInUsesSessionPharmacistAndIdempotencyKey() throws Exception {
        SiteAuthDtos.AccountView actor = new SiteAuthDtos.AccountView("41001", "PHARMACY",
                "demo_pharmacy", "测试药房药师", "41", null, List.of("PHARMACIST"), true);
        DrugStockInView view = new DrugStockInView("9001", "5", "DRUG-AMX", "阿莫西林胶囊",
                new BigDecimal("12.5"), new BigDecimal("100"), new BigDecimal("112.5"),
                "B001", LocalDate.of(2027, 1, 31), "到货补货", "41", "测试药房药师",
                Instant.parse("2026-12-29T06:00:00Z"));
        when(drugStockInService.stockIn(eq(41L), eq("测试药房药师"), eq("key-1"), eq("5"),
                any(DrugStockInRequest.class))).thenReturn(view);

        mvc.perform(post("/api/li/v1/pharmacy-drugs/5/stock-in")
                        .requestAttr(SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE, actor)
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":12.500,\"batchNo\":\"B001\"," +
                                "\"expiryDate\":\"2027-01-31\",\"remark\":\"到货补货\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.stockInId").value("9001"))
                .andExpect(jsonPath("$.data.stockBefore").value(100))
                .andExpect(jsonPath("$.data.stockAfter").value(112.5))
                .andExpect(jsonPath("$.data.operatorDoctorId").value("41"));

        verify(drugStockInService).stockIn(41L, "测试药房药师", "key-1", "5",
                new DrugStockInRequest(new BigDecimal("12.500"), "B001", "2027-01-31", "到货补货"));
    }

    @Test
    void stockInRequiresLoggedInPharmacist() throws Exception {
        mvc.perform(post("/api/li/v1/pharmacy-drugs/5/stock-in")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":20}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        SiteAuthDtos.AccountView examDoctor = new SiteAuthDtos.AccountView("31001", "EXAM",
                "demo_exam", "测试检查医生", "31", null, List.of("EXAM_DOCTOR"), true);
        mvc.perform(post("/api/li/v1/pharmacy-drugs/5/stock-in")
                        .requestAttr(SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE, examDoctor)
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":20}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        verifyNoInteractions(drugStockInService);
    }

    @Test
    void stockInWithoutIdempotencyKeyReturnsUnified400() throws Exception {
        SiteAuthDtos.AccountView actor = new SiteAuthDtos.AccountView("41001", "PHARMACY",
                "demo_pharmacy", "测试药房药师", "41", null, List.of("PHARMACIST"), true);
        when(drugStockInService.stockIn(eq(41L), eq("测试药房药师"), eq(null), eq("5"),
                any(DrugStockInRequest.class))).thenThrow(
                new BizException(ErrorCode.INVALID, "Idempotency-Key 必填且长度需为 1～64"));

        mvc.perform(post("/api/li/v1/pharmacy-drugs/5/stock-in")
                        .requestAttr(SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE, actor)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":20}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("Idempotency-Key 必填且长度需为 1～64"));
    }

    @Test
    void stockInsListIsNotShadowedByDrugIdRoute() throws Exception {
        DrugStockInPage page = new DrugStockInPage(List.of(
                new DrugStockInView("9001", "5", "DRUG-AMX", "阿莫西林胶囊",
                        new BigDecimal("20"), new BigDecimal("8"), new BigDecimal("28"),
                        "B001", LocalDate.of(2027, 1, 31), "补货", "41", "测试药房药师",
                        Instant.parse("2026-12-29T06:00:00Z"))), 2, 10, 21);
        when(drugStockInService.list("5", 2, 10)).thenReturn(page);

        mvc.perform(get("/api/li/v1/pharmacy-drugs/stock-ins")
                        .param("drugId", "5")
                        .param("page", "2")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.size").value(10))
                .andExpect(jsonPath("$.data.total").value(21))
                .andExpect(jsonPath("$.data.items[0].stockInId").value("9001"))
                .andExpect(jsonPath("$.data.items[0].stockAfter").value(28));

        verify(drugStockInService).list("5", 2, 10);
    }
}
