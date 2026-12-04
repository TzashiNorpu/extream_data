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

/**
 * High-throughput pure streaming RFC-4180 CSV writer with UTF-8 BOM for seamless Excel CJK opening.
 */
public class StreamingCsvWriter implements StreamFormatWriter {

    private static final int IO_BUFFER_BYTES = 64 * 1024;
    private static final int FLUSH_ROW_INTERVAL = 1000;

    @Override
    public StreamFormat format() {
        return StreamFormat.CSV;
    }

    @Override
    public WriteSession createSession(OutputStream outputStream,
                                      List<ResolvedColumn> columns,
                                      StreamExportOptions options,
                                      FieldMasker masker) throws IOException {
        return new CsvWriteSession(outputStream, columns, options, masker);
    }

    static final class CsvWriteSession implements WriteSession {

        private final OutputStream rawOut;
        private final BufferedOutputStream bufferedOut;
        private final OutputStreamWriter writer;
        private final List<ResolvedColumn> columns;
        private final StreamExportOptions options;
        private final FieldMasker masker;
        private final StringBuilder lineBuf = new StringBuilder(512);
        private long rowCount = 0;

        CsvWriteSession(OutputStream outputStream,
                        List<ResolvedColumn> columns,
                        StreamExportOptions options,
                        FieldMasker masker) throws IOException {
            this.rawOut = outputStream;
            this.bufferedOut = new BufferedOutputStream(outputStream, IO_BUFFER_BYTES);
            // UTF-8 BOM so Microsoft Excel detects UTF-8 Chinese characters automatically
            this.bufferedOut.write(0xEF);
            this.bufferedOut.write(0xBB);
            this.bufferedOut.write(0xBF);
            this.writer = new OutputStreamWriter(bufferedOut, StandardCharsets.UTF_8);
            this.columns = columns;
            this.options = options;
            this.masker = masker;

            // Header line
            lineBuf.setLength(0);
            for (int i = 0; i < columns.size(); i++) {
                if (i > 0) {
                    lineBuf.append(',');
                }
                appendCsvField(lineBuf, columns.get(i).getTitle());
            }
            lineBuf.append("\r\n");
            writer.write(lineBuf.toString());
            writer.flush();
        }

        @Override
        public void writeRow(Object row) throws IOException {
            rowCount++;
            lineBuf.setLength(0);
            boolean maskEnabled = options.maskEnabled();
            for (int i = 0; i < columns.size(); i++) {
                if (i > 0) {
                    lineBuf.append(',');
                }
                ResolvedColumn col = columns.get(i);
                Object val = col.extractValue(row);
                String text = CellValueFormatter.formatAsText(val, col, masker, maskEnabled);
                appendCsvField(lineBuf, text);
            }
            lineBuf.append("\r\n");
            writer.write(lineBuf.toString());

            if ((rowCount % FLUSH_ROW_INTERVAL) == 0) {
                writer.flush();
                bufferedOut.flush();
                rawOut.flush();
            }
        }

        @Override
        public void finish(StreamExportSummary summary) throws IOException {
            writer.flush();
            bufferedOut.flush();
            rawOut.flush();
        }

        @Override
        public void close() throws IOException {
            try {
                writer.flush();
                bufferedOut.flush();
            } catch (IOException ignored) {
                // Client disconnected
            }
        }

        private static void appendCsvField(StringBuilder sb, String value) {
            if (value == null || value.isEmpty()) {
                return;
            }
            boolean needsQuotes = false;
            int len = value.length();
            for (int i = 0; i < len; i++) {
                char c = value.charAt(i);
                if (c == ',' || c == '"' || c == '\n' || c == '\r') {
                    needsQuotes = true;
                    break;
                }
            }
            if (!needsQuotes) {
                sb.append(value);
                return;
            }
            sb.append('"');
            for (int i = 0; i < len; i++) {
                char c = value.charAt(i);
                if (c == '"') {
                    sb.append("\"\"");
                } else {
                    sb.append(c);
                }
            }
            sb.append('"');
        }
    }
}
