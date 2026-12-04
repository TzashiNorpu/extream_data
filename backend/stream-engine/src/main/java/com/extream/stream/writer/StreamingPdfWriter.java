package com.extream.stream.writer;

import com.extream.stream.core.ResolvedColumn;
import com.extream.stream.core.StreamExportOptions;
import com.extream.stream.core.StreamExportSummary;
import com.extream.stream.spi.FieldMasker;
import com.extream.stream.spi.StreamFormat;
import com.extream.stream.spi.StreamFormatWriter;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;

import java.awt.Color;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Pure streaming chunk-flushing PDF writer powered by OpenPDF.
 *
 * <p>Uses {@code PdfPTable.setComplete(false)} + periodic {@code document.add(table)} every
 * {@code pdfFlushBatchSize} rows (default 100) so completed pages are immediately serialized
 * to the HTTP OutputStream and row objects are released for GC (O(1) table memory).
 */
public class StreamingPdfWriter implements StreamFormatWriter {

    private static final int IO_BUFFER_BYTES = 64 * 1024;
    private static final Color HEADER_BG = new Color(30, 58, 95);
    private static final Color ZEBRA_BG = new Color(247, 250, 252);
    private static final Color BORDER_COLOR = new Color(217, 226, 236);
    private static final Color MUTED_TEXT = new Color(100, 116, 139);
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    public StreamFormat format() {
        return StreamFormat.PDF;
    }

    @Override
    public WriteSession createSession(OutputStream outputStream,
                                      List<ResolvedColumn> columns,
                                      StreamExportOptions options,
                                      FieldMasker masker) throws IOException {
        return new PdfWriteSession(outputStream, columns, options, masker);
    }

    static final class PdfWriteSession implements WriteSession {

        private final OutputStream rawOut;
        private final BufferedOutputStream bufferedOut;
        private final Document document;
        private final PdfPTable table;
        private final List<ResolvedColumn> columns;
        private final StreamExportOptions options;
        private final FieldMasker masker;
        private final Font bodyFont;
        private final Font summaryFont;
        private final int flushBatchSize;

        private long rowCount = 0;
        private boolean finished = false;
        private boolean closed = false;

        PdfWriteSession(OutputStream outputStream,
                        List<ResolvedColumn> columns,
                        StreamExportOptions options,
                        FieldMasker masker) throws IOException {
            this.rawOut = outputStream;
            this.bufferedOut = new BufferedOutputStream(outputStream, IO_BUFFER_BYTES);
            this.columns = columns;
            this.options = options;
            this.masker = masker;
            this.flushBatchSize = Math.max(20, options.pdfFlushBatchSize());

            BaseFont baseFont = PdfFontResolver.resolveBaseFont(options.pdfFontPath());
            Font headerFont = new Font(baseFont, 8.5f, Font.BOLD, Color.WHITE);
            this.bodyFont = new Font(baseFont, 8.0f, Font.NORMAL, new Color(30, 41, 59));
            Font runningFont = new Font(baseFont, 8.0f, Font.NORMAL, MUTED_TEXT);
            this.summaryFont = new Font(baseFont, 9.0f, Font.BOLD, new Color(15, 23, 42));

            Rectangle pageSize = columns.size() >= 6 ? PageSize.A4.rotate() : PageSize.A4;
            this.document = new Document(pageSize, 24, 24, 42, 32);

            try {
                PdfWriter writer = PdfWriter.getInstance(document, bufferedOut);
                writer.setFullCompression();
                String title = options.reportTitle() != null ? options.reportTitle() : "Streaming Export Report";
                String exportedAt = TS_FMT.format(LocalDateTime.now());
                writer.setPageEvent(new RunningHeaderFooterEvent(title, exportedAt, runningFont));
                document.open();

                this.table = new PdfPTable(columns.size());
                this.table.setWidthPercentage(100f);
                this.table.setHeaderRows(1);
                this.table.setSplitLate(false);
                // Key for pure streaming: allows flushing chunks directly to OutputStream and releasing RAM
                this.table.setComplete(false);

                float[] widths = new float[columns.size()];
                for (int i = 0; i < columns.size(); i++) {
                    widths[i] = Math.max(8, columns.get(i).getWidth());
                }
                this.table.setWidths(widths);

                // Repeating table header row
                for (ResolvedColumn col : columns) {
                    PdfPCell cell = new PdfPCell(new Phrase(col.getTitle(), headerFont));
                    cell.setBackgroundColor(HEADER_BG);
                    cell.setBorderColor(BORDER_COLOR);
                    cell.setPaddingTop(5f);
                    cell.setPaddingBottom(5f);
                    cell.setPaddingLeft(4f);
                    cell.setPaddingRight(4f);
                    cell.setHorizontalAlignment(Element.ALIGN_CENTER);
                    cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
                    this.table.addCell(cell);
                }
            } catch (Exception e) {
                throw new IOException("Failed to initialize streaming PDF writer", e);
            }
        }

        @Override
        public void writeRow(Object row) throws IOException {
            rowCount++;
            boolean zebra = (rowCount % 2) == 0;
            boolean maskEnabled = options.maskEnabled();

            for (ResolvedColumn col : columns) {
                Object val = col.extractValue(row);
                String text = CellValueFormatter.formatAsText(val, col, masker, maskEnabled);
                PdfPCell cell = new PdfPCell(new Phrase(text, bodyFont));
                cell.setBorderColor(BORDER_COLOR);
                cell.setPaddingTop(3.5f);
                cell.setPaddingBottom(3.5f);
                cell.setPaddingLeft(4f);
                cell.setPaddingRight(4f);
                cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
                if (zebra) {
                    cell.setBackgroundColor(ZEBRA_BG);
                }
                if ("RIGHT".equalsIgnoreCase(col.getAlign())) {
                    cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
                } else if ("CENTER".equalsIgnoreCase(col.getAlign())) {
                    cell.setHorizontalAlignment(Element.ALIGN_CENTER);
                }
                table.addCell(cell);
            }

            if ((rowCount % flushBatchSize) == 0) {
                try {
                    // Flushes completed pages directly to OutputStream and frees buffered rows in table!
                    document.add(table);
                    bufferedOut.flush();
                    rawOut.flush();
                } catch (Exception e) {
                    throw unwrapIoException(e);
                }
            }
        }

        @Override
        public void finish(StreamExportSummary summary) throws IOException {
            if (finished) {
                return;
            }
            finished = true;
            try {
                if (rowCount == 0) {
                    PdfPCell empty = new PdfPCell(new Phrase("无匹配数据 / No matching records", bodyFont));
                    empty.setColspan(columns.size());
                    empty.setHorizontalAlignment(Element.ALIGN_CENTER);
                    empty.setPadding(16f);
                    empty.setBorderColor(BORDER_COLOR);
                    table.addCell(empty);
                }
                table.setComplete(true);
                document.add(table);

                // Append compact report footer summary
                String summaryText = String.format(
                        "导出汇总 | 总行数: %,d 行 | 耗时: %.2f 秒%s%s",
                        summary.totalRows(),
                        summary.elapsedMs() / 1000.0,
                        summary.truncated() ? " (已达到最大安全行数上限截断)" : "",
                        (summary.filterSummary() != null && !summary.filterSummary().isBlank())
                                ? " | 筛选条件: " + summary.filterSummary()
                                : ""
                );
                Paragraph p = new Paragraph(summaryText, summaryFont);
                p.setSpacingBefore(10f);
                document.add(p);

                document.close();
                bufferedOut.flush();
                rawOut.flush();
            } catch (Exception e) {
                throw unwrapIoException(e);
            }
        }

        @Override
        public void close() throws IOException {
            if (closed) {
                return;
            }
            closed = true;
            if (!finished && document.isOpen()) {
                try {
                    document.close();
                } catch (Exception ignored) {
                    // Client aborted early
                }
            }
        }

        private static IOException unwrapIoException(Exception e) {
            Throwable cur = e;
            while (cur != null) {
                if (cur instanceof IOException io) {
                    return io;
                }
                cur = cur.getCause();
            }
            return new IOException("PDF streaming write failed: " + e.getMessage(), e);
        }
    }

    private static final class RunningHeaderFooterEvent extends PdfPageEventHelper {

        private final String title;
        private final String exportedAt;
        private final Font font;

        RunningHeaderFooterEvent(String title, String exportedAt, Font font) {
            this.title = title;
            this.exportedAt = exportedAt;
            this.font = font;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            Rectangle page = document.getPageSize();
            ColumnText.showTextAligned(
                    writer.getDirectContent(),
                    Element.ALIGN_LEFT,
                    new Phrase(title, font),
                    document.leftMargin(),
                    page.getTop() - 24,
                    0
            );
            ColumnText.showTextAligned(
                    writer.getDirectContent(),
                    Element.ALIGN_RIGHT,
                    new Phrase("Generated: " + exportedAt, font),
                    page.getRight() - document.rightMargin(),
                    page.getTop() - 24,
                    0
            );
            ColumnText.showTextAligned(
                    writer.getDirectContent(),
                    Element.ALIGN_CENTER,
                    new Phrase("Page " + writer.getPageNumber(), font),
                    (page.getLeft() + page.getRight()) / 2f,
                    16,
                    0
            );
        }
    }
}
