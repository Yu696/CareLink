package org.carelink.yu.ai;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiFormatRetryTest {
    private final ObjectMapper json = new ObjectMapper();
    private final DeepSeekClient client = mock(DeepSeekClient.class);
    private final AiService service = new AiService(client);

    private AiService.Structured request(String scene, String input) throws Exception {
        return new AiService.Structured("probe", scene, "1", json.readTree(input));
    }

    private AiService.Structured diagnosis() throws Exception {
        return request("DIAGNOSIS", """
                {"results":[{"name":"演示项","value":"2"}]}
                """);
    }

    private AiService.Structured recordRequest() throws Exception {
        return request("EMR_GENERATION", """
                {"recordType":"门诊","sections":["主诉"],"evidenceRefs":["E1"]}
                """);
    }

    @Test void correctsNestedEvidenceWithOriginalInput() throws Exception {
        var req = diagnosis();
        var bad = json.readTree("""
                {"diagnosisAdvice":"待复核","evidence":["演示项"],"missingFields":[]}
                """);
        var good = json.readTree("""
                {"diagnosisAdvice":"待复核","evidence":"演示项 2","missingFields":[]}
                """);
        when(client.structured(anyString(),same(req.input()))).thenReturn(bad,good);
        var result = service.structured(req);
        assertThat(result.output()).isEqualTo(good);
        assertThat(result.requestId()).isEqualTo("probe");
        verify(client).structured(contains("上次输出"),same(req.input()));
        verify(client,times(2)).structured(anyString(),any());
    }

    @Test void correctsNestedDraft() throws Exception {
        var good = json.readTree("""
                {"draft":"待核对","missingFields":[],"warnings":[],"evidenceRefs":["E1"]}
                """);
        ObjectNode bad = good.deepCopy();
        bad.putObject("draft");
        when(client.structured(anyString(),any())).thenReturn(bad,good);
        var result = service.structured(recordRequest());
        assertThat(result.promptVersion()).isEqualTo("emr_generation-v2");
        assertThat(result.output()).isEqualTo(good);
        verify(client,times(2)).structured(anyString(),any());
    }

    @Test void malformedJsonStopsAfterTwoAttempts() {
        when(client.structured(anyString(),any())).thenThrow(new BusinessException(ErrorCode.AI_OUTPUT_INVALID));
        assertThatThrownBy(() -> service.structured(diagnosis())).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.AI_OUTPUT_INVALID));
        verify(client,times(2)).structured(anyString(),any());
    }

    @Test void unsupportedEvidenceIsRejectedImmediately() throws Exception {
        when(client.structured(anyString(),any())).thenReturn(json.readTree("""
                {"draft":"待核对","missingFields":[],"warnings":[],"evidenceRefs":["E2"]}
                """));
        assertThatThrownBy(() -> service.structured(recordRequest())).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.AI_OUTPUT_INVALID));
        verify(client).structured(anyString(),any());
    }

    @Test void unavailableIsNotRetried() {
        when(client.structured(anyString(),any())).thenThrow(new BusinessException(ErrorCode.AI_UNAVAILABLE));
        assertThatThrownBy(() -> service.structured(diagnosis())).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.AI_UNAVAILABLE));
        verify(client).structured(anyString(),any());
    }

    @Test void invalidSectionsFailBeforeModelCall() {
        assertThatThrownBy(() -> service.structured(request("EMR_GENERATION", """
                {"recordType":"门诊","sections":{},"evidenceRefs":[]}
                """))).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID));
        verifyNoInteractions(client);
    }
}
