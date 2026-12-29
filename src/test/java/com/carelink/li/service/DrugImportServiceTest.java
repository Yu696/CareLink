package com.carelink.li.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DrugImportError;
import com.carelink.li.dto.DrugImportResult;
import com.carelink.li.entity.DrugInfo;
import com.carelink.li.mapper.DrugInfoMapper;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DrugImportServiceTest {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final List<String> HEADERS = List.of(
            "药品编码", "药品名称", "规格", "包装单位", "生产厂家", "单价",
            "库存数量", "预警阈值", "可替代分组", "用药提示", "是否启用");

    @Mock
    private DrugInfoMapper drugInfoMapper;

    @InjectMocks
    private DrugImportService service;

    @Test
    void createsNewDrugAndUpdatesExistingDrugInOneWorkbook() throws Exception {
        DrugInfo existing = drug(5L, "DRUG-AMX", "阿莫西林胶囊");
        when(drugInfoMapper.selectList(any())).thenReturn(List.of(existing));
        when(drugInfoMapper.update(isNull(), any())).thenReturn(1);
        when(drugInfoMapper.insert(any(DrugInfo.class))).thenReturn(1);
        MockMultipartFile file = file(HEADERS, List.of(
                row("DRUG-AMX", "阿莫西林胶囊（更新）", "0.25g*24粒", "盒", "示例制药",
                        "19.90", "150.000", "20.000", "PENICILLIN", "饭后服用", "是"),
                row("DRUG-NEW", "新药片", "10mg*10片", "盒", "示例制药",
                        "5.50", "10", "2", "NEW-GROUP", "按说明书使用", "否")));

        DrugImportResult result = service.importExcel(file);

        assertThat(result.imported()).isTrue();
        assertThat(result.totalRows()).isEqualTo(2);
        assertThat(result.createdCount()).isEqualTo(1);
        assertThat(result.updatedCount()).isEqualTo(1);
        assertThat(result.errors()).isEmpty();
        ArgumentCaptor<Wrapper<DrugInfo>> updateCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(drugInfoMapper).update(isNull(), updateCaptor.capture());
        String setSql = ((UpdateWrapper<DrugInfo>) updateCaptor.getValue()).getSqlSet();
        assertThat(setSql).contains("drug_name", "drug_price", "stock_warning", "enabled")
                .doesNotContain("stock_quantity");
        ArgumentCaptor<DrugInfo> insertCaptor = ArgumentCaptor.forClass(DrugInfo.class);
        verify(drugInfoMapper).insert(insertCaptor.capture());
        assertThat(insertCaptor.getValue().getStockQuantity()).isEqualByComparingTo("10");
    }

    @Test
    void updatingExistingCodeKeepsCurrentStockEvenWhenWorkbookContainsAnotherNumber() throws Exception {
        DrugInfo existing = drug(5L, "DRUG-AMX", "阿莫西林胶囊");
        when(drugInfoMapper.selectList(any())).thenReturn(List.of(existing));
        when(drugInfoMapper.update(isNull(), any())).thenReturn(1);
        MockMultipartFile file = file(HEADERS, List.of(
                withStockEnabled("DRUG-AMX", "阿莫西林胶囊（改名）", "19.90", "999", "是")));

        DrugImportResult result = service.importExcel(file);

        assertThat(result.imported()).isTrue();
        assertThat(result.updatedCount()).isEqualTo(1);
        assertThat(result.createdCount()).isZero();
        ArgumentCaptor<Wrapper<DrugInfo>> updateCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(drugInfoMapper).update(isNull(), updateCaptor.capture());
        UpdateWrapper<DrugInfo> update = (UpdateWrapper<DrugInfo>) updateCaptor.getValue();
        assertThat(update.getSqlSet()).contains("drug_name").doesNotContain("stock_quantity");
        verify(drugInfoMapper, never()).insert(any(DrugInfo.class));
    }

    @Test
    void insertedValuesComeFromTheSpreadsheetAndDefaultsApply() throws Exception {
        when(drugInfoMapper.selectList(any())).thenReturn(List.of());
        when(drugInfoMapper.insert(any(DrugInfo.class))).thenReturn(1);
        MockMultipartFile file = file(List.of("药品编码", "药品名称", "单价"),
                List.of(List.of("DRUG-MIN", "最小药品", new BigDecimal("3.20"))));

        DrugImportResult result = service.importExcel(file);

        assertThat(result.imported()).isTrue();
        assertThat(result.createdCount()).isEqualTo(1);
        ArgumentCaptor<DrugInfo> captor = ArgumentCaptor.forClass(DrugInfo.class);
        verify(drugInfoMapper).insert(captor.capture());
        DrugInfo inserted = captor.getValue();
        assertThat(inserted.getDrugCode()).isEqualTo("DRUG-MIN");
        assertThat(inserted.getDrugName()).isEqualTo("最小药品");
        assertThat(inserted.getDrugPrice()).isEqualByComparingTo("3.20");
        assertThat(inserted.getStockQuantity()).isEqualByComparingTo("0");
        assertThat(inserted.getEnabled()).isTrue();
        assertThat(inserted.getDrugFormat()).isNull();
        assertThat(inserted.getStockWarning()).isNull();
    }

    @Test
    void rejectsInvalidRowsWithoutWritingAnyValidRow() throws Exception {
        MockMultipartFile file = file(HEADERS, List.of(
                withStockEnabled("", "缺少编码", "1.00", "1", "是"),
                withStockEnabled("DRUG-BAD", "", "1.00", "1", "是"),
                withStockEnabled("DRUG-BAD", "坏价格", "abc", "1", "是"),
                withStockEnabled("DRUG-BAD", "负库存", "1.00", "-1", "是"),
                withStockEnabled("DRUG-BAD", "坏启用值", "1.00", "1", "也许")));

        DrugImportResult result = service.importExcel(file);

        assertThat(result.imported()).isFalse();
        assertThat(result.totalRows()).isEqualTo(5);
        assertThat(result.createdCount()).isZero();
        assertThat(result.updatedCount()).isZero();
        assertThat(result.errors()).extracting(DrugImportError::row, DrugImportError::field)
                .contains(tuple(2, "药品编码"), tuple(3, "药品名称"), tuple(4, "单价"),
                        tuple(5, "库存数量"), tuple(6, "是否启用"));
        verifyNoInteractions(drugInfoMapper);
    }

    @Test
    void rejectsDuplicateCodesInsideTheFileCaseInsensitively() throws Exception {
        MockMultipartFile file = file(HEADERS, List.of(
                withStockEnabled("DRUG-DUP", "药一", "1.00", "1", "是"),
                withStockEnabled("drug-dup", "药二", "2.00", "1", "是")));

        DrugImportResult result = service.importExcel(file);

        assertThat(result.imported()).isFalse();
        assertThat(result.totalRows()).isEqualTo(2);
        assertThat(result.errors()).singleElement().satisfies(error -> {
            assertThat(error.row()).isEqualTo(3);
            assertThat(error.field()).isEqualTo("药品编码");
            assertThat(error.message()).contains("重复");
        });
        verifyNoInteractions(drugInfoMapper);
    }

    @Test
    void refusesFormulaCellsWithRowLevelErrorInsteadOfEvaluatingThem() throws Exception {
        byte[] bytes;
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("药品导入");
            writeHeaders(sheet, HEADERS);
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("DRUG-FORMULA");
            row.createCell(1).setCellValue("公式药品");
            row.createCell(5).setCellFormula("1+1");
            workbook.write(out);
            bytes = out.toByteArray();
        }

        DrugImportResult result = service.importExcel(new MockMultipartFile(
                "file", "formula.xlsx", XLSX, bytes));

        assertThat(result.imported()).isFalse();
        assertThat(result.errors()).singleElement().satisfies(error -> {
            assertThat(error.row()).isEqualTo(2);
            assertThat(error.field()).isEqualTo("单价");
            assertThat(error.message()).contains("公式");
        });
        verifyNoInteractions(drugInfoMapper);
    }

    @Test
    void rejectsFileLevelProblems() throws Exception {
        assertBiz(() -> service.importExcel(null), ErrorCode.INVALID);
        assertBiz(() -> service.importExcel(new MockMultipartFile(
                "file", "drugs.xlsx", XLSX, new byte[0])), ErrorCode.INVALID);
        assertBiz(() -> service.importExcel(new MockMultipartFile(
                "file", "drugs.csv", "text/csv", "not excel".getBytes())), ErrorCode.INVALID);
        assertBiz(() -> service.importExcel(new MockMultipartFile(
                "file", "drugs.xlsx", XLSX, "not excel".getBytes())), ErrorCode.INVALID);

        MockMultipartFile missingRequired = file(List.of("药品编码", "药品名称"), List.of(List.of("D1", "药")));
        assertBiz(() -> service.importExcel(missingRequired), ErrorCode.INVALID);

        MockMultipartFile unknownHeader = file(List.of("药品编码", "药品名称", "单价", "未知列"),
                List.of(List.of("D1", "药", "1.00", "x")));
        assertBiz(() -> service.importExcel(unknownHeader), ErrorCode.INVALID);

        MockMultipartFile noData = file(HEADERS, List.of());
        assertBiz(() -> service.importExcel(noData), ErrorCode.INVALID);
        verifyNoInteractions(drugInfoMapper);
    }

    @Test
    void rejectsMoreThanMaximumRowsBeforeWriting() throws Exception {
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i <= DrugImportService.MAX_ROWS; i++) {
            rows.add(row("DRUG-" + i, "药品" + i, "1.00"));
        }
        MockMultipartFile file = file(HEADERS, rows);

        assertBiz(() -> service.importExcel(file), ErrorCode.INVALID);
        verifyNoInteractions(drugInfoMapper);
    }

    @Test
    void supportsLegacyXlsWorkbook() throws Exception {
        byte[] bytes = bytes(false, HEADERS,
                List.of(withStockEnabled("DRUG-XLS", "旧格式药品", "2.50", "1", "是")));
        when(drugInfoMapper.selectList(any())).thenReturn(List.of());
        when(drugInfoMapper.insert(any(DrugInfo.class))).thenReturn(1);

        DrugImportResult result = service.importExcel(new MockMultipartFile(
                "file", "drugs.xls", "application/vnd.ms-excel", bytes));

        assertThat(result.imported()).isTrue();
        assertThat(result.createdCount()).isEqualTo(1);
        verify(drugInfoMapper).insert(any(DrugInfo.class));
    }

    @Test
    void bundledDemoWorkbookImportsCleanly() throws Exception {
        byte[] bytes;
        try (InputStream input = getClass().getResourceAsStream("/static/li/assets/drug-import-demo.xlsx")) {
            assertThat(input).as("bundled demo workbook").isNotNull();
            bytes = input.readAllBytes();
        }
        when(drugInfoMapper.selectList(any())).thenReturn(List.of());
        when(drugInfoMapper.insert(any(DrugInfo.class))).thenReturn(1);

        DrugImportResult result = service.importExcel(new MockMultipartFile(
                "file", "drug-import-demo.xlsx", XLSX, bytes));

        assertThat(result.imported()).isTrue();
        assertThat(result.createdCount()).isEqualTo(8);
        assertThat(result.updatedCount()).isZero();
        assertThat(result.errors()).isEmpty();
        verify(drugInfoMapper, org.mockito.Mockito.times(8)).insert(any(DrugInfo.class));
    }

    @Test
    void emptyRowsAreIgnoredAndBlankOptionalCellsBecomeNull() throws Exception {
        when(drugInfoMapper.selectList(any())).thenReturn(List.of());
        when(drugInfoMapper.insert(any(DrugInfo.class))).thenReturn(1);
        List<List<Object>> rows = new ArrayList<>();
        rows.add(Arrays.asList("DRUG-BLANK", "空值药品", null, null, null, "4.00", null, null, null, null, null));
        rows.add(Arrays.asList(null, null, null, null, null, null, null, null, null, null, null));
        MockMultipartFile file = file(HEADERS, rows);

        DrugImportResult result = service.importExcel(file);

        assertThat(result.imported()).isTrue();
        assertThat(result.totalRows()).isEqualTo(1);
        ArgumentCaptor<DrugInfo> captor = ArgumentCaptor.forClass(DrugInfo.class);
        verify(drugInfoMapper).insert(captor.capture());
        DrugInfo inserted = captor.getValue();
        assertThat(inserted.getDrugFormat()).isNull();
        assertThat(inserted.getStockQuantity()).isEqualByComparingTo("0");
        assertThat(inserted.getStockWarning()).isNull();
        assertThat(inserted.getEnabled()).isTrue();
    }

    private static MockMultipartFile file(List<String> headers, List<List<Object>> rows) throws Exception {
        return new MockMultipartFile("file", "drugs.xlsx", XLSX, bytes(true, headers, rows));
    }

    private static byte[] bytes(boolean xlsx, List<String> headers, List<List<Object>> rows) throws IOException {
        try (Workbook workbook = xlsx ? new XSSFWorkbook() : new HSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("药品导入");
            writeHeaders(sheet, headers);
            for (int rowIdx = 0; rowIdx < rows.size(); rowIdx++) {
                Row row = sheet.createRow(rowIdx + 1);
                List<Object> values = rows.get(rowIdx);
                for (int colIdx = 0; colIdx < values.size(); colIdx++) {
                    Object value = values.get(colIdx);
                    if (value == null) continue;
                    Cell cell = row.createCell(colIdx);
                    if (value instanceof Number number) cell.setCellValue(number.doubleValue());
                    else if (value instanceof Boolean bool) cell.setCellValue(bool);
                    else cell.setCellValue(String.valueOf(value));
                }
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private static void writeHeaders(Sheet sheet, List<String> headers) {
        Row row = sheet.createRow(0);
        for (int i = 0; i < headers.size(); i++) {
            row.createCell(i).setCellValue(headers.get(i));
        }
    }

    private static List<Object> row(Object... values) {
        return new ArrayList<>(Arrays.asList(values));
    }

    private static List<Object> withStockEnabled(String code, String name, String price,
                                                  String stock, String enabled) {
        return new ArrayList<>(Arrays.asList(code, name, "规格", "盒", "厂家", price,
                stock, "1", "GROUP", "按说明使用", enabled));
    }

    private static DrugInfo drug(long id, String code, String name) {
        DrugInfo drug = new DrugInfo();
        drug.setId(id);
        drug.setDrugCode(code);
        drug.setDrugName(name);
        drug.setDrugFormat("0.25g*24粒");
        drug.setDrugPrice(new BigDecimal("18.50"));
        drug.setStockQuantity(new BigDecimal("120.000"));
        drug.setEnabled(Boolean.TRUE);
        return drug;
    }

    private static void assertBiz(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).errorCode()).isEqualTo(expected));
    }
}
