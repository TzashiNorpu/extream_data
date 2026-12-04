package com.extream.stream.core;

import com.extream.stream.core.ExportExecutionContext.ExportTaskSnapshot;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tracks active and recently completed streaming export tasks, supports SSE progress subscriptions,
 * and enables instant remote cancellation by taskId.
 */
public class ExportTaskRegistry {

    private final Map<String, ExportExecutionContext> activeTasks = new ConcurrentHashMap<>();
    private final Cache<String, ExportTaskSnapshot> recentCompleted = Caffeine.newBuilder()
            .maximumSize(200)
            .expireAfterWrite(Duration.ofMinutes(15))
            .build();
    private final Map<String, CopyOnWriteArrayList<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    public void register(ExportExecutionContext ctx) {
        activeTasks.put(ctx.getTaskId(), ctx);
        publishProgress(ctx);
    }

    public void publishProgress(ExportExecutionContext ctx) {
        List<SseEmitter> emitters = subscribers.get(ctx.getTaskId());
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        ExportTaskSnapshot snapshot = ctx.snapshot();
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("progress").data(snapshot));
            } catch (IOException | IllegalStateException e) {
                emitters.remove(emitter);
            }
        }
    }

    public void complete(ExportExecutionContext ctx) {
        ExportTaskSnapshot finalSnapshot = ctx.snapshot();
        activeTasks.remove(ctx.getTaskId());
        recentCompleted.put(ctx.getTaskId(), finalSnapshot);

        List<SseEmitter> emitters = subscribers.remove(ctx.getTaskId());
        if (emitters != null) {
            for (SseEmitter emitter : emitters) {
                try {
                    emitter.send(SseEmitter.event().name("done").data(finalSnapshot));
                    emitter.complete();
                } catch (Exception ignored) {
                    emitter.complete();
                }
            }
        }
    }

    public boolean cancel(String taskId, String reason) {
        ExportExecutionContext ctx = activeTasks.get(taskId);
        if (ctx != null) {
            boolean result = ctx.cancel(reason);
            publishProgress(ctx);
            return result;
        }
        return false;
    }

    public SseEmitter subscribe(String taskId) {
        SseEmitter emitter = new SseEmitter(0L);
        ExportExecutionContext active = activeTasks.get(taskId);
        if (active != null) {
            CopyOnWriteArrayList<SseEmitter> list = subscribers.computeIfAbsent(taskId, k -> new CopyOnWriteArrayList<>());
            list.add(emitter);
            emitter.onCompletion(() -> list.remove(emitter));
            emitter.onTimeout(() -> list.remove(emitter));
            emitter.onError(ex -> list.remove(emitter));
            try {
                emitter.send(SseEmitter.event().name("progress").data(active.snapshot()));
            } catch (IOException ignored) {
                list.remove(emitter);
            }
            return emitter;
        }

        ExportTaskSnapshot finished = recentCompleted.getIfPresent(taskId);
        if (finished != null) {
            try {
                emitter.send(SseEmitter.event().name("done").data(finished));
                emitter.complete();
            } catch (IOException ignored) {
                emitter.complete();
            }
            return emitter;
        }

        // Task may be created moments later (e.g. Ticket issued before browser GET arrives)
        CopyOnWriteArrayList<SseEmitter> list = subscribers.computeIfAbsent(taskId, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        emitter.onCompletion(() -> list.remove(emitter));
        emitter.onTimeout(() -> list.remove(emitter));
        emitter.onError(ex -> list.remove(emitter));
        return emitter;
    }

    public Optional<ExportTaskSnapshot> getSnapshot(String taskId) {
        ExportExecutionContext active = activeTasks.get(taskId);
        if (active != null) {
            return Optional.of(active.snapshot());
        }
        return Optional.ofNullable(recentCompleted.getIfPresent(taskId));
    }

    public List<ExportTaskSnapshot> listAllTasks() {
        List<ExportTaskSnapshot> result = new ArrayList<>();
        activeTasks.values().forEach(ctx -> result.add(ctx.snapshot()));
        result.addAll(recentCompleted.asMap().values());
        result.sort(Comparator.comparing(ExportTaskSnapshot::startedAt).reversed());
        return result;
    }

    public int activeCount() {
        return activeTasks.size();
    }
}
