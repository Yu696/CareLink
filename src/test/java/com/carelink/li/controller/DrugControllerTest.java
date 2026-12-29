package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DrugListResponse;
import com.carelink.li.dto.DrugView;
import com.carelink.li.dto.InteractionCheckResponse;
import com.carelink.li.dto.InteractionItem;
import com.carelink.li.dto.ShortageItem;
import com.carelink.li.dto.StockCheckRequest;
import com.carelink.li.dto.StockCheckResponse;
import com.carelink.li.dto.UncheckedPair;
import com.carelink.li.service.DrugService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"DB_PASSWORD=unit-test-only", "CARELINK_LI_INBOUND_SERVICE_TOKEN=drug-test-token"})
@AutoConfigureMockMvc
class DrugControllerTest {

    private static final String ISO_TIME = "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z";
    private static final String SERVICE_TOKEN = "drug-test-token";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private DrugService drugService;

    private static final DrugView AMOXICILLIN = new DrugView("5", "阿莫西林胶囊", "0.25g*24粒",
            new BigDecimal("18.50"), new BigDecimal("120.000"), "PENICILLIN", "DRUG-AMX", "盒",
            "示例制药", new BigDecimal("20.000"), "青霉素过敏者禁用", true);

    @Test
    void listReturnsUnifiedEnvelopeAndEchoesRequestId() throws Exception {
        when(drugService.listDrugs("阿莫")).thenReturn(new DrugListResponse(List.of(AMOXICILLIN)));

        mockMvc.perform(get("/internal/li/v1/drugs").header("X-Service-Token", SERVICE_TOKEN)
                        .param("keyword", "阿莫")
                        .header("X-Request-Id", "trace-list-0001"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", "trace-list-0001"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("操作成功"))
                .andExpect(jsonPath("$.traceId").value("trace-list-0001"))
                .andExpect(jsonPath("$.timestamp").value(matchesPattern(ISO_TIME)))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].drugId").value("5"))
                .andExpect(jsonPath("$.data.items[0].drugName").value("阿莫西林胶囊"))
                .andExpect(jsonPath("$.data.items[0].drugFormat").value("0.25g*24粒"))
                .andExpect(jsonPath("$.data.items[0].drugPrice").value(18.5))
                .andExpect(jsonPath("$.data.items[0].stockQuantity").value(120.0))
                .andExpect(jsonPath("$.data.items[0].substituteGroup").value("PENICILLIN"));

        verify(drugService).listDrugs("阿莫");
    }

    @Test
    void listWorksWithoutKeywordAndGeneratesTraceIdWhenMissing() throws Exception {
        when(drugService.listDrugs(null)).thenReturn(new DrugListResponse(List.of()));

        MvcResult result = mockMvc.perform(get("/internal/li/v1/drugs")
                        .header("X-Service-Token", SERVICE_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.traceId").isString())
                .andReturn();

        String responseTrace = (String) com.jayway.jsonpath.JsonPath.read(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.traceId");
        assertThat(responseTrace).isNotBlank();
        assertThat(result.getResponse().getHeader("X-Request-Id")).isEqualTo(responseTrace);
        verify(drugService).listDrugs(null);
    }

    @Test
    void invalidIncomingRequestIdIsReplacedAndResponseStillCarriesTraceId() throws Exception {
        mockMvc.perform(get("/internal/li/v1/drugs/5").header("X-Service-Token", SERVICE_TOKEN)
                        .header("X-Request-Id", "bad id with spaces"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Request-Id"))
                .andExpect(jsonPath("$.traceId").value(matchesPattern("[a-f0-9\\-]{36}")));
    }

    @Test
    void getDrugReturnsDataDirectly() throws Exception {
        when(drugService.getDrug("5")).thenReturn(AMOXICILLIN);

        mockMvc.perform(get("/internal/li/v1/drugs/5").header("X-Service-Token", SERVICE_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.drugId").value("5"))
                .andExpect(jsonPath("$.data.drugName").value("阿莫西林胶囊"))
                .andExpect(jsonPath("$.data.stockQuantity").value(120.0));
    }

    @Test
    void businessNotFoundIsMappedToHttp404AndBodyCode404() throws Exception {
        when(drugService.getDrug("999")).thenThrow(
                new BizException(ErrorCode.NOT_FOUND, "药品不存在或已停用: 999"));

        mockMvc.perform(get("/internal/li/v1/drugs/999").header("X-Service-Token", SERVICE_TOKEN)
                        .header("X-Request-Id", "trace-404"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value("药品不存在或已停用: 999"))
                .andExpect(jsonPath("$.data").value(nullValue()))
                .andExpect(jsonPath("$.traceId").value("trace-404"))
                .andExpect(jsonPath("$.timestamp").value(matchesPattern(ISO_TIME)));
    }

    @Test
    void invalidDrugIdIsMappedToHttp400() throws Exception {
        when(drugService.getDrug("abc")).thenThrow(new BizException(ErrorCode.INVALID, "drugId 格式不正确: abc"));

        mockMvc.perform(get("/internal/li/v1/drugs/abc").header("X-Service-Token", SERVICE_TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("drugId 格式不正确: abc"));
    }

    @Test
    void stockCheckBindsJsonAndReturnsShortageContract() throws Exception {
        when(drugService.checkStock(any())).thenReturn(new StockCheckResponse(false,
                List.of(new ShortageItem("7", "布洛芬缓释胶囊", new BigDecimal("10"), new BigDecimal("8.000")))));

        mockMvc.perform(post("/internal/li/v1/drugs/stock-check")
                        .header("X-Service-Token", SERVICE_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"drugId\":\"7\",\"drugNumber\":10}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.enough").value(false))
                .andExpect(jsonPath("$.data.shortageItems.length()").value(1))
                .andExpect(jsonPath("$.data.shortageItems[0].drugId").value("7"))
                .andExpect(jsonPath("$.data.shortageItems[0].drugName").value("布洛芬缓释胶囊"))
                .andExpect(jsonPath("$.data.shortageItems[0].drugNumber").value(10))
                .andExpect(jsonPath("$.data.shortageItems[0].stockQuantity").value(8.0));

        ArgumentCaptor<StockCheckRequest> captor = ArgumentCaptor.forClass(StockCheckRequest.class);
        verify(drugService).checkStock(captor.capture());
        assertThat(captor.getValue().items()).hasSize(1);
        assertThat(captor.getValue().items().get(0).drugId()).isEqualTo("7");
        assertThat(captor.getValue().items().get(0).drugNumber()).isEqualByComparingTo("10");
    }

    @Test
    void stockCheckEmptyBodyReachesServiceWhichRejectsIt() throws Exception {
        when(drugService.checkStock(null)).thenThrow(new BizException(ErrorCode.INVALID, "items 不能为空"));

        mockMvc.perform(post("/internal/li/v1/drugs/stock-check").header("X-Service-Token", SERVICE_TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("items 不能为空"));
    }

    @Test
    void malformedJsonIsMappedToHttp400() throws Exception {
        mockMvc.perform(post("/internal/li/v1/drugs/stock-check")
                        .header("X-Service-Token", SERVICE_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":["))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("请求参数有误"));
    }

    @Test
    void interactionCheckReturnsUncheckedFlagAndDetails() throws Exception {
        when(drugService.checkInteractions(any())).thenReturn(new InteractionCheckResponse(
                true,
                List.of(new UncheckedPair("5", "6")),
                List.of(new InteractionItem("5", "阿莫西林胶囊", "7", "布洛芬缓释胶囊", "MILD", "需观察"))));

        mockMvc.perform(post("/internal/li/v1/drugs/interaction-check")
                        .header("X-Service-Token", SERVICE_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"drugIds\":[\"5\",\"6\",\"7\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.unchecked").value(true))
                .andExpect(jsonPath("$.data.uncheckedPairs[0].drugIdA").value("5"))
                .andExpect(jsonPath("$.data.uncheckedPairs[0].drugIdB").value("6"))
                .andExpect(jsonPath("$.data.interactions[0].drugIdA").value("5"))
                .andExpect(jsonPath("$.data.interactions[0].drugNameB").value("布洛芬缓释胶囊"))
                .andExpect(jsonPath("$.data.interactions[0].severity").value("MILD"));
    }

    @Test
    void unknownPathReturnsUnified404() throws Exception {
        mockMvc.perform(get("/internal/li/v1/no-such-endpoint"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    @Test
    void unsupportedMethodReturnsUnified405() throws Exception {
        mockMvc.perform(delete("/internal/li/v1/drugs"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value(405))
                .andExpect(jsonPath("$.message").value("请求方法不支持"));
    }

    @Test
    void internalDrugEndpointsRequireServiceTokenHeaderNotLegacyBearer() throws Exception {
        mockMvc.perform(get("/internal/li/v1/drugs"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
        mockMvc.perform(get("/internal/li/v1/drugs")
                        .header("Authorization", "Bearer " + SERVICE_TOKEN))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
        verifyNoInteractions(drugService);
    }

    @Test
    void unexpectedExceptionDoesNotLeakInternalMessage() throws Exception {
        when(drugService.getDrug("500")).thenThrow(new IllegalStateException("secret-sql-and-stack"));

        String body = mockMvc.perform(get("/internal/li/v1/drugs/500")
                        .header("X-Service-Token", SERVICE_TOKEN))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("服务处理失败"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain("secret-sql-and-stack");
    }

    @Test
    void dataAccessFailureIsReportedAsUnavailableWithoutDatabaseDetails() throws Exception {
        when(drugService.getDrug("503")).thenThrow(new DataAccessResourceFailureException("jdbc password=leak"));

        String body = mockMvc.perform(get("/internal/li/v1/drugs/503")
                        .header("X-Service-Token", SERVICE_TOKEN))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(503))
                .andExpect(jsonPath("$.message").value("服务暂时不可用"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain("jdbc password=leak");
    }
}
