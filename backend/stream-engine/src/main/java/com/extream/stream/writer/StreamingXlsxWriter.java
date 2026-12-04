package com.extream.stream.writer;

import com.extream.stream.core.ResolvedColumn;
import com.extream.stream.core.StreamExportOptions;
import com.extream.stream.core.StreamExportSummary;
import com.extream.stream.spi.FieldMasker;
import com.extream.stream.spi.StreamFormat;
import com.extream.stream.spi.StreamFormatWriter;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Zero-temp-file, true end-to-end pure streaming OOXML (.xlsx) writer.
 *
 * <p>Architecture ("Sheet-First, Metadata-Last"):
 * <ul>
 *   <li>Writes {@code xl/worksheets/sheet1.xml .. sheetK.xml} directly into the HTTP
 *       {@link ZipOutputStream} with {@code inlineStr} (zero SharedStringsTable in RAM).</li>
 *   <li>Automatically splits into multiple worksheets when rows reach {@code xlsxMaxRowsPerSheet}
 *       (capped strictly below Excel's 1,048,576 hard limit).</li>
 *   <li>After all rows finish, appends the 5 tiny fixed-size OOXML metadata entries
 *       ({@code styles.xml}, {@code workbook.xml}, {@code workbook.xml.rels}, {@code _rels/.rels},
 *       {@code [Content_Types].xml}) and finalizes the ZIP Central Directory.</li>
 *   <li>Result: <b>0 server temp files, O(1) JVM heap (~few MB even for 10M rows), sub-second TTFB</b>.</li>
 * </ul>
 */
public class StreamingXlsxWriter implements StreamFormatWriter {

    /** Excel hard limit is 1,048,576 rows including header => max 1,048,575 data rows per sheet. */
    public static final int EXCEL_MAX_DATA_ROWS_PER_SHEET = 1_048_575;
    private static final int IO_BUFFER_BYTES = 64 * 1024;
    private static final int FLUSH_ROW_INTERVAL = 500;

    @Override
    public StreamFormat format() {
        return StreamFormat.XLSX;
    }

    @Override
    public WriteSession createSession(OutputStream outputStream,
                                      List<ResolvedColumn> columns,
                                      StreamExportOptions options,
                                      FieldMasker masker) throws IOException {
        return new XlsxWriteSession(outputStream, columns, options, masker);
    }

    static final class XlsxWriteSession implements WriteSession {

        private final OutputStream rawOut;
        private final BufferedOutputStream bufferedOut;
        private final ZipOutputStream zipOut;
        private final OutputStreamWriter xmlWriter;
        private final List<ResolvedColumn> columns;
        private final String[] colLetters;
        private final StreamExportOptions options;
        private final FieldMasker masker;
        private final int maxRowsPerSheet;
        private final StringBuilder rowBuffer = new StringBuilder(1024);

        private int sheetCount = 0;
        private int currentSheetDataRows = 0;
        private boolean sheetOpen = false;
        private boolean finished = false;
        private boolean closed = false;

        XlsxWriteSession(OutputStream outputStream,
                         List<ResolvedColumn> columns,
                         StreamExportOptions options,
                         FieldMasker masker) throws IOException {
            this.rawOut = outputStream;
            this.bufferedOut = new BufferedOutputStream(outputStream, IO_BUFFER_BYTES);
            this.zipOut = new ZipOutputStream(bufferedOut, StandardCharsets.UTF_8);
            this.zipOut.setLevel(Deflater.BEST_SPEED);
            this.xmlWriter = new OutputStreamWriter(zipOut, StandardCharsets.UTF_8);
            this.columns = columns;
            this.options = options;
            this.masker = masker;
            int requestedMax = options.xlsxMaxRowsPerSheet() > 0 ? options.xlsxMaxRowsPerSheet() : 1_000_000;
            this.maxRowsPerSheet = Math.min(requestedMax, EXCEL_MAX_DATA_ROWS_PER_SHEET);
            this.colLetters = precomputeColumnLetters(columns.size());

            // Open first worksheet immediately so bytes start flowing right away
            openNextSheet();
        }

        @Override
        public void writeRow(Object row) throws IOException {
            if (currentSheetDataRows >= maxRowsPerSheet) {
                closeCurrentSheet();
                openNextSheet();
            }
            currentSheetDataRows++;
            int excelRowNum = currentSheetDataRows + 1; // Row 1 is header

            rowBuffer.setLength(0);
            rowBuffer.append("<row r=\"").append(excelRowNum).append("\">");

            int colSize = columns.size();
            boolean maskEnabled = options.maskEnabled();
            for (int i = 0; i < colSize; i++) {
                ResolvedColumn col = columns.get(i);
                Object val = col.extractValue(row);
                if (val == null) {
                    continue;
                }
                String cellRef = colLetters[i];
                if (CellValueFormatter.isNumericUnmasked(val, col, maskEnabled)) {
                    String styleIdx = resolveNumericStyle(col);
                    rowBuffer.append("<c r=\"").append(cellRef).append(excelRowNum)
                            .append("\" s=\"").append(styleIdx).append("\"><v>")
                            .append(val)
                            .append("</v></c>");
                } else {
                    String text = CellValueFormatter.formatAsText(val, col, masker, maskEnabled);
                    rowBuffer.append("<c r=\"").append(cellRef).append(excelRowNum)
                            .append("\" s=\"0\" t=\"inlineStr\"><is><t");
                    if (needsSpacePreserve(text)) {
                        rowBuffer.append(" xml:space=\"preserve\"");
                    }
                    rowBuffer.append('>');
                    appendXmlEscaped(rowBuffer, text);
                    rowBuffer.append("</t></is></c>");
                }
            }
            rowBuffer.append("</row>\n");
            xmlWriter.write(rowBuffer.toString());

            if ((currentSheetDataRows % FLUSH_ROW_INTERVAL) == 0) {
                xmlWriter.flush();
                zipOut.flush();
                bufferedOut.flush();
                rawOut.flush();
            }
        }

        @Override
        public void finish(StreamExportSummary summary) throws IOException {
            if (finished) {
                return;
            }
            finished = true;
            closeCurrentSheet();
            writeStylesXml();
            writeWorkbookXml();
            writeWorkbookRelsXml();
            writeRootRelsXml();
            writeContentTypesXml();
            zipOut.finish();
            bufferedOut.flush();
            rawOut.flush();
        }

        @Override
        public void close() throws IOException {
            if (closed) {
                return;
            }
            closed = true;
            if (!finished) {
                // Aborted early: best-effort cleanup without swallowing caller's root exception
                try {
                    if (sheetOpen) {
                        xmlWriter.flush();
                    }
                    bufferedOut.flush();
                } catch (IOException ignored) {
                    // Client likely disconnected already
                }
            }
        }

        private void openNextSheet() throws IOException {
            sheetCount++;
            currentSheetDataRows = 0;
            zipOut.putNextEntry(new ZipEntry("xl/worksheets/sheet" + sheetCount + ".xml"));
            sheetOpen = true;

            StringBuilder sb = new StringBuilder(1024);
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
            sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">\n");
            // Column widths
            sb.append("<cols>");
            for (int i = 0; i < columns.size(); i++) {
                int colIdx = i + 1;
                int width = Math.max(8, Math.min(60, columns.get(i).getWidth()));
                sb.append("<col min=\"").append(colIdx).append("\" max=\"").append(colIdx)
                        .append("\" width=\"").append(width).append("\" customWidth=\"1\"/>");
            }
            sb.append("</cols>\n<sheetData>\n");
            // Header row (Row 1, style s="1")
            sb.append("<row r=\"1\" ht=\"24\" customHeight=\"1\">");
            for (int i = 0; i < columns.size(); i++) {
                sb.append("<c r=\"").append(colLetters[i]).append("1\" s=\"1\" t=\"inlineStr\"><is><t>");
                appendXmlEscaped(sb, columns.get(i).getTitle());
                sb.append("</t></is></c>");
            }
            sb.append("</row>\n");
            xmlWriter.write(sb.toString());
            xmlWriter.flush();
        }

        private void closeCurrentSheet() throws IOException {
            if (!sheetOpen) {
                return;
            }
            xmlWriter.write("</sheetData></worksheet>");
            xmlWriter.flush();
            zipOut.closeEntry();
            sheetOpen = false;
        }

        private void writeStylesXml() throws IOException {
            String styles = """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <numFmts count="2">
                        <numFmt numFmtId="164" formatCode="#,##0.00"/>
                        <numFmt numFmtId="165" formatCode="#,##0"/>
                      </numFmts>
                      <fonts count="2">
                        <font><sz val="11"/><name val="Calibri"/></font>
                        <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
                      </fonts>
                      <fills count="3">
                        <fill><patternFill patternType="none"/></fill>
                        <fill><patternFill patternType="gray125"/></fill>
                        <fill><patternFill patternType="solid"><fgColor rgb="FF1E3A5F"/><bgColor indexed="64"/></patternFill></fill>
                      </fills>
                      <borders count="2">
                        <border><left/><right/><top/><bottom/><diagonal/></border>
                        <border>
                          <left style="thin"><color rgb="FFD9E2EC"/></left>
                          <right style="thin"><color rgb="FFD9E2EC"/></right>
                          <top style="thin"><color rgb="FFD9E2EC"/></top>
                          <bottom style="thin"><color rgb="FFD9E2EC"/></bottom>
                          <diagonal/>
                        </border>
                      </borders>
                      <cellStyleXfs count="1">
                        <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
                      </cellStyleXfs>
                      <cellXfs count="4">
                        <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1"/>
                        <xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1">
                          <alignment horizontal="center" vertical="center"/>
                        </xf>
                        <xf numFmtId="164" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1">
                          <alignment horizontal="right"/>
                        </xf>
                        <xf numFmtId="165" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1">
                          <alignment horizontal="right"/>
                        </xf>
                      </cellXfs>
                    </styleSheet>
                    """;
            writeStringEntry("xl/styles.xml", styles);
        }

        private void writeWorkbookXml() throws IOException {
            StringBuilder sb = new StringBuilder(512);
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
            sb.append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ");
            sb.append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">\n");
            sb.append("  <sheets>\n");
            for (int i = 1; i <= sheetCount; i++) {
                sb.append("    <sheet name=\"Data_").append(i)
                        .append("\" sheetId=\"").append(i)
                        .append("\" r:id=\"rId").append(i).append("\"/>\n");
            }
            sb.append("  </sheets>\n</workbook>\n");
            writeStringEntry("xl/workbook.xml", sb.toString());
        }

        private void writeWorkbookRelsXml() throws IOException {
            StringBuilder sb = new StringBuilder(512);
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
            sb.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">\n");
            for (int i = 1; i <= sheetCount; i++) {
                sb.append("  <Relationship Id=\"rId").append(i)
                        .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\"")
                        .append(" Target=\"worksheets/sheet").append(i).append(".xml\"/>\n");
            }
            sb.append("  <Relationship Id=\"rId").append(sheetCount + 1)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\"")
                    .append(" Target=\"styles.xml\"/>\n");
            sb.append("</Relationships>\n");
            writeStringEntry("xl/_rels/workbook.xml.rels", sb.toString());
        }

        private void writeRootRelsXml() throws IOException {
            String rels = """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                    """;
            writeStringEntry("_rels/.rels", rels);
        }

        private void writeContentTypesXml() throws IOException {
            StringBuilder sb = new StringBuilder(512);
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
            sb.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">\n");
            sb.append("  <Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>\n");
            sb.append("  <Default Extension=\"xml\" ContentType=\"application/xml\"/>\n");
            sb.append("  <Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>\n");
            sb.append("  <Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>\n");
            for (int i = 1; i <= sheetCount; i++) {
                sb.append("  <Override PartName=\"/xl/worksheets/sheet").append(i)
                        .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>\n");
            }
            sb.append("</Types>\n");
            writeStringEntry("[Content_Types].xml", sb.toString());
        }

        private void writeStringEntry(String entryName, String content) throws IOException {
            zipOut.putNextEntry(new ZipEntry(entryName));
            xmlWriter.write(content);
            xmlWriter.flush();
            zipOut.closeEntry();
        }

        private static String resolveNumericStyle(ResolvedColumn col) {
            if ("currency".equalsIgnoreCase(col.getNumberStyle())) {
                return "2";
            }
            if ("integer".equalsIgnoreCase(col.getNumberStyle())) {
                return "3";
            }
            return "0";
        }

        private static boolean needsSpacePreserve(String text) {
            if (text.isEmpty()) {
                return false;
            }
            char first = text.charAt(0);
            char last = text.charAt(text.length() - 1);
            return Character.isWhitespace(first) || Character.isWhitespace(last);
        }

        static void appendXmlEscaped(StringBuilder sb, String s) {
            int len = s.length();
            for (int i = 0; i < len; i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '&' -> sb.append("&amp;");
                    case '<' -> sb.append("&lt;");
                    case '>' -> sb.append("&gt;");
                    case '"' -> sb.append("&quot;");
                    case '\'' -> sb.append("&apos;");
                    default -> {
                        // Strip XML 1.0 illegal control characters so Excel never complains
                        if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') {
                            sb.append(c);
                        }
                    }
                }
            }
        }

        private static String[] precomputeColumnLetters(int count) {
            String[] letters = new String[count];
            for (int i = 0; i < count; i++) {
                letters[i] = toExcelColumn(i);
            }
            return letters;
        }

        private static String toExcelColumn(int zeroBasedIndex) {
            StringBuilder sb = new StringBuilder(3);
            int n = zeroBasedIndex + 1;
            while (n > 0) {
                int rem = (n - 1) % 26;
                sb.append((char) ('A' + rem));
                n = (n - 1) / 26;
            }
            return sb.reverse().toString();
        }
    }
}
