package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DrugView;
import com.carelink.li.dto.InteractionCheckRequest;
import com.carelink.li.dto.InteractionCheckResponse;
import com.carelink.li.dto.PharmacyReviewAiAdvice;
import com.carelink.li.dto.PharmacyReviewAiRequest;
import com.carelink.li.dto.PrescriptionAdviceRequest;
import com.carelink.li.dto.PrescriptionAdviceResponse;
import com.carelink.li.dto.ShortageItem;
import com.carelink.li.dto.StockCheckRequest;
import com.carelink.li.dto.StockCheckResponse;
import com.carelink.li.dto.UncheckedPair;
import com.carelink.li.dto.ref.AllergyView;
import com.carelink.li.entity.AiInvokeLog;
import com.carelink.li.mapper.AiInvokeLogMapper;
import com.carelink.li.mapper.IdempotencyRecordMapper;
import com.carelink.li.port.AllergyQueryPort;
import com.carelink.li.port.PharmacyReviewAiPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PrescriptionAdviceServiceTest {

    private static final String KEY = "advice-key-1";

    @Mock
    private AllergyQueryPort allergyPort;
    @Mock
    private PharmacyReviewAiPort aiPort;
    @Mock
    private DrugService drugService;
    @Mock
    private AiInvokeLogMapper logMapper;
    @Mock
    private IdempotencyRecordMapper recordMapper;

    private PrescriptionAdviceService service;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        service = new PrescriptionAdviceService(allergyPort, aiPort, drugService,
                new AiInvokeLogService(logMapper, objectMapper),
                new IdempotencyService(recordMapper, objectMapper));
    }

    @Test
    void adviseHappyPathCallsAiWithoutWritingPharmacyReview() {
        stubCatalog();
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(allergy("NONE_KNOWN"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(false, List.of(), List.of()));
        when(drugService.checkStock(any(StockCheckRequest.class))).thenReturn(
                new StockCheckResponse(true, List.of()));
        when(aiPort.analyze(any(PharmacyReviewAiRequest.class)))
                .thenReturn(new PharmacyReviewAiAdvice("PASS", "拟开药品与诊断相符，请医生确认后保存", List.of()));

        PrescriptionAdviceResponse response = service.advise(KEY, request("急性咽炎"));

        assertThat(response.aiSuggestion()).isEqualTo("PASS");
        assertThat(response.aiRemark()).contains("请医生确认后保存");
        assertThat(response.allergyFetched()).isTrue();
        assertThat(response.interactionUnchecked()).isFalse();
        assertThat(response.stockEnough()).isTrue();

        ArgumentCaptor<PharmacyReviewAiRequest> aiCaptor = ArgumentCaptor.forClass(PharmacyReviewAiRequest.class);
        verify(aiPort).analyze(aiCaptor.capture());
        assertThat(aiCaptor.getValue().sceneCode()).isEqualTo("PHARMACY_REVIEW");
        assertThat(aiCaptor.getValue().input().diagnoses()).containsExactly("急性咽炎");
        assertThat(aiCaptor.getValue().input().items().get(0).drugName()).isEqualTo("阿莫西林胶囊");
        assertThat(aiCaptor.getValue().input().allergyStatus()).isEqualTo("无已知过敏");

        ArgumentCaptor<AiInvokeLog> logCaptor = ArgumentCaptor.forClass(AiInvokeLog.class);
        verify(logMapper).insert(logCaptor.capture());
        assertThat(logCaptor.getValue().getScene()).isEqualTo("PHARMACY_REVIEW");
        assertThat(logCaptor.getValue().getBizId()).isEqualTo("REG-1001");
        assertThat(logCaptor.getValue().getSuccess()).isTrue();
        verify(allergyPort).getAllergies("88", "1001", "PHARMACY_REVIEW");
    }

    @Test
    void missingDiagnosisIsUncheckedAndNeverCallsAi() {
        stubCatalog();
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(allergy("NONE_KNOWN"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(false, List.of(), List.of()));
        when(drugService.checkStock(any(StockCheckRequest.class))).thenReturn(
                new StockCheckResponse(true, List.of()));

        PrescriptionAdviceResponse response = service.advise(KEY, request(null));

        assertThat(response.aiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(response.warnings()).contains("处方诊断摘要缺失");
        verify(aiPort, never()).analyze(any());
    }

    @Test
    void allergyFailureIsUncheckedAndNeverTreatedAsNoAllergy() {
        stubCatalog();
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW"))
                .thenThrow(new BizException(ErrorCode.UNAVAILABLE, "沈组过敏史接口超时"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(false, List.of(), List.of()));
        when(drugService.checkStock(any(StockCheckRequest.class))).thenReturn(
                new StockCheckResponse(true, List.of()));

        PrescriptionAdviceResponse response = service.advise(KEY, request("急性咽炎"));

        assertThat(response.aiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(response.allergyFetched()).isFalse();
        assertThat(response.allergyStatus()).isNull();
        assertThat(response.warnings()).anyMatch(text -> text.contains("过敏史未获取"));
        verify(aiPort, never()).analyze(any());
    }

    @Test
    void unknownDrugFailsBeforeCallingAi() {
        when(drugService.getDrug("10")).thenThrow(
                new BizException(ErrorCode.NOT_FOUND, "药品不存在或已停用: 10"));

        PrescriptionAdviceRequest request = new PrescriptionAdviceRequest("1001", "88", "10", "急性咽炎", null,
                List.of(new PrescriptionAdviceRequest.Item("10", "每日3次", BigDecimal.ONE)));

        assertThatThrownBy(() -> service.advise(KEY, request))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("药品不存在或已停用: 10");
        verify(aiPort, never()).analyze(any());
        verify(allergyPort, never()).getAllergies(any(), any(), any());
    }

    @Test
    void uncheckedInteractionDoesNotCallAi() {
        stubCatalog();
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(allergy("NONE_KNOWN"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(true, List.of(new UncheckedPair("5", "7")), List.of()));
        when(drugService.checkStock(any(StockCheckRequest.class))).thenReturn(
                new StockCheckResponse(true, List.of()));

        PrescriptionAdviceResponse response = service.advise(KEY, request("急性咽炎"));

        assertThat(response.aiSuggestion()).isEqualTo("UNCHECKED");
        assertThat(response.interactionUnchecked()).isTrue();
        verify(aiPort, never()).analyze(any());
    }

    @Test
    void stockShortageAddsWarningButStillAllowsAiWhenOtherInputsAreComplete() {
        stubCatalog();
        when(allergyPort.getAllergies("88", "1001", "PHARMACY_REVIEW")).thenReturn(allergy("NONE_KNOWN"));
        when(drugService.checkInteractions(any(InteractionCheckRequest.class))).thenReturn(
                new InteractionCheckResponse(false, List.of(), List.of()));
        when(drugService.checkStock(any(StockCheckRequest.class))).thenReturn(
                new StockCheckResponse(false, List.of(
                        new ShortageItem("5", "阿莫西林胶囊", BigDecimal.ONE, BigDecimal.ZERO))));
        when(aiPort.analyze(any(PharmacyReviewAiRequest.class)))
                .thenReturn(new PharmacyReviewAiAdvice("REJECT", "库存不足，建议改方", List.of("库存不足")));

        PrescriptionAdviceResponse response = service.advise(KEY, request("急性咽炎"));

        assertThat(response.stockEnough()).isFalse();
        assertThat(response.shortageItems()).hasSize(1);
        assertThat(response.warnings()).contains("拟开药品库存不足，请医生改方或确认后再保存");
        verify(aiPort).analyze(any(PharmacyReviewAiRequest.class));
    }

    @Test
    void emptyItemsAreRejected() {
        PrescriptionAdviceRequest request = new PrescriptionAdviceRequest("1001", "88", "10", "急性咽炎", null,
                List.of());
        assertThatThrownBy(() -> service.advise(KEY, request))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("items 不能为空");
    }

    private void stubCatalog() {
        when(drugService.getDrug("5")).thenReturn(drug("5", "阿莫西林胶囊"));
        when(drugService.getDrug("7")).thenReturn(drug("7", "布洛芬缓释胶囊"));
    }

    private static PrescriptionAdviceRequest request(String diagnosis) {
        return new PrescriptionAdviceRequest("1001", "88", "10", diagnosis, null, List.of(
                new PrescriptionAdviceRequest.Item("5", "每次1粒，每日3次", BigDecimal.ONE),
                new PrescriptionAdviceRequest.Item("7", "按需服用", new BigDecimal("2"))));
    }

    private static DrugView drug(String id, String name) {
        return new DrugView(id, name, "规格", new BigDecimal("18.50"), new BigDecimal("120.000"),
                "GROUP", "CODE", "盒", "厂家", new BigDecimal("20.000"), "提示", true);
    }

    private static AllergyView allergy(String status) {
        AllergyView view = new AllergyView();
        view.setPatientId("88");
        view.setAllergyStatus(status);
        return view;
    }
}
