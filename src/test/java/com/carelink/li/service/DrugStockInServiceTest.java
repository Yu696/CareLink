package com.carelink.li.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DrugStockInPage;
import com.carelink.li.dto.DrugStockInRequest;
import com.carelink.li.dto.DrugStockInView;
import com.carelink.li.entity.DrugInfo;
import com.carelink.li.entity.DrugStockIn;
import com.carelink.li.mapper.DrugInfoMapper;
import com.carelink.li.mapper.DrugStockInMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DrugStockInServiceTest {

    @Mock
    private DrugInfoMapper drugInfoMapper;

    @Mock
    private DrugStockInMapper stockInMapper;

    @Mock
    private IdempotencyService idempotencyService;

    @InjectMocks
    private DrugStockInService service;

    @BeforeEach
    void executeWorkByDefault() {
        lenient().doAnswer(invocation -> ((Supplier<?>) invocation.getArgument(5)).get())
                .when(idempotencyService).executeClaimed(anyString(), anyString(), any(), any(), any(), any());
    }

    @Test
    void stockInLocksDrugAddsQuantityAndWritesAuditRecord() {
        DrugInfo drug = drug(5L, new BigDecimal("100.000"), new BigDecimal("20.000"), true);
        when(drugInfoMapper.lockById(5L)).thenReturn(drug);
        when(drugInfoMapper.update(isNull(), any())).thenReturn(1);
        when(stockInMapper.insert(any(DrugStockIn.class))).thenAnswer(invocation -> {
            DrugStockIn row = invocation.getArgument(0);
            row.setId(9001L);
            return 1;
        });
        DrugStockInRequest request = new DrugStockInRequest(
                new BigDecimal("12.500"), " B001 ", "2027-01-31", " 到货补货 ");

        DrugStockInView result = service.stockIn(41L, " 测试药师 ", "key-1", "5", request);

        assertThat(result.stockInId()).isEqualTo("9001");
        assertThat(result.drugId()).isEqualTo("5");
        assertThat(result.drugCode()).isEqualTo("DRUG-AMX");
        assertThat(result.drugName()).isEqualTo("阿莫西林胶囊");
        assertThat(result.quantity()).isEqualByComparingTo("12.5");
        assertThat(result.stockBefore()).isEqualByComparingTo("100");
        assertThat(result.stockAfter()).isEqualByComparingTo("112.5");
        assertThat(result.batchNo()).isEqualTo("B001");
        assertThat(result.expiryDate()).isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(result.remark()).isEqualTo("到货补货");
        assertThat(result.operatorDoctorId()).isEqualTo("41");
        assertThat(result.operatorName()).isEqualTo("测试药师");
        assertThat(result.createdAt()).isNotNull();

        ArgumentCaptor<Wrapper<DrugInfo>> wrapper = ArgumentCaptor.forClass(Wrapper.class);
        verify(drugInfoMapper).update(isNull(), wrapper.capture());
        assertThat(wrapper.getValue()).isInstanceOf(UpdateWrapper.class);
        String setSql = ((UpdateWrapper<DrugInfo>) wrapper.getValue()).getSqlSet();
        assertThat(setSql).contains("stock_quantity").doesNotContain("stock_warning").doesNotContain("drug_price");

        ArgumentCaptor<DrugStockIn> row = ArgumentCaptor.forClass(DrugStockIn.class);
        verify(stockInMapper).insert(row.capture());
        assertThat(row.getValue().getDrugId()).isEqualTo(5L);
        assertThat(row.getValue().getStockBefore()).isEqualByComparingTo("100");
        assertThat(row.getValue().getStockAfter()).isEqualByComparingTo("112.5");
        assertThat(row.getValue().getOperatorDoctorId()).isEqualTo(41L);
        assertThat(row.getValue().getOperatorName()).isEqualTo("测试药师");

        ArgumentCaptor<Object> fingerprint = ArgumentCaptor.forClass(Object.class);
        verify(idempotencyService).executeClaimed(eq("41"),
                eq(DrugStockInService.ACTION_STOCK_IN), eq("key-1"), fingerprint.capture(),
                eq(DrugStockInView.class), any());
        assertThat(fingerprint.getValue()).isEqualTo(new DrugStockInService.StockInFingerprint(
                "5", "12.5", "B001", "2027-01-31", "到货补货"));
    }

    @Test
    void idempotentReplayReturnsStoredResultWithoutTouchingStock() {
        DrugStockInView stored = new DrugStockInView("9001", "5", "DRUG-AMX", "阿莫西林胶囊",
                new BigDecimal("12.5"), new BigDecimal("100"), new BigDecimal("112.5"),
                "B001", LocalDate.of(2027, 1, 31), "到货补货", "41", "测试药师",
                Instant.parse("2026-12-29T06:00:00Z"));
        doReturn(stored).when(idempotencyService).executeClaimed(eq("41"),
                eq(DrugStockInService.ACTION_STOCK_IN), eq("key-1"), any(),
                eq(DrugStockInView.class), any());

        DrugStockInView result = service.stockIn(41L, "测试药师", "key-1", "5",
                new DrugStockInRequest(new BigDecimal("12.5"), "B001", "2027-01-31", "到货补货"));

        assertThat(result).isEqualTo(stored);
        verifyNoInteractions(drugInfoMapper, stockInMapper);
    }

    @Test
    void validatesQuantityAndOptionalFieldsBeforeAnyDatabaseAccess() {
        assertInvalid(new DrugStockInRequest(null, null, null, null));
        for (String quantity : List.of("0", "-1", "1.2345", "1000000000")) {
            assertInvalid(new DrugStockInRequest(new BigDecimal(quantity), null, null, null));
        }
        assertInvalid(new DrugStockInRequest(BigDecimal.ONE, "x".repeat(65), null, null));
        assertInvalid(new DrugStockInRequest(BigDecimal.ONE, null, "2027-02-30", null));
        assertInvalid(new DrugStockInRequest(BigDecimal.ONE, null, "2027/01/01", null));
        assertInvalid(new DrugStockInRequest(BigDecimal.ONE, null, null, "x".repeat(256)));
        assertInvalid(new DrugStockInRequest(BigDecimal.ONE, "B\n001", null, null));
        verifyNoInteractions(drugInfoMapper, stockInMapper, idempotencyService);
    }

    @Test
    void rejectsMissingRequestAndMalformedDrugId() {
        assertBiz(() -> service.stockIn(41L, "测试药师", "key-1", "5", null), ErrorCode.INVALID);
        assertBiz(() -> service.stockIn(41L, "测试药师", "key-1", null, validRequest()), ErrorCode.INVALID);
        assertBiz(() -> service.stockIn(41L, "测试药师", "key-1", "abc", validRequest()), ErrorCode.INVALID);
        assertBiz(() -> service.stockIn(41L, "测试药师", "key-1", "0", validRequest()), ErrorCode.INVALID);
        verifyNoInteractions(drugInfoMapper, stockInMapper, idempotencyService);
    }

    @Test
    void rejectsMissingOrDisabledDrug() {
        when(drugInfoMapper.lockById(5L)).thenReturn(null,
                drug(5L, new BigDecimal("100"), new BigDecimal("10"), false));

        assertBiz(() -> service.stockIn(41L, "测试药师", "key-1", "5", validRequest()),
                ErrorCode.NOT_FOUND);
        assertBiz(() -> service.stockIn(41L, "测试药师", "key-2", "5", validRequest()),
                ErrorCode.NOT_FOUND);

        verify(drugInfoMapper, never()).update(isNull(), any());
        verifyNoInteractions(stockInMapper);
    }

    @Test
    void rejectsStockOverflowWithoutUpdatingOrWritingAudit() {
        when(drugInfoMapper.lockById(5L)).thenReturn(
                drug(5L, new BigDecimal("999999999.000"), new BigDecimal("10"), true));

        assertBiz(() -> service.stockIn(41L, "测试药师", "key-1", "5", validRequest()),
                ErrorCode.INVALID);

        verify(drugInfoMapper, never()).update(isNull(), any());
        verifyNoInteractions(stockInMapper);
    }

    @Test
    void missingUpdateOrAuditInsertFailsTheOperation() {
        when(drugInfoMapper.lockById(5L)).thenReturn(drug(5L, new BigDecimal("10"),
                new BigDecimal("5"), true));
        when(drugInfoMapper.update(isNull(), any())).thenReturn(0);

        assertBiz(() -> service.stockIn(41L, "测试药师", "key-1", "5", validRequest()),
                ErrorCode.CONFLICT);
        verifyNoInteractions(stockInMapper);
    }

    @Test
    void missingAuditInsertIsConflict() {
        when(drugInfoMapper.lockById(5L)).thenReturn(drug(5L, new BigDecimal("10"),
                new BigDecimal("5"), true));
        when(drugInfoMapper.update(isNull(), any())).thenReturn(1);
        when(stockInMapper.insert(any(DrugStockIn.class))).thenReturn(0);

        assertBiz(() -> service.stockIn(41L, "测试药师", "key-1", "5", validRequest()),
                ErrorCode.CONFLICT);
    }

    @Test
    void listReturnsPagedAuditRecordsAndTotal() {
        DrugStockIn row = auditRow();
        when(stockInMapper.selectCount(any())).thenReturn(21L);
        when(stockInMapper.selectList(any())).thenReturn(List.of(row));

        DrugStockInPage page = service.list(null, 2, 10);

        assertThat(page.page()).isEqualTo(2);
        assertThat(page.size()).isEqualTo(10);
        assertThat(page.total()).isEqualTo(21);
        assertThat(page.items()).singleElement().satisfies(item -> {
            assertThat(item.stockInId()).isEqualTo("9001");
            assertThat(item.drugId()).isEqualTo("5");
            assertThat(item.stockBefore()).isEqualByComparingTo("8");
            assertThat(item.stockAfter()).isEqualByComparingTo("28");
            assertThat(item.quantity()).isEqualByComparingTo("20");
            assertThat(item.expiryDate()).isEqualTo(LocalDate.of(2027, 1, 31));
            assertThat(item.createdAt()).isEqualTo(Instant.parse("2026-12-29T06:00:00Z"));
        });
    }

    @Test
    void listReturnsEmptyWithoutQueryingRowsWhenNoRecords() {
        when(stockInMapper.selectCount(any())).thenReturn(0L);

        DrugStockInPage page = service.list("5", 1, 20);

        assertThat(page.items()).isEmpty();
        assertThat(page.total()).isZero();
        verify(stockInMapper, never()).selectList(any());
    }

    @Test
    void listRejectsInvalidPagingAndDrugIdWithoutQueryingDatabase() {
        assertBiz(() -> service.list(null, 0, 20), ErrorCode.INVALID);
        assertBiz(() -> service.list(null, 1, 101), ErrorCode.INVALID);
        assertBiz(() -> service.list("abc", 1, 20), ErrorCode.INVALID);
        verifyNoInteractions(stockInMapper);
    }

    private static DrugStockInRequest validRequest() {
        return new DrugStockInRequest(new BigDecimal("20"), "B001", "2027-01-31", "补货");
    }

    private static DrugInfo drug(long id, BigDecimal stock, BigDecimal warning, boolean enabled) {
        DrugInfo drug = new DrugInfo();
        drug.setId(id);
        drug.setDrugCode("DRUG-AMX");
        drug.setDrugName("阿莫西林胶囊");
        drug.setStockQuantity(stock);
        drug.setStockWarning(warning);
        drug.setEnabled(enabled);
        return drug;
    }

    private static DrugStockIn auditRow() {
        DrugStockIn row = new DrugStockIn();
        row.setId(9001L);
        row.setDrugId(5L);
        row.setDrugCode("DRUG-AMX");
        row.setDrugName("阿莫西林胶囊");
        row.setQuantity(new BigDecimal("20.000"));
        row.setStockBefore(new BigDecimal("8.000"));
        row.setStockAfter(new BigDecimal("28.000"));
        row.setBatchNo("B001");
        row.setExpiryDate(LocalDate.of(2027, 1, 31));
        row.setRemark("补货");
        row.setOperatorDoctorId(41L);
        row.setOperatorName("测试药师");
        row.setCreatedAt(Instant.parse("2026-12-29T06:00:00Z"));
        return row;
    }

    private void assertInvalid(DrugStockInRequest request) {
        assertBiz(() -> service.stockIn(41L, "测试药师", "key-1", "5", request), ErrorCode.INVALID);
    }

    private static void assertBiz(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
                                  ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).errorCode()).isEqualTo(expected));
    }
}
