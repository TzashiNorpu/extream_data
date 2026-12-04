package com.extream.stream.core;

import com.extream.stream.spi.StreamFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Statement;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Mutable runtime context for a single streaming export execution.
 * Bound to the streaming thread via {@link ThreadLocal} so {@link StatementCancelInterceptor}
 * can capture the live JDBC {@link Statement} and cancel OceanBase execution immediately on abort.
 */
public class ExportExecutionContext {

    private static final Logger log = LoggerFactory.getLogger(ExportExecutionContext.class);
    private static final ThreadLocal<ExportExecutionContext> CURRENT = new ThreadLocal<>();

    private final String taskId;
    private final String bizType;
    private final StreamFormat format;
    private final long startTimeMillis;
    private final AtomicLong exportedRows = new AtomicLong(0);
    private final AtomicLong bytesWritten = new AtomicLong(0);
    private final AtomicReference<ExportTaskStatus> status = new AtomicReference<>(ExportTaskStatus.QUEUED);
    private final AtomicReference<String> errorMessage = new AtomicReference<>(null);
    private final AtomicReference<Statement> activeStatement = new AtomicReference<>(null);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile long endTimeMillis = 0L;

    public ExportExecutionContext(String taskId, String bizType, StreamFormat format) {
        this.taskId = taskId;
        this.bizType = bizType;
        this.format = format;
        this.startTimeMillis = System.currentTimeMillis();
    }

    public static ExportExecutionContext current() {
        return CURRENT.get();
    }

    public static void bind(ExportExecutionContext ctx) {
        CURRENT.set(ctx);
    }

    public static void unbind() {
        CURRENT.remove();
    }

    public void attachStatement(Statement statement) {
        activeStatement.set(statement);
        if (cancelled.get() && statement != null) {
            cancelStatementQuietly(statement);
        }
    }

    public void detachStatement() {
        activeStatement.set(null);
    }

    /**
     * Marks this export cancelled and immediately issues JDBC {@code Statement.cancel()}
     * so OceanBase aborts scanning without waiting for row consumption.
     */
    public boolean cancel(String reason) {
        boolean first = cancelled.compareAndSet(false, true);
        if (first) {
            status.set(ExportTaskStatus.CANCELLED);
            errorMessage.set(reason);
            endTimeMillis = System.currentTimeMillis();
            Statement stmt = activeStatement.get();
            if (stmt != null) {
                cancelStatementQuietly(stmt);
            }
            log.info("Export task {} cancelled: {}", taskId, reason);
        }
        return first;
    }

    public void cancelActiveStatementOnly() {
        Statement stmt = activeStatement.get();
        if (stmt != null) {
            cancelStatementQuietly(stmt);
        }
    }

    private void cancelStatementQuietly(Statement stmt) {
        try {
            if (!stmt.isClosed()) {
                stmt.cancel();
                log.info("Issued JDBC Statement.cancel() for export task {}", taskId);
            }
        } catch (Exception e) {
            log.debug("Statement.cancel() for task {} threw: {}", taskId, e.getMessage());
        }
    }

    public void markStreaming() {
        status.compareAndSet(ExportTaskStatus.QUEUED, ExportTaskStatus.STREAMING);
    }

    public void markCompleted() {
        if (!cancelled.get()) {
            status.set(ExportTaskStatus.COMPLETED);
            endTimeMillis = System.currentTimeMillis();
        }
    }

    public void markFailed(String msg) {
        if (!cancelled.get()) {
            status.set(ExportTaskStatus.FAILED);
            errorMessage.set(msg);
            endTimeMillis = System.currentTimeMillis();
        }
    }

    public long incrementRows() {
        return exportedRows.incrementAndGet();
    }

    public String getTaskId() {
        return taskId;
    }

    public String getBizType() {
        return bizType;
    }

    public StreamFormat getFormat() {
        return format;
    }

    public AtomicLong getExportedRows() {
        return exportedRows;
    }

    public AtomicLong getBytesWritten() {
        return bytesWritten;
    }

    public ExportTaskStatus getStatus() {
        return status.get();
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public long getElapsedMs() {
        long end = endTimeMillis > 0 ? endTimeMillis : System.currentTimeMillis();
        return Math.max(1L, end - startTimeMillis);
    }

    public ExportTaskSnapshot snapshot() {
        long rows = exportedRows.get();
        long bytes = bytesWritten.get();
        long elapsed = getElapsedMs();
        long rowsPerSec = (rows * 1000L) / elapsed;
        double mbPerSec = (bytes / (1024.0 * 1024.0)) / (elapsed / 1000.0);
        return new ExportTaskSnapshot(
                taskId,
                bizType,
                format.name(),
                status.get().name(),
                rows,
                bytes,
                elapsed,
                rowsPerSec,
                Math.round(mbPerSec * 100.0) / 100.0,
                Instant.ofEpochMilli(startTimeMillis).toString(),
                errorMessage.get()
        );
    }

    public record ExportTaskSnapshot(
            String taskId,
            String bizType,
            String format,
            String status,
            long exportedRows,
            long bytesWritten,
            long elapsedMs,
            long rowsPerSec,
            double mbPerSec,
            String startedAt,
            String message
    ) {}
}
