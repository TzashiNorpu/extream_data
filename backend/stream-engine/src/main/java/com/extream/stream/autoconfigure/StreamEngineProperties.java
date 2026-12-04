package com.extream.stream.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Externalized configuration properties for {@code stream-engine}.
 */
@ConfigurationProperties(prefix = "stream.export")
public class StreamEngineProperties {

    /** Maximum number of concurrent streaming exports allowed across the JVM. */
    private int maxConcurrent = 4;

    /** Maximum data rows per worksheet in StreamingXlsxWriter (auto-splits sheets, strictly <= 1,048,575). */
    private int xlsxMaxRowsPerSheet = 1_000_000;

    /** Number of rows buffered in OpenPDF PdfPTable before flushing pages to HTTP stream. */
    private int pdfFlushBatchSize = 100;

    /** Frontend soft warning threshold for PDF exports (prompts confirmation above this row count). */
    private long pdfWarnRows = 200_000L;

    /** Optional backend hard row cap for PDF exports (-1 means unlimited for pure streaming stress testing). */
    private long pdfHardMaxRows = -1L;

    /** Optional explicit TTF/TTC font path for PDF CJK rendering (supports classpath: or filesystem path). */
    private String pdfFontPath = "";

    /** TTL in seconds for one-time fallback download tickets. */
    private long ticketTtlSeconds = 60L;

    /** Secret key used to sign opaque Keyset pagination cursors. */
    private String cursorSecret = "extream-data-cursor-hmac-secret-2026";

    /** Maximum page number allowed for shallow Deferred-Join page jumps before guiding to Cursor mode. */
    private int maxShallowJumpPage = 100;

    /** JDBC fetchSize applied automatically to streaming export statements (-2147483648 = MySQL/OB row-by-row streaming). */
    private int jdbcFetchSize = Integer.MIN_VALUE;

    /** Async executor pool sizes dedicated to StreamingResponseBody export streaming. */
    private int executorCoreSize = 4;
    private int executorMaxSize = 8;

    public int getMaxConcurrent() {
        return maxConcurrent;
    }

    public void setMaxConcurrent(int maxConcurrent) {
        this.maxConcurrent = maxConcurrent;
    }

    public int getXlsxMaxRowsPerSheet() {
        return xlsxMaxRowsPerSheet;
    }

    public void setXlsxMaxRowsPerSheet(int xlsxMaxRowsPerSheet) {
        this.xlsxMaxRowsPerSheet = xlsxMaxRowsPerSheet;
    }

    public int getPdfFlushBatchSize() {
        return pdfFlushBatchSize;
    }

    public void setPdfFlushBatchSize(int pdfFlushBatchSize) {
        this.pdfFlushBatchSize = pdfFlushBatchSize;
    }

    public long getPdfWarnRows() {
        return pdfWarnRows;
    }

    public void setPdfWarnRows(long pdfWarnRows) {
        this.pdfWarnRows = pdfWarnRows;
    }

    public long getPdfHardMaxRows() {
        return pdfHardMaxRows;
    }

    public void setPdfHardMaxRows(long pdfHardMaxRows) {
        this.pdfHardMaxRows = pdfHardMaxRows;
    }

    public String getPdfFontPath() {
        return pdfFontPath;
    }

    public void setPdfFontPath(String pdfFontPath) {
        this.pdfFontPath = pdfFontPath;
    }

    public long getTicketTtlSeconds() {
        return ticketTtlSeconds;
    }

    public void setTicketTtlSeconds(long ticketTtlSeconds) {
        this.ticketTtlSeconds = ticketTtlSeconds;
    }

    public String getCursorSecret() {
        return cursorSecret;
    }

    public void setCursorSecret(String cursorSecret) {
        this.cursorSecret = cursorSecret;
    }

    public int getMaxShallowJumpPage() {
        return maxShallowJumpPage;
    }

    public void setMaxShallowJumpPage(int maxShallowJumpPage) {
        this.maxShallowJumpPage = maxShallowJumpPage;
    }

    public int getJdbcFetchSize() {
        return jdbcFetchSize;
    }

    public void setJdbcFetchSize(int jdbcFetchSize) {
        this.jdbcFetchSize = jdbcFetchSize;
    }

    public int getExecutorCoreSize() {
        return executorCoreSize;
    }

    public void setExecutorCoreSize(int executorCoreSize) {
        this.executorCoreSize = executorCoreSize;
    }

    public int getExecutorMaxSize() {
        return executorMaxSize;
    }

    public void setExecutorMaxSize(int executorMaxSize) {
        this.executorMaxSize = executorMaxSize;
    }
}
