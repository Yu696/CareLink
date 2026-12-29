package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.DrugImportError;
import com.carelink.li.dto.DrugImportResult;
import com.carelink.li.entity.DrugInfo;
import com.carelink.li.mapper.DrugInfoMapper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 药房药品目录 Excel 批量导入。
 * <p>以药品编码为自然键：不存在的编码新增，并用表格中的库存数量作为初始库存；已存在的编码只更新目录字段，
 * 不覆盖当前库存（库存增加或修正走单药补货并留下流水）。先完整解析并校验全部行，任意一行有错误时
 * 整份文件不写入。药品主数据只写入 {@code drug_info}，不改发药记录、处方或支付数据。</p>
 */
@Service
public class DrugImportService {

    public static final int MAX_ROWS = 1000;
    public static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    private static final int MAX_PRICE_SCALE = 2;
    private static final int MAX_STOCK_SCALE = 3;
    private static final BigDecimal MAX_PRICE = new BigDecimal("9999999999.99");
    private static final BigDecimal MAX_STOCK = new BigDecimal("999999999.999");
    private static final Pattern DECIMAL_PATTERN = Pattern.compile("-?[0-9]+(?:\\.[0-9]+)?");

    private static final String CODE = "药品编码";
    private static final String NAME = "药品名称";
    private static final String FORMAT = "规格";
    private static final String UNIT = "包装单位";
    private static final String MANUFACTURER = "生产厂家";
    private static final String PRICE = "单价";
    private static final String STOCK = "库存数量";
    private static final String WARNING = "预警阈值";
    private static final String GROUP = "可替代分组";
    private static final String USAGE = "用药提示";
    private static final String ENABLED = "是否启用";

    private static final List<String> REQUIRED = List.of(CODE, NAME, PRICE);
    private static final Map<String, String> HEADER_ALIASES = headerAliases();

    private final DrugInfoMapper drugInfoMapper;

    public DrugImportService(DrugInfoMapper drugInfoMapper) {
        this.drugInfoMapper = drugInfoMapper;
    }

    /**
     * 导入第一个工作表。文件级错误抛出业务异常（HTTP 400）；行级校验错误返回
     * {@code imported=false} 和 errors，不写入任何数据。
     */
    @Transactional
    public DrugImportResult importExcel(MultipartFile file) {
        validateFile(file);
        ParsedSheet parsed;
        try (InputStream input = file.getInputStream();
             Workbook workbook = WorkbookFactory.create(input)) {
            if (workbook.getNumberOfSheets() == 0) {
                throw invalid("Excel 中没有工作表");
            }
            parsed = parseSheet(workbook.getSheetAt(0), new DataFormatter(Locale.ROOT));
        } catch (BizException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw invalid("Excel 文件无法解析，请使用下载的演示模板并保存为 .xlsx 或 .xls 后再试");
        }
        if (parsed.totalRows() == 0) {
            throw invalid("Excel 中没有可导入的药品数据");
        }
        if (!parsed.errors().isEmpty()) {
            return new DrugImportResult(parsed.totalRows(), 0, 0, false, parsed.errors());
        }
        return persist(parsed.rows());
    }

    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw invalid("请选择要导入的 Excel 文件");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw invalid("Excel 文件不能超过 5MB");
        }
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            throw invalid("请选择有效的 Excel 文件");
        }
        String lower = filename.strip().toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".xlsx") && !lower.endsWith(".xls")) {
            throw invalid("只支持 .xlsx 或 .xls 格式的 Excel 文件");
        }
    }

    private ParsedSheet parseSheet(Sheet sheet, DataFormatter formatter) {
        if (sheet == null) {
            throw invalid("Excel 中没有工作表");
        }
        Map<String, Integer> columns = readHeader(sheet.getRow(0), formatter);
        List<DrugImportError> errors = new ArrayList<>();
        List<DrugRow> rows = new ArrayList<>();
        Map<String, Integer> firstRowByCode = new HashMap<>();
        int totalRows = 0;

        for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
            Row row = sheet.getRow(rowIndex);
            if (isBlankRow(row)) {
                continue;
            }
            totalRows++;
            if (totalRows > MAX_ROWS) {
                throw invalid("一次最多导入 " + MAX_ROWS + " 行药品数据");
            }
            int rowNo = rowIndex + 1;
            DrugRow candidate = parseRow(rowNo, row, columns, formatter, errors);
            if (candidate == null) {
                continue;
            }
            String key = codeKey(candidate.drugCode());
            Integer first = firstRowByCode.putIfAbsent(key, rowNo);
            if (first != null) {
                errors.add(new DrugImportError(rowNo, CODE,
                        "药品编码在文件内重复（第 " + first + " 行已使用：" + candidate.drugCode() + "）"));
            } else {
                rows.add(candidate);
            }
        }
        return new ParsedSheet(rows, totalRows, errors);
    }

    private Map<String, Integer> readHeader(Row headerRow, DataFormatter formatter) {
        if (headerRow == null) {
            throw invalid("Excel 第 1 行必须为表头，包含药品编码、药品名称、单价");
        }
        int lastColumn = -1;
        for (int col = 0; col < headerRow.getLastCellNum(); col++) {
            String value = headerCell(headerRow.getCell(col), formatter, col);
            if (!clean(value).isEmpty()) {
                lastColumn = col;
            }
        }
        if (lastColumn < 0) {
            throw invalid("Excel 第 1 行必须为表头，包含药品编码、药品名称、单价");
        }

        Map<String, Integer> columns = new LinkedHashMap<>();
        for (int col = 0; col <= lastColumn; col++) {
            String value = clean(headerCell(headerRow.getCell(col), formatter, col));
            if (value.isEmpty()) {
                throw invalid("表头第 " + (col + 1) + " 列为空，请使用下载的演示模板");
            }
            String canonical = HEADER_ALIASES.get(value);
            if (canonical == null) {
                throw invalid("表头无法识别: " + abbreviate(value) + "，请使用下载的演示模板");
            }
            if (columns.putIfAbsent(canonical, col) != null) {
                throw invalid("表头重复: " + abbreviate(value));
            }
        }
        List<String> missing = REQUIRED.stream().filter(header -> !columns.containsKey(header)).toList();
        if (!missing.isEmpty()) {
            throw invalid("缺少必需列: " + String.join("、", missing));
        }
        return columns;
    }

    private String headerCell(Cell cell, DataFormatter formatter, int zeroBasedColumn) {
        if (cell == null) {
            return "";
        }
        if (cell.getCellType() == CellType.FORMULA || cell.getCellType() == CellType.ERROR) {
            throw invalid("表头第 " + (zeroBasedColumn + 1) + " 列不能是公式或错误值");
        }
        try {
            return formatter.formatCellValue(cell);
        } catch (RuntimeException e) {
            throw invalid("表头第 " + (zeroBasedColumn + 1) + " 列无法读取");
        }
    }

    private DrugRow parseRow(int rowNo, Row row, Map<String, Integer> columns, DataFormatter formatter,
                             List<DrugImportError> errors) {
        int errorsBefore = errors.size();
        String rawCode = readCell(row, rowNo, columns, CODE, formatter, errors);
        String rawName = readCell(row, rowNo, columns, NAME, formatter, errors);
        String rawFormat = readCell(row, rowNo, columns, FORMAT, formatter, errors);
        String rawUnit = readCell(row, rowNo, columns, UNIT, formatter, errors);
        String rawManufacturer = readCell(row, rowNo, columns, MANUFACTURER, formatter, errors);
        String rawPrice = readCell(row, rowNo, columns, PRICE, formatter, errors);
        String rawStock = readCell(row, rowNo, columns, STOCK, formatter, errors);
        String rawWarning = readCell(row, rowNo, columns, WARNING, formatter, errors);
        String rawGroup = readCell(row, rowNo, columns, GROUP, formatter, errors);
        String rawUsage = readCell(row, rowNo, columns, USAGE, formatter, errors);
        String rawEnabled = readCell(row, rowNo, columns, ENABLED, formatter, errors);

        String code = requiredText(rowNo, CODE, rawCode, 64, errors);
        String name = requiredText(rowNo, NAME, rawName, 128, errors);
        String format = optionalText(rowNo, FORMAT, rawFormat, 64, errors);
        String unit = optionalText(rowNo, UNIT, rawUnit, 16, errors);
        String manufacturer = optionalText(rowNo, MANUFACTURER, rawManufacturer, 255, errors);
        BigDecimal price = requiredDecimal(rowNo, PRICE, rawPrice, MAX_PRICE_SCALE, MAX_PRICE, errors);

        BigDecimal stock = BigDecimal.ZERO;
        if (rawStock != null && !clean(rawStock).isEmpty()) {
            stock = decimal(rowNo, STOCK, rawStock, MAX_STOCK_SCALE, MAX_STOCK, errors);
        }
        BigDecimal warning = null;
        if (rawWarning != null && !clean(rawWarning).isEmpty()) {
            warning = decimal(rowNo, WARNING, rawWarning, MAX_STOCK_SCALE, MAX_STOCK, errors);
        }
        String group = optionalText(rowNo, GROUP, rawGroup, 32, errors);
        String usage = optionalText(rowNo, USAGE, rawUsage, 512, errors);
        Boolean enabled = enabled(rowNo, rawEnabled, errors);

        if (errors.size() > errorsBefore) {
            return null;
        }
        return new DrugRow(code, name, format, unit, manufacturer, price, stock, warning, group, usage, enabled);
    }

    private String readCell(Row row, int rowNo, Map<String, Integer> columns, String header,
                           DataFormatter formatter, List<DrugImportError> errors) {
        Integer column = columns.get(header);
        if (column == null) {
            return "";
        }
        Cell cell = row.getCell(column, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) {
            return "";
        }
        if (cell.getCellType() == CellType.FORMULA) {
            errors.add(new DrugImportError(rowNo, header, "不支持公式单元格，请在 Excel 中粘贴为值"));
            return null;
        }
        if (cell.getCellType() == CellType.ERROR) {
            errors.add(new DrugImportError(rowNo, header, "单元格是 Excel 错误值，请修正后再导入"));
            return null;
        }
        try {
            return formatter.formatCellValue(cell);
        } catch (RuntimeException e) {
            errors.add(new DrugImportError(rowNo, header, "单元格无法读取，请检查内容"));
            return null;
        }
    }

    private static boolean isBlankRow(Row row) {
        if (row == null) {
            return true;
        }
        for (int col = row.getFirstCellNum(); col >= 0 && col < row.getLastCellNum(); col++) {
            Cell cell = row.getCell(col);
            if (cell == null || cell.getCellType() == CellType.BLANK) {
                continue;
            }
            if (cell.getCellType() == CellType.STRING && clean(cell.getStringCellValue()).isEmpty()) {
                continue;
            }
            return false;
        }
        return true;
    }

    private String requiredText(int rowNo, String field, String raw, int maxLength,
                                List<DrugImportError> errors) {
        if (raw == null) {
            return null;
        }
        String value = clean(raw);
        if (value.isEmpty()) {
            errors.add(new DrugImportError(rowNo, field, "不能为空"));
            return null;
        }
        if (length(value) > maxLength) {
            errors.add(new DrugImportError(rowNo, field, "长度不能超过 " + maxLength + " 个字符"));
            return null;
        }
        return value;
    }

    private String optionalText(int rowNo, String field, String raw, int maxLength,
                                List<DrugImportError> errors) {
        if (raw == null) {
            return null;
        }
        String value = clean(raw);
        if (value.isEmpty()) {
            return null;
        }
        if (length(value) > maxLength) {
            errors.add(new DrugImportError(rowNo, field, "长度不能超过 " + maxLength + " 个字符"));
            return null;
        }
        return value;
    }

    private BigDecimal requiredDecimal(int rowNo, String field, String raw, int maxScale,
                                       BigDecimal max, List<DrugImportError> errors) {
        if (raw == null) {
            return null;
        }
        if (clean(raw).isEmpty()) {
            errors.add(new DrugImportError(rowNo, field, "不能为空"));
            return null;
        }
        return decimal(rowNo, field, raw, maxScale, max, errors);
    }

    private BigDecimal decimal(int rowNo, String field, String raw, int maxScale,
                               BigDecimal max, List<DrugImportError> errors) {
        String value = clean(raw);
        if (!DECIMAL_PATTERN.matcher(value).matches()) {
            errors.add(new DrugImportError(rowNo, field, "必须是数字"));
            return null;
        }
        BigDecimal number;
        try {
            number = new BigDecimal(value);
        } catch (NumberFormatException e) {
            errors.add(new DrugImportError(rowNo, field, "必须是数字"));
            return null;
        }
        if (number.signum() < 0) {
            errors.add(new DrugImportError(rowNo, field, "不能小于 0"));
            return null;
        }
        if (number.stripTrailingZeros().scale() > maxScale) {
            errors.add(new DrugImportError(rowNo, field, "最多保留 " + maxScale + " 位小数"));
            return null;
        }
        if (number.compareTo(max) > 0) {
            errors.add(new DrugImportError(rowNo, field, "超出允许范围"));
            return null;
        }
        return number;
    }

    private Boolean enabled(int rowNo, String raw, List<DrugImportError> errors) {
        if (raw == null) {
            return null;
        }
        String value = clean(raw).toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            return Boolean.TRUE;
        }
        return switch (value) {
            case "是", "启用", "true", "1", "y", "yes" -> Boolean.TRUE;
            case "否", "停用", "false", "0", "n", "no" -> Boolean.FALSE;
            default -> {
                errors.add(new DrugImportError(rowNo, ENABLED, "只能填写“是”或“否”"));
                yield null;
            }
        };
    }

    private DrugImportResult persist(List<DrugRow> rows) {
        List<String> codes = rows.stream().map(DrugRow::drugCode).toList();
        List<DrugInfo> found = drugInfoMapper.selectList(
                Wrappers.<DrugInfo>query().in("drug_code", codes));
        Map<String, DrugInfo> existingByCode = new HashMap<>();
        if (found != null) {
            for (DrugInfo drug : found) {
                if (drug != null && drug.getDrugCode() != null) {
                    existingByCode.put(codeKey(drug.getDrugCode()), drug);
                }
            }
        }
        int created = 0;
        int updated = 0;
        try {
            for (DrugRow row : rows) {
                DrugInfo existing = existingByCode.get(codeKey(row.drugCode()));
                if (existing == null) {
                    if (drugInfoMapper.insert(toEntity(row)) != 1) {
                        throw new BizException(ErrorCode.CONFLICT, "药品档案写入未生效，请重试");
                    }
                    created++;
                } else {
                    var update = Wrappers.<DrugInfo>update()
                            .eq("id", existing.getId())
                            .set("drug_name", row.drugName())
                            .set("drug_format", row.drugFormat())
                            .set("drug_unit", row.drugUnit())
                            .set("manufacturer", row.manufacturer())
                            .set("drug_price", row.drugPrice())
                            .set("stock_warning", row.stockWarning())
                            .set("substitute_group", row.substituteGroup())
                            .set("usage_notice", row.usageNotice())
                            .set("enabled", row.enabled());
                    if (drugInfoMapper.update(null, update) != 1) {
                        throw new BizException(ErrorCode.CONFLICT, "药品档案更新未生效，请重试");
                    }
                    updated++;
                }
            }
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.CONFLICT, "药品编码已存在，可能被其他操作同时维护，请刷新后重试");
        }
        return new DrugImportResult(rows.size(), created, updated, true, List.of());
    }

    private static DrugInfo toEntity(DrugRow row) {
        DrugInfo drug = new DrugInfo();
        drug.setDrugCode(row.drugCode());
        drug.setDrugName(row.drugName());
        drug.setDrugFormat(row.drugFormat());
        drug.setDrugUnit(row.drugUnit());
        drug.setManufacturer(row.manufacturer());
        drug.setDrugPrice(row.drugPrice());
        drug.setStockQuantity(row.stockQuantity());
        drug.setStockWarning(row.stockWarning());
        drug.setSubstituteGroup(row.substituteGroup());
        drug.setUsageNotice(row.usageNotice());
        drug.setEnabled(row.enabled());
        return drug;
    }

    private static Map<String, String> headerAliases() {
        Map<String, String> aliases = new LinkedHashMap<>();
        aliases.put(CODE, CODE);
        aliases.put("药品编号", CODE);
        aliases.put(NAME, NAME);
        aliases.put(FORMAT, FORMAT);
        aliases.put("药品规格", FORMAT);
        aliases.put(UNIT, UNIT);
        aliases.put("单位", UNIT);
        aliases.put(MANUFACTURER, MANUFACTURER);
        aliases.put("厂家", MANUFACTURER);
        aliases.put(PRICE, PRICE);
        aliases.put("药品单价", PRICE);
        aliases.put(STOCK, STOCK);
        aliases.put("当前库存", STOCK);
        aliases.put(WARNING, WARNING);
        aliases.put("库存预警", WARNING);
        aliases.put("预警数量", WARNING);
        aliases.put(GROUP, GROUP);
        aliases.put("替代组", GROUP);
        aliases.put(USAGE, USAGE);
        aliases.put("服用注意事项", USAGE);
        aliases.put(ENABLED, ENABLED);
        aliases.put("启用", ENABLED);
        aliases.put("启用状态", ENABLED);
        return Map.copyOf(aliases);
    }

    private static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.replace("\uFEFF", "").strip();
        return value;
    }

    private static int length(String value) {
        return value.codePointCount(0, value.length());
    }

    private static String codeKey(String code) {
        return code.strip().toUpperCase(Locale.ROOT);
    }

    private static String abbreviate(String value) {
        return value.length() <= 40 ? value : value.substring(0, 40) + "...";
    }

    private static BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID, message);
    }

    private record DrugRow(String drugCode, String drugName, String drugFormat, String drugUnit,
                           String manufacturer, BigDecimal drugPrice, BigDecimal stockQuantity,
                           BigDecimal stockWarning, String substituteGroup, String usageNotice,
                           Boolean enabled) {
    }

    private record ParsedSheet(List<DrugRow> rows, int totalRows, List<DrugImportError> errors) {
    }
}
