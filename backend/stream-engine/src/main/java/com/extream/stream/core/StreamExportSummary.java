package com.extream.stream.core;

/**
 * Final summary statistics passed to writer {@code finish()}.
 */
public record StreamExportSummary(
        long totalRows,
        long elapsedMs,
        String filterSummary,
        boolean truncated
) {}
