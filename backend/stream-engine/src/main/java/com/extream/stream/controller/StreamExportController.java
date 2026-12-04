package com.extream.stream.controller;

import com.extream.stream.autoconfigure.StreamEngineProperties;
import com.extream.stream.core.ColumnMetadataResolver;
import com.extream.stream.core.ExportExecutionContext;
import com.extream.stream.core.ExportTaskRegistry;
import com.extream.stream.core.StreamExportOrchestrator;
import com.extream.stream.core.TooManyExportsException;
import com.extream.stream.spi.StreamExportProvider;
import com.extream.stream.spi.StreamFormat;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Generic streaming export REST endpoints provided automatically by {@code stream-engine}
 * for every registered {@link StreamExportProvider}.
 */
@RestController
@RequestMapping("/api/export")
public class StreamExportController {

    private final StreamExportOrchestrator orchestrator;
    private final ExportTaskRegistry taskRegistry;
    private final StreamEngineProperties properties;

    public StreamExportController(StreamExportOrchestrator orchestrator,
                                  ExportTaskRegistry taskRegistry,
                                  StreamEngineProperties properties) {
        this.orchestrator = orchestrator;
        this.taskRegistry = taskRegistry;
        this.properties = properties;
    }

    /**
     * Returns dynamic column picker metadata and engine limits for a given bizType.
     */
    @GetMapping("/providers/{bizType}/metadata")
    public Map<String, Object> getMetadata(@PathVariable String bizType) {
        StreamExportProvider<?, ?> provider = orchestrator.requireProvider(bizType);
        List<ColumnMetadataResolver.ColumnMetaDto> columns = orchestrator.getProviderColumns(bizType);
        return Map.of(
                "bizType", provider.bizType(),
                "displayName", provider.displayName(),
                "columns", columns,
                "formats", List.of("XLSX", "PDF", "CSV"),
                "xlsxMaxRowsPerSheet", properties.getXlsxMaxRowsPerSheet(),
                "pdfWarnRows", properties.getPdfWarnRows(),
                "pdfHardMaxRows", properties.getPdfHardMaxRows(),
                "maxConcurrent", properties.getMaxConcurrent()
        );
    }

    /**
     * Track 1 (Chromium File System Access API): direct POST streaming response.
     * Streams chunked bytes directly from DB -> Java -> HTTP -> Browser Disk with 0 temp files & 0 Blob.
     */
    @PostMapping("/stream")
    public ResponseEntity<StreamingResponseBody> streamDirect(@RequestBody ExportStreamRequest req,
                                                              HttpServletResponse response) {
        StreamFormat format = StreamFormat.fromString(req.format());
        StreamExportOrchestrator.PreparedExport prepared = orchestrator.prepareDirect(
                req.bizType(), format, req.columns(), req.maskEnabled(), req.fileName(), req.query()
        );
        return buildStreamingResponse(prepared, response);
    }

    /**
     * Track 2 Step 1 (Safari/Firefox/HTTP fallback): exchange query JSON for a short-lived one-time ticket.
     */
    @PostMapping("/ticket")
    public StreamExportOrchestrator.TicketResult createTicket(@RequestBody ExportStreamRequest req) {
        StreamFormat format = StreamFormat.fromString(req.format());
        return orchestrator.issueTicket(
                req.bizType(), format, req.columns(), req.maskEnabled(), req.fileName(), req.query()
        );
    }

    /**
     * Track 2 Step 2: native browser chunked download via one-time ticket (0 browser JS heap).
     */
    @GetMapping("/stream")
    public ResponseEntity<StreamingResponseBody> streamByTicket(@RequestParam("ticket") String ticketId,
                                                                HttpServletResponse response) {
        StreamExportOrchestrator.PreparedExport prepared = orchestrator.consumeTicket(ticketId)
                .orElseThrow(() -> new IllegalArgumentException("导出票据无效或已过期，请重新发起导出"));
        return buildStreamingResponse(prepared, response);
    }

    /**
     * Real-time SSE stream for tracking server-side exported rows & throughput of a specific task.
     */
    @GetMapping(value = "/tasks/{taskId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribeTask(@PathVariable String taskId, HttpServletResponse response) {
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-store, no-cache");
        return taskRegistry.subscribe(taskId);
    }

    /**
     * Actively cancels an in-flight export and issues JDBC Statement.cancel() to OceanBase immediately.
     */
    @PostMapping("/tasks/{taskId}/cancel")
    public Map<String, Object> cancelTask(@PathVariable String taskId) {
        boolean cancelled = taskRegistry.cancel(taskId, "用户主动中止导出");
        return Map.of("taskId", taskId, "cancelled", cancelled);
    }

    @GetMapping("/tasks/{taskId}")
    public ResponseEntity<ExportExecutionContext.ExportTaskSnapshot> getTask(@PathVariable String taskId) {
        return taskRegistry.getSnapshot(taskId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private ResponseEntity<StreamingResponseBody> buildStreamingResponse(
            StreamExportOrchestrator.PreparedExport prepared,
            HttpServletResponse response) {

        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(prepared.fileName(), StandardCharsets.UTF_8)
                .build();

        HttpHeaders headers = new HttpHeaders();
        headers.setContentDisposition(disposition);
        headers.set(HttpHeaders.CONTENT_TYPE, prepared.format().getContentType());
        headers.setCacheControl("no-store, no-cache, must-revalidate");
        // Critical: disables proxy buffering in Nginx so bytes stream immediately end-to-end
        headers.set("X-Accel-Buffering", "no");
        headers.set("X-Export-Task-Id", prepared.taskId());
        headers.set("Access-Control-Expose-Headers", "Content-Disposition, X-Export-Task-Id");

        StreamingResponseBody body = out -> orchestrator.executeStream(prepared, out);
        return ResponseEntity.ok().headers(headers).body(body);
    }

    @ExceptionHandler(TooManyExportsException.class)
    public ResponseEntity<Map<String, Object>> handleTooMany(TooManyExportsException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("code", 429, "message", ex.getMessage(), "maxConcurrent", ex.getMaxConcurrent()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleBadRequest(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("code", 400, "message", ex.getMessage()));
    }

    public record ExportStreamRequest(
            String bizType,
            String format,
            List<String> columns,
            boolean maskEnabled,
            String fileName,
            JsonNode query
    ) {}
}
