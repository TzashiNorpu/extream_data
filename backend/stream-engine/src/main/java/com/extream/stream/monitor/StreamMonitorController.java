package com.extream.stream.monitor;

import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Streams live JVM heap, connection pool, and active export telemetry over SSE every 1 second.
 */
@RestController
@RequestMapping("/api/monitor")
public class StreamMonitorController {

    private final StreamTelemetryService telemetryService;
    private final CopyOnWriteArrayList<SseEmitter> subscribers = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService scheduler;

    public StreamMonitorController(StreamTelemetryService telemetryService) {
        this.telemetryService = telemetryService;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "stream-telemetry-sse");
            t.setDaemon(true);
            return t;
        });
        this.scheduler.scheduleAtFixedRate(this::broadcast, 1, 1, TimeUnit.SECONDS);
    }

    @GetMapping("/snapshot")
    public StreamTelemetryService.TelemetrySnapshot snapshot() {
        return telemetryService.capture();
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(HttpServletResponse response) {
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-store, no-cache");
        SseEmitter emitter = new SseEmitter(0L);
        subscribers.add(emitter);
        emitter.onCompletion(() -> subscribers.remove(emitter));
        emitter.onTimeout(() -> subscribers.remove(emitter));
        emitter.onError(ex -> subscribers.remove(emitter));
        try {
            emitter.send(SseEmitter.event().name("telemetry").data(telemetryService.capture()));
        } catch (IOException ignored) {
            subscribers.remove(emitter);
        }
        return emitter;
    }

    private void broadcast() {
        if (subscribers.isEmpty()) {
            return;
        }
        StreamTelemetryService.TelemetrySnapshot snap = telemetryService.capture();
        for (SseEmitter emitter : subscribers) {
            try {
                emitter.send(SseEmitter.event().name("telemetry").data(snap));
            } catch (IOException | IllegalStateException e) {
                subscribers.remove(emitter);
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }
}
