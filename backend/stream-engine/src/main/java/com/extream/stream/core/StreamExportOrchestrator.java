package com.extream.stream.core;

import com.extream.stream.autoconfigure.StreamEngineProperties;
import com.extream.stream.spi.ExportTicketStore;
import com.extream.stream.spi.FieldMasker;
import com.extream.stream.spi.StreamExportProvider;
import com.extream.stream.spi.StreamFormat;
import com.extream.stream.spi.StreamFormatWriter;
import com.extream.stream.writer.CountingOutputStream;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Central streaming export orchestrator coordinating provider dispatch, dynamic column resolution,
 * concurrency throttling, format writer lifecycle, real-time progress reporting, and abort cancellation.
 */
public class StreamExportOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(StreamExportOrchestrator.class);
    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final long PROGRESS_PUBLISH_INTERVAL_MS = 350L;

    private final Map<String, StreamExportProvider<?, ?>> providers = new ConcurrentHashMap<>();
    private final Map<StreamFormat, StreamFormatWriter> writers = new EnumMap<>(StreamFormat.class);
    private final ColumnMetadataResolver columnResolver;
    private final FieldMasker fieldMasker;
    private final ExportTicketStore ticketStore;
    private final ExportTaskRegistry taskRegistry;
    private final ObjectMapper objectMapper;
    private final StreamEngineProperties properties;
    private final Semaphore concurrencyGuard;

    public StreamExportOrchestrator(List<StreamExportProvider<?, ?>> providerList,
                                    List<StreamFormatWriter> writerList,
                                    ColumnMetadataResolver columnResolver,
                                    FieldMasker fieldMasker,
                                    ExportTicketStore ticketStore,
                                    ExportTaskRegistry taskRegistry,
                                    ObjectMapper objectMapper,
                                    StreamEngineProperties properties) {
        for (StreamExportProvider<?, ?> p : providerList) {
            providers.put(p.bizType(), p);
        }
        for (StreamFormatWriter w : writerList) {
            writers.put(w.format(), w);
        }
        this.columnResolver = columnResolver;
        this.fieldMasker = fieldMasker;
        this.ticketStore = ticketStore;
        this.taskRegistry = taskRegistry;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.concurrencyGuard = new Semaphore(Math.max(1, properties.getMaxConcurrent()), true);
    }

    public StreamExportProvider<?, ?> requireProvider(String bizType) {
        StreamExportProvider<?, ?> provider = providers.get(bizType);
        if (provider == null) {
            throw new IllegalArgumentException("Unknown export bizType: " + bizType);
        }
        return provider;
    }

    public List<ColumnMetadataResolver.ColumnMetaDto> getProviderColumns(String bizType) {
        return columnResolver.describeForFrontend(requireProvider(bizType).rowClass());
    }

    public PreparedExport prepareDirect(String bizType,
                                        StreamFormat format,
                                        List<String> requestedColumns,
                                        boolean maskEnabled,
                                        String customFileName,
                                        JsonNode queryNode) {
        String taskId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return prepareWithTaskId(taskId, bizType, format, requestedColumns, maskEnabled, customFileName, queryNode);
    }

    public TicketResult issueTicket(String bizType,
                                    StreamFormat format,
                                    List<String> requestedColumns,
                                    boolean maskEnabled,
                                    String customFileName,
                                    JsonNode queryNode) {
        // Validate provider & writer upfront before issuing ticket
        requireProvider(bizType);
        requireWriter(format);
        String taskId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String ticketId = ticketStore.createTicket(new ExportTicketPayload(
                taskId, bizType, format, requestedColumns, maskEnabled, customFileName, queryNode
        ));
        return new TicketResult(ticketId, taskId, properties.getTicketTtlSeconds());
    }

    public Optional<PreparedExport> consumeTicket(String ticketId) {
        return ticketStore.consumeTicket(ticketId).map(payload ->
                prepareWithTaskId(
                        payload.taskId(),
                        payload.bizType(),
                        payload.format(),
                        payload.columns(),
                        payload.maskEnabled(),
                        payload.fileName(),
                        payload.query()
                )
        );
    }

    private PreparedExport prepareWithTaskId(String taskId,
                                             String bizType,
                                             StreamFormat format,
                                             List<String> requestedColumns,
                                             boolean maskEnabled,
                                             String customFileName,
                                             JsonNode queryNode) {
        StreamExportProvider<?, ?> provider = requireProvider(bizType);
        StreamFormatWriter writer = requireWriter(format);

        if (!concurrencyGuard.tryAcquire()) {
            throw new TooManyExportsException(properties.getMaxConcurrent());
        }

        try {
            Object typedQuery = deserializeQuery(queryNode, provider.queryClass());
            List<ResolvedColumn> columns = columnResolver.resolveSelected(provider.rowClass(), requestedColumns);
            String baseName = (customFileName != null && !customFileName.isBlank())
                    ? sanitizeFileName(customFileName)
                    : provider.bizType() + "_" + FILE_TS.format(LocalDateTime.now());
            String fileName = baseName.endsWith(format.getExtension()) ? baseName : baseName + format.getExtension();

            return new PreparedExport(
                    taskId, provider, writer, format, typedQuery, columns, maskEnabled, fileName
            );
        } catch (RuntimeException e) {
            concurrencyGuard.release();
            throw e;
        }
    }

    /**
     * Executes the end-to-end pure streaming export directly into {@code outputStream}.
     * Always releases the concurrency semaphore acquired during {@code prepare*}.
     */
    @SuppressWarnings("unchecked")
    public <Q, R> void executeStream(PreparedExport prepared, OutputStream outputStream) throws IOException {
        ExportExecutionContext ctx = new ExportExecutionContext(
                prepared.taskId(), prepared.provider().bizType(), prepared.format()
        );
        taskRegistry.register(ctx);
        ExportExecutionContext.bind(ctx);

        StreamExportProvider<Q, R> provider = (StreamExportProvider<Q, R>) prepared.provider();
        Q typedQuery = (Q) prepared.typedQuery();
        long hardMaxRows = prepared.format() == StreamFormat.PDF
                ? properties.getPdfHardMaxRows()
                : -1L;

        String filterSummary = provider.describeFilters(typedQuery);
        StreamExportOptions options = new StreamExportOptions(
                provider.displayName(),
                filterSummary,
                prepared.maskEnabled(),
                properties.getXlsxMaxRowsPerSheet(),
                properties.getPdfFlushBatchSize(),
                properties.getPdfFontPath(),
                hardMaxRows
        );

        CountingOutputStream countingOut = new CountingOutputStream(outputStream, ctx.getBytesWritten());
        AtomicBoolean truncated = new AtomicBoolean(false);
        final long[] lastPublishMs = {System.currentTimeMillis()};

        try (StreamFormatWriter.WriteSession session = prepared.writer()
                .createSession(countingOut, prepared.columns(), options, fieldMasker)) {

            ctx.markStreaming();
            taskRegistry.publishProgress(ctx);

            try {
                provider.streamQuery(typedQuery, row -> {
                    if (ctx.isCancelled()) {
                        throw new ExportCancelledException("Task cancelled by user");
                    }
                    long currentRows = ctx.incrementRows();
                    if (hardMaxRows > 0 && currentRows > hardMaxRows) {
                        ctx.getExportedRows().decrementAndGet();
                        truncated.set(true);
                        ctx.cancelActiveStatementOnly();
                        throw new ExportLimitReachedException();
                    }
                    try {
                        session.writeRow(row);
                    } catch (IOException ioEx) {
                        // Client disconnected (Broken pipe / ClientAbortException) -> cancel DB query immediately!
                        ctx.cancel("Client disconnected: " + ioEx.getMessage());
                        throw new ExportCancelledException("Client aborted stream", ioEx);
                    }

                    if ((currentRows & 0xFF) == 0) { // check clock every 256 rows to avoid syscall overhead
                        long now = System.currentTimeMillis();
                        if (now - lastPublishMs[0] >= PROGRESS_PUBLISH_INTERVAL_MS) {
                            lastPublishMs[0] = now;
                            taskRegistry.publishProgress(ctx);
                        }
                    }
                });
            } catch (ExportLimitReachedException limitReached) {
                log.info("Streaming export reached configured hardMaxRows={}, finalizing file for taskId={}",
                        hardMaxRows, ctx.getTaskId());
            }

            StreamExportSummary summary = new StreamExportSummary(
                    ctx.getExportedRows().get(),
                    ctx.getElapsedMs(),
                    filterSummary,
                    truncated.get()
            );
            session.finish(summary);
            ctx.markCompleted();
            log.info("Streaming export completed: taskId={}, format={}, rows={}, bytes={}, elapsedMs={}",
                    ctx.getTaskId(), prepared.format(), summary.totalRows(), ctx.getBytesWritten().get(), summary.elapsedMs());

        } catch (ExportCancelledException cancelled) {
            ctx.cancel(cancelled.getMessage());
            log.info("Streaming export stopped cleanly (cancelled/client abort): taskId={}, rowsWritten={}",
                    ctx.getTaskId(), ctx.getExportedRows().get());
        } catch (Exception ex) {
            if (isClientAbort(ex)) {
                ctx.cancel("Client disconnected");
                log.info("Client aborted streaming download: taskId={}", ctx.getTaskId());
            } else {
                ctx.markFailed(ex.getMessage());
                log.error("Streaming export failed: taskId={}", ctx.getTaskId(), ex);
                if (ex instanceof IOException io) {
                    throw io;
                }
                throw new IOException("Streaming export failed: " + ex.getMessage(), ex);
            }
        } finally {
            ExportExecutionContext.unbind();
            taskRegistry.complete(ctx);
            concurrencyGuard.release();
        }
    }

    public int availablePermits() {
        return concurrencyGuard.availablePermits();
    }

    public int maxConcurrent() {
        return properties.getMaxConcurrent();
    }

    private StreamFormatWriter requireWriter(StreamFormat format) {
        StreamFormatWriter writer = writers.get(format);
        if (writer == null) {
            throw new IllegalArgumentException("No StreamFormatWriter registered for format: " + format);
        }
        return writer;
    }

    private Object deserializeQuery(JsonNode queryNode, Class<?> queryClass) {
        try {
            if (queryNode == null || queryNode.isNull() || queryNode.isMissingNode()) {
                return queryClass.getDeclaredConstructor().newInstance();
            }
            return objectMapper.treeToValue(queryNode, queryClass);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid export query parameters: " + e.getMessage(), e);
        }
    }

    private static boolean isClientAbort(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            String name = cur.getClass().getSimpleName();
            if (name.contains("ClientAbort") || name.contains("AsyncRequestNotUsable")) {
                return true;
            }
            String msg = cur.getMessage();
            if (msg != null && (msg.contains("Broken pipe") || msg.contains("Connection reset by peer"))) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static String sanitizeFileName(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
    }

    private static final class ExportLimitReachedException extends RuntimeException {
        ExportLimitReachedException() {
            super(null, null, false, false);
        }
    }

    public record PreparedExport(
            String taskId,
            StreamExportProvider<?, ?> provider,
            StreamFormatWriter writer,
            StreamFormat format,
            Object typedQuery,
            List<ResolvedColumn> columns,
            boolean maskEnabled,
            String fileName
    ) {}

    public record TicketResult(
            String ticketId,
            String taskId,
            long expiresInSec
    ) {}
}
