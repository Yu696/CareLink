package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DrugListResponse;
import com.carelink.li.dto.DrugView;
import com.carelink.li.dto.InteractionCheckRequest;
import com.carelink.li.dto.InteractionCheckResponse;
import com.carelink.li.dto.InteractionItem;
import com.carelink.li.dto.ShortageItem;
import com.carelink.li.dto.StockCheckRequest;
import com.carelink.li.dto.StockCheckResponse;
import com.carelink.li.dto.UncheckedPair;
import com.carelink.li.entity.DrugInfo;
import com.carelink.li.entity.DrugInteraction;
import com.carelink.li.mapper.DrugInfoMapper;
import com.carelink.li.mapper.DrugInteractionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DrugServiceTest {

    @Mock
    private DrugInfoMapper drugInfoMapper;

    @Mock
    private DrugInteractionMapper drugInteractionMapper;

    @InjectMocks
    private DrugService drugService;

    private DrugInfo amoxicillin;
    private DrugInfo cefixime;
    private DrugInfo ibuprofen;
    private DrugInfo disabledDrug;

    @BeforeEach
    void setUp() {
        amoxicillin = drug(5L, "阿莫西林胶囊", "0.25g*24粒", "18.50", "120.000", "PENICILLIN", true);
        cefixime = drug(6L, "头孢克肟胶囊", "0.1g*6粒", "22.00", "80.000", "CEPHALOSPORIN", true);
        ibuprofen = drug(7L, "布洛芬缓释胶囊", "0.3g*20粒", "16.80", "8.000", "NSAID", true);
        disabledDrug = drug(8L, "停用药品", "1g*10片", "5.00", "999.000", null, false);
    }

    // ---------- LI-DRUG-01 列表 ----------

    @Test
    void listDrugsMapsContractProjection() {
        when(drugInfoMapper.selectList(any())).thenReturn(List.of(amoxicillin, ibuprofen));

        DrugListResponse response = drugService.listDrugs(" 阿莫 ");

        assertThat(response.items()).hasSize(2);
        DrugView first = response.items().get(0);
        assertThat(first.drugId()).isEqualTo("5");
        assertThat(first.drugName()).isEqualTo("阿莫西林胶囊");
        assertThat(first.drugFormat()).isEqualTo("0.25g*24粒");
        assertThat(first.drugPrice()).isEqualByComparingTo("18.50");
        assertThat(first.stockQuantity()).isEqualByComparingTo("120.000");
        assertThat(first.substituteGroup()).isEqualTo("PENICILLIN");
        verify(drugInfoMapper).selectList(any());
    }

    @Test
    void listDrugsAcceptsNullAndBlankKeyword() {
        when(drugInfoMapper.selectList(any())).thenReturn(List.of());

        assertThat(drugService.listDrugs(null).items()).isEmpty();
        assertThat(drugService.listDrugs("   ").items()).isEmpty();
    }

    @Test
    void listDrugsRejectsOverlongKeyword() {
        assertBiz(() -> drugService.listDrugs("药".repeat(129)), ErrorCode.INVALID);
        verifyNoInteractions(drugInfoMapper);
    }

    // ---------- LI-DRUG-02 单个药品 ----------

    @Test
    void getDrugReturnsProjection() {
        when(drugInfoMapper.selectById(5L)).thenReturn(amoxicillin);

        DrugView view = drugService.getDrug("5");

        assertThat(view.drugId()).isEqualTo("5");
        assertThat(view.drugName()).isEqualTo("阿莫西林胶囊");
        assertThat(view.substituteGroup()).isEqualTo("PENICILLIN");
    }

    @Test
    void getDrugTreatsMissingAndDisabledAsNotFound() {
        when(drugInfoMapper.selectById(404L)).thenReturn(null);
        when(drugInfoMapper.selectById(8L)).thenReturn(disabledDrug);

        assertBiz(() -> drugService.getDrug("404"), ErrorCode.NOT_FOUND);
        assertBiz(() -> drugService.getDrug("8"), ErrorCode.NOT_FOUND);
    }

    @Test
    void getDrugRejectsMalformedOrNonPositiveId() {
        for (String bad : Arrays.asList(null, "", "  ", "abc", "0", "-1", "1.5", "+5", "9223372036854775808")) {
            assertBiz(() -> drugService.getDrug(bad), ErrorCode.INVALID);
        }
        verifyNoInteractions(drugInfoMapper);
    }

    // ---------- LI-DRUG-03 库存校验 ----------

    @Test
    void stockCheckEnoughWhenEveryDrugSatisfied() {
        when(drugInfoMapper.selectByIds(anyCollection())).thenReturn(List.of(amoxicillin, ibuprofen));

        StockCheckResponse response = drugService.checkStock(new StockCheckRequest(List.of(
                item("5", "2"), item("7", "8"))));

        assertThat(response.enough()).isTrue();
        assertThat(response.shortageItems()).isEmpty();
        verify(drugInfoMapper).selectByIds(Set.of(5L, 7L));
    }

    @Test
    void stockCheckReportsShortageWithNameAndStock() {
        when(drugInfoMapper.selectByIds(anyCollection())).thenReturn(List.of(amoxicillin, ibuprofen));

        StockCheckResponse response = drugService.checkStock(new StockCheckRequest(List.of(
                item("5", "1"), item("7", "10"))));

        assertThat(response.enough()).isFalse();
        assertThat(response.shortageItems()).hasSize(1);
        ShortageItem shortage = response.shortageItems().get(0);
        assertThat(shortage.drugId()).isEqualTo("7");
        assertThat(shortage.drugName()).isEqualTo("布洛芬缓释胶囊");
        assertThat(shortage.drugNumber()).isEqualByComparingTo("10");
        assertThat(shortage.stockQuantity()).isEqualByComparingTo("8.000");
    }

    @Test
    void stockCheckAggregatesDuplicateDrugIds() {
        when(drugInfoMapper.selectByIds(anyCollection())).thenReturn(List.of(amoxicillin));

        StockCheckResponse response = drugService.checkStock(new StockCheckRequest(List.of(
                item("5", "70"), item("5", "60"))));

        assertThat(response.enough()).isFalse();
        assertThat(response.shortageItems()).hasSize(1);
        assertThat(response.shortageItems().get(0).drugNumber()).isEqualByComparingTo("130");
        assertThat(response.shortageItems().get(0).stockQuantity()).isEqualByComparingTo("120.000");
        verify(drugInfoMapper).selectByIds(Set.of(5L));
    }

    @Test
    void stockCheckRejectsMissingOrDisabledDrug() {
        when(drugInfoMapper.selectByIds(anyCollection())).thenReturn(List.of(amoxicillin));
        assertBiz(() -> drugService.checkStock(new StockCheckRequest(List.of(item("5", "1"), item("404", "1")))),
                ErrorCode.NOT_FOUND);

        when(drugInfoMapper.selectByIds(anyCollection())).thenReturn(List.of(disabledDrug));
        assertBiz(() -> drugService.checkStock(new StockCheckRequest(List.of(item("8", "1")))),
                ErrorCode.NOT_FOUND);
    }

    @Test
    void stockCheckRejectsInvalidRequestsWithoutQueryingDatabase() {
        assertBiz(() -> drugService.checkStock(null), ErrorCode.INVALID);
        assertBiz(() -> drugService.checkStock(new StockCheckRequest(null)), ErrorCode.INVALID);
        assertBiz(() -> drugService.checkStock(new StockCheckRequest(List.of())), ErrorCode.INVALID);
        assertBiz(() -> drugService.checkStock(new StockCheckRequest(Arrays.asList(item("5", "1"), null))),
                ErrorCode.INVALID);
        assertBiz(() -> drugService.checkStock(new StockCheckRequest(List.of(item(null, "1")))), ErrorCode.INVALID);
        assertBiz(() -> drugService.checkStock(new StockCheckRequest(List.of(item("abc", "1")))), ErrorCode.INVALID);
        assertBiz(() -> drugService.checkStock(new StockCheckRequest(List.of(item("5", null)))), ErrorCode.INVALID);
        assertBiz(() -> drugService.checkStock(new StockCheckRequest(List.of(item("5", "0")))), ErrorCode.INVALID);
        assertBiz(() -> drugService.checkStock(new StockCheckRequest(List.of(item("5", "-1")))), ErrorCode.INVALID);
        assertBiz(() -> drugService.checkStock(new StockCheckRequest(List.of(item("5", "1.2345")))),
                ErrorCode.INVALID);
        verifyNoInteractions(drugInfoMapper);
    }

    @Test
    void stockCheckEqualQuantityIsEnough() {
        when(drugInfoMapper.selectByIds(anyCollection())).thenReturn(List.of(ibuprofen));

        StockCheckResponse response = drugService.checkStock(new StockCheckRequest(List.of(item("7", "8.000"))));

        assertThat(response.enough()).isTrue();
    }

    // ---------- LI-DRUG-04 相互作用 ----------

    @Test
    void interactionKnownPairIsReportedAsChecked() {
        when(drugInfoMapper.selectByIds(anyCollection())).thenReturn(List.of(amoxicillin, ibuprofen));
        when(drugInteractionMapper.selectList(any())).thenReturn(List.of(
                interaction(5L, 7L, "MILD", "青霉素类与部分解热镇痛药联用时需观察胃肠道反应")));

        InteractionCheckResponse response = drugService.checkInteractions(
                new InteractionCheckRequest(List.of("5", "7")));

        assertThat(response.unchecked()).isFalse();
        assertThat(response.uncheckedPairs()).isEmpty();
        assertThat(response.interactions()).hasSize(1);
        InteractionItem item = response.interactions().get(0);
        assertThat(item.drugIdA()).isEqualTo("5");
        assertThat(item.drugNameA()).isEqualTo("阿莫西林胶囊");
        assertThat(item.drugIdB()).isEqualTo("7");
        assertThat(item.drugNameB()).isEqualTo("布洛芬缓释胶囊");
        assertThat(item.severity()).isEqualTo("MILD");
        assertThat(item.description()).contains("胃肠道反应");
    }

    @Test
    void interactionPairWithoutKnowledgeIsUncheckedButStillReportsKnownHits() {
        when(drugInfoMapper.selectByIds(anyCollection())).thenReturn(List.of(amoxicillin, cefixime, ibuprofen));
        when(drugInteractionMapper.selectList(any())).thenReturn(List.of(interaction(5L, 7L, "MILD", "需观察")));

        InteractionCheckResponse response = drugService.checkInteractions(
                new InteractionCheckRequest(List.of("7", "5", "6")));

        assertThat(response.unchecked()).isTrue();
        assertThat(response.uncheckedPairs()).extracting(UncheckedPair::drugIdA, UncheckedPair::drugIdB)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("5", "6"),
                        org.assertj.core.groups.Tuple.tuple("6", "7"));
        assertThat(response.interactions()).hasSize(1);
        assertThat(response.interactions().get(0).drugIdA()).isEqualTo("5");
        assertThat(response.interactions().get(0).drugIdB()).isEqualTo("7");
    }

    @Test
    void interactionSingleDistinctDrugNeedsNoKnowledgeLookup() {
        when(drugInfoMapper.selectByIds(anyCollection())).thenReturn(List.of(amoxicillin));

        InteractionCheckResponse response = drugService.checkInteractions(
                new InteractionCheckRequest(List.of("5", "5")));

        assertThat(response.unchecked()).isFalse();
        assertThat(response.uncheckedPairs()).isEmpty();
        assertThat(response.interactions()).isEmpty();
        verifyNoInteractions(drugInteractionMapper);
    }

    @Test
    void interactionRejectsUnknownDisabledDrugAndBadPayload() {
        when(drugInfoMapper.selectByIds(anyCollection())).thenReturn(List.of(amoxicillin));
        assertBiz(() -> drugService.checkInteractions(new InteractionCheckRequest(List.of("5", "404"))),
                ErrorCode.NOT_FOUND);

        when(drugInfoMapper.selectByIds(anyCollection())).thenReturn(List.of(disabledDrug));
        assertBiz(() -> drugService.checkInteractions(new InteractionCheckRequest(List.of("8"))),
                ErrorCode.NOT_FOUND);

        assertBiz(() -> drugService.checkInteractions(null), ErrorCode.INVALID);
        assertBiz(() -> drugService.checkInteractions(new InteractionCheckRequest(null)), ErrorCode.INVALID);
        assertBiz(() -> drugService.checkInteractions(new InteractionCheckRequest(List.of())), ErrorCode.INVALID);
        assertBiz(() -> drugService.checkInteractions(new InteractionCheckRequest(Arrays.asList("5", null))),
                ErrorCode.INVALID);
        assertBiz(() -> drugService.checkInteractions(new InteractionCheckRequest(List.of("not-an-id"))),
                ErrorCode.INVALID);
        verify(drugInteractionMapper, never()).selectList(ArgumentMatchers.any());
    }

    // ---------- helpers ----------

    private static StockCheckRequest.Item item(String drugId, String drugNumber) {
        return new StockCheckRequest.Item(drugId, drugNumber == null ? null : new BigDecimal(drugNumber));
    }

    private static DrugInfo drug(long id, String name, String format, String price, String stock,
                                 String substituteGroup, boolean enabled) {
        DrugInfo drug = new DrugInfo();
        drug.setId(id);
        drug.setDrugCode("CODE-" + id);
        drug.setDrugName(name);
        drug.setDrugFormat(format);
        drug.setDrugPrice(new BigDecimal(price));
        drug.setStockQuantity(new BigDecimal(stock));
        drug.setSubstituteGroup(substituteGroup);
        drug.setEnabled(enabled);
        return drug;
    }

    private static DrugInteraction interaction(long a, long b, String severity, String description) {
        DrugInteraction interaction = new DrugInteraction();
        interaction.setId(201L);
        interaction.setDrugIdA(a);
        interaction.setDrugIdB(b);
        interaction.setSeverity(severity);
        interaction.setDescription(description);
        interaction.setEnabled(Boolean.TRUE);
        return interaction;
    }

    private static void assertBiz(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.errorCode()).isEqualTo(expected);
                    assertThat(biz.httpStatus()).isEqualTo(expected.httpStatus());
                    assertThat(biz.code()).isEqualTo(expected.code());
                });
    }
}
