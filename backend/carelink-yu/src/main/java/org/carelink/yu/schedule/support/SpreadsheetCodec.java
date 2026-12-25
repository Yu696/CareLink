package org.carelink.yu.schedule.support;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 零外部依赖的轻量级 XLSX / UTF-8 CSV 编解码器（仅使用 JDK 标准库，不改动团队 pom.xml）。
 * - generateTemplateXlsx：生成符合 OOXML 规范的最小 .xlsx 模板文件（Excel/WPS 可直接打开）。
 * - parseXlsx / parseCsv：解析单工作表排班导入文件，禁用 XML 外部实体防止 XXE。
 */
public final class SpreadsheetCodec {

    private SpreadsheetCodec() {
    }

    /** 生成仅包含固定表头行（可选示例行）的 .xlsx 二进制内容。 */
    public static byte[] generateTemplateXlsx(List<String> headers) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {

            writeEntry(zos, "[Content_Types].xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                            + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                            + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                            + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                            + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                            + "</Types>");

            writeEntry(zos, "_rels/.rels",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                            + "</Relationships>");

            writeEntry(zos, "xl/workbook.xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                            + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                            + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                            + "<sheets><sheet name=\"排班导入模板\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
                            + "</workbook>");

            writeEntry(zos, "xl/_rels/workbook.xml.rels",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                            + "</Relationships>");

            StringBuilder sheet = new StringBuilder();
            sheet.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                    .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
                    .append("<sheetData><row r=\"1\">");
            for (int i = 0; i < headers.size(); i++) {
                String col = columnLetter(i);
                sheet.append("<c r=\"").append(col).append("1\" t=\"inlineStr\"><is><t>")
                        .append(escapeXml(headers.get(i)))
                        .append("</t></is></c>");
            }
            sheet.append("</row></sheetData></worksheet>");
            writeEntry(zos, "xl/worksheets/sheet1.xml", sheet.toString());

            zos.finish();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new ScheduleException(ScheduleErrorCode.SERVICE_UNAVAILABLE, "生成导入模板失败");
        }
    }

    /** 解析 UTF-8 CSV（支持 BOM 与双引号包裹字段）。 */
    public static List<List<String>> parseCsv(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        List<List<String>> rows = new ArrayList<>();
        List<String> currentRow = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else {
                if (c == '"') {
                    inQuotes = true;
                } else if (c == ',') {
                    currentRow.add(cell.toString());
                    cell.setLength(0);
                } else if (c == '\r') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                    currentRow.add(cell.toString());
                    cell.setLength(0);
                    if (!isBlankRow(currentRow)) {
                        rows.add(currentRow);
                    }
                    currentRow = new ArrayList<>();
                } else if (c == '\n') {
                    currentRow.add(cell.toString());
                    cell.setLength(0);
                    if (!isBlankRow(currentRow)) {
                        rows.add(currentRow);
                    }
                    currentRow = new ArrayList<>();
                } else {
                    cell.append(c);
                }
            }
        }
        if (cell.length() > 0 || !currentRow.isEmpty()) {
            currentRow.add(cell.toString());
            if (!isBlankRow(currentRow)) {
                rows.add(currentRow);
            }
        }
        return rows;
    }

    /** 解析单个工作表的 .xlsx 文件（兼容 sharedStrings 与 inlineStr）。 */
    public static List<List<String>> parseXlsx(byte[] bytes) {
        byte[] sharedStringsXml = null;
        byte[] sheet1Xml = null;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if ("xl/sharedStrings.xml".equals(name)) {
                    sharedStringsXml = zis.readAllBytes();
                } else if ("xl/worksheets/sheet1.xml".equals(name)) {
                    sheet1Xml = zis.readAllBytes();
                }
            }
        } catch (IOException e) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "无法解析 xlsx 文件，请确认格式有效");
        }
        if (sheet1Xml == null) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "xlsx 文件缺少工作表 sheet1");
        }

        try {
            List<String> sharedStrings = sharedStringsXml == null ? List.of() : parseSharedStrings(sharedStringsXml);
            Document doc = newSecureDocumentBuilder().parse(new ByteArrayInputStream(sheet1Xml));
            NodeList rowNodes = doc.getElementsByTagName("row");
            List<List<String>> rows = new ArrayList<>();
            for (int r = 0; r < rowNodes.getLength(); r++) {
                Element rowEl = (Element) rowNodes.item(r);
                NodeList cellNodes = rowEl.getElementsByTagName("c");
                List<String> row = new ArrayList<>();
                for (int c = 0; c < cellNodes.getLength(); c++) {
                    Element cellEl = (Element) cellNodes.item(c);
                    int colIndex = parseColIndex(cellEl.getAttribute("r"), row.size());
                    while (row.size() <= colIndex) {
                        row.add("");
                    }
                    row.set(colIndex, extractCellText(cellEl, sharedStrings));
                }
                if (!isBlankRow(row)) {
                    rows.add(row);
                }
            }
            return rows;
        } catch (Exception e) {
            throw new ScheduleException(ScheduleErrorCode.BAD_REQUEST, "解析 xlsx 内容失败：" + e.getMessage());
        }
    }

    private static List<String> parseSharedStrings(byte[] xml) throws Exception {
        Document doc = newSecureDocumentBuilder().parse(new ByteArrayInputStream(xml));
        NodeList siNodes = doc.getElementsByTagName("si");
        List<String> result = new ArrayList<>(siNodes.getLength());
        for (int i = 0; i < siNodes.getLength(); i++) {
            Element si = (Element) siNodes.item(i);
            NodeList tNodes = si.getElementsByTagName("t");
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < tNodes.getLength(); j++) {
                sb.append(tNodes.item(j).getTextContent());
            }
            result.add(sb.toString());
        }
        return result;
    }

    private static String extractCellText(Element cellEl, List<String> sharedStrings) {
        String type = cellEl.getAttribute("t");
        if ("inlineStr".equals(type)) {
            NodeList tNodes = cellEl.getElementsByTagName("t");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < tNodes.getLength(); i++) {
                sb.append(tNodes.item(i).getTextContent());
            }
            return sb.toString();
        }
        NodeList vNodes = cellEl.getElementsByTagName("v");
        if (vNodes.getLength() == 0) {
            return "";
        }
        String raw = vNodes.item(0).getTextContent();
        if ("s".equals(type)) {
            int idx = Integer.parseInt(raw.strip());
            return idx >= 0 && idx < sharedStrings.size() ? sharedStrings.get(idx) : "";
        }
        return raw;
    }

    private static int parseColIndex(String cellRef, int fallback) {
        if (cellRef == null || cellRef.isBlank()) {
            return fallback;
        }
        int col = 0;
        for (int i = 0; i < cellRef.length(); i++) {
            char ch = cellRef.charAt(i);
            if (ch >= 'A' && ch <= 'Z') {
                col = col * 26 + (ch - 'A' + 1);
            } else if (ch >= 'a' && ch <= 'z') {
                col = col * 26 + (ch - 'a' + 1);
            } else {
                break;
            }
        }
        return col > 0 ? col - 1 : fallback;
    }

    private static javax.xml.parsers.DocumentBuilder newSecureDocumentBuilder() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder();
    }

    private static boolean isBlankRow(List<String> row) {
        for (String cell : row) {
            if (cell != null && !cell.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private static void writeEntry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static String columnLetter(int index) {
        StringBuilder sb = new StringBuilder();
        int n = index + 1;
        while (n > 0) {
            int rem = (n - 1) % 26;
            sb.insert(0, (char) ('A' + rem));
            n = (n - 1) / 26;
        }
        return sb.toString();
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
