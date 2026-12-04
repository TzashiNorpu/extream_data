package com.extream.stream.core;

import com.extream.stream.spi.StreamFormat;

/**
 * Per-export runtime configuration passed to {@link com.extream.stream.spi.StreamFormatWriter}.
 */
public record StreamExportOptions(
        String reportTitle,
        String filterSummary,
        boolean maskEnabled,
        int xlsxMaxRowsPerSheet,
        int pdfFlushBatchSize,
        String pdfFontPath,
        long hardMaxRows
) {}
