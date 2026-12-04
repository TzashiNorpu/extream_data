package com.extream.stream.spi;

import com.extream.stream.core.ResolvedColumn;
import com.extream.stream.core.StreamExportOptions;
import com.extream.stream.core.StreamExportSummary;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/**
 * Pluggable SPI for pure streaming format writers (XLSX, PDF, CSV, or custom formats).
 * Each export invocation receives a fresh writer instance via {@link #createSession}.
 */
public interface StreamFormatWriter {

    StreamFormat format();

    WriteSession createSession(OutputStream outputStream,
                               List<ResolvedColumn> columns,
                               StreamExportOptions options,
                               FieldMasker masker) throws IOException;

    interface WriteSession extends Closeable {

        void writeRow(Object row) throws IOException;

        void finish(StreamExportSummary summary) throws IOException;
    }
}
