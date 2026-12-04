package com.extream.stream.monitor;

import com.extream.stream.core.ExportExecutionContext;
import com.extream.stream.core.ExportTaskRegistry;
import com.extream.stream.core.StreamExportOrchestrator;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.springframework.beans.factory.ObjectProvider;

import javax.sql.DataSource;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Collects live JVM memory, GC, HikariCP connection pool, and active streaming export telemetry.
 * Enables visual proof of flat O(1) heap usage even when streaming 10M rows under -Xmx256m.
 */
public class StreamTelemetryService {

    private final ExportTaskRegistry taskRegistry;
    private final StreamExportOrchestrator orchestrator;
    private final Map<String, DataSource> dataSources;

    public StreamTelemetryService(ExportTaskRegistry taskRegistry,
                                  StreamExportOrchestrator orchestrator,
                                  ObjectProvider<Map<String, DataSource>> dataSourcesProvider) {
        this.taskRegistry = taskRegistry;
        this.orchestrator = orchestrator;
        this.dataSources = dataSourcesProvider.getIfAvailable(Map::of);
    }

    public TelemetrySnapshot capture() {
        MemoryMXBean memBean = ManagementFactory.getMemoryMXBean();
        MemoryUsage heap = memBean.getHeapMemoryUsage();
        MemoryUsage nonHeap = memBean.getNonHeapMemoryUsage();

        long gcCount = 0;
        long gcTimeMs = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (gc.getCollectionCount() > 0) {
                gcCount += gc.getCollectionCount();
            }
            if (gc.getCollectionTime() > 0) {
                gcTimeMs += gc.getCollectionTime();
            }
        }

        List<PoolStats> pools = new ArrayList<>();
        for (Map.Entry<String, DataSource> entry : dataSources.entrySet()) {
            if (entry.getValue() instanceof HikariDataSource hikari) {
                HikariPoolMXBean mx = hikari.getHikariPoolMXBean();
                if (mx != null) {
                    pools.add(new PoolStats(
                            hikari.getPoolName() != null ? hikari.getPoolName() : entry.getKey(),
                            mx.getActiveConnections(),
                            mx.getIdleConnections(),
                            mx.getTotalConnections(),
                            mx.getThreadsAwaitingConnection(),
                            hikari.getMaximumPoolSize()
                    ));
                }
            }
        }

        return new TelemetrySnapshot(
                Instant.now().toEpochMilli(),
                toMb(heap.getUsed()),
                toMb(heap.getCommitted()),
                toMb(heap.getMax()),
                toMb(nonHeap.getUsed()),
                gcCount,
                gcTimeMs,
                orchestrator.maxConcurrent(),
                orchestrator.maxConcurrent() - orchestrator.availablePermits(),
                pools,
                taskRegistry.listAllTasks()
        );
    }

    private static double toMb(long bytes) {
        if (bytes < 0) {
            return -1.0;
        }
        return Math.round((bytes / (1024.0 * 1024.0)) * 10.0) / 10.0;
    }

    public record PoolStats(
            String poolName,
            int active,
            int idle,
            int total,
            int awaiting,
            int maxPoolSize
    ) {}

    public record TelemetrySnapshot(
            long timestampMs,
            double heapUsedMb,
            double heapCommittedMb,
            double heapMaxMb,
            double nonHeapUsedMb,
            long gcCount,
            long gcTimeMs,
            int exportMaxConcurrent,
            int exportActiveSlots,
            List<PoolStats> connectionPools,
            List<ExportExecutionContext.ExportTaskSnapshot> tasks
    ) {}
}
