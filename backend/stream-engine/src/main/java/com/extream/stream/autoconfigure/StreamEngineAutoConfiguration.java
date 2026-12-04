package com.extream.stream.autoconfigure;

import com.extream.stream.controller.StreamExportController;
import com.extream.stream.core.CaffeineExportTicketStore;
import com.extream.stream.core.ColumnMetadataResolver;
import com.extream.stream.core.DefaultFieldMasker;
import com.extream.stream.core.ExportTaskRegistry;
import com.extream.stream.core.StatementCancelInterceptor;
import com.extream.stream.core.StreamExportOrchestrator;
import com.extream.stream.monitor.StreamMonitorController;
import com.extream.stream.monitor.StreamTelemetryService;
import com.extream.stream.pagination.CursorCodec;
import com.extream.stream.spi.ExportTicketStore;
import com.extream.stream.spi.FieldMasker;
import com.extream.stream.spi.StreamExportProvider;
import com.extream.stream.spi.StreamFormatWriter;
import com.extream.stream.writer.StreamingCsvWriter;
import com.extream.stream.writer.StreamingPdfWriter;
import com.extream.stream.writer.StreamingXlsxWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

/**
 * Spring Boot auto-configuration wiring all {@code stream-engine} SPIs, writers, controllers,
 * async streaming executor, and telemetry monitor out of the box.
 */
@AutoConfiguration
@EnableConfigurationProperties(StreamEngineProperties.class)
public class StreamEngineAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ColumnMetadataResolver columnMetadataResolver() {
        return new ColumnMetadataResolver();
    }

    @Bean
    @ConditionalOnMissingBean
    public FieldMasker fieldMasker() {
        return new DefaultFieldMasker();
    }

    @Bean
    @ConditionalOnMissingBean
    public ExportTicketStore exportTicketStore(StreamEngineProperties properties) {
        return new CaffeineExportTicketStore(properties.getTicketTtlSeconds());
    }

    @Bean
    @ConditionalOnMissingBean
    public ExportTaskRegistry exportTaskRegistry() {
        return new ExportTaskRegistry();
    }

    @Bean
    @ConditionalOnMissingBean
    public StatementCancelInterceptor statementCancelInterceptor(StreamEngineProperties properties) {
        return new StatementCancelInterceptor(properties.getJdbcFetchSize());
    }

    @Bean
    @ConditionalOnMissingBean
    public CursorCodec cursorCodec(StreamEngineProperties properties) {
        return new CursorCodec(properties.getCursorSecret());
    }

    @Bean
    public StreamFormatWriter streamingXlsxWriter() {
        return new StreamingXlsxWriter();
    }

    @Bean
    public StreamFormatWriter streamingPdfWriter() {
        return new StreamingPdfWriter();
    }

    @Bean
    public StreamFormatWriter streamingCsvWriter() {
        return new StreamingCsvWriter();
    }

    @Bean
    @ConditionalOnMissingBean
    public StreamExportOrchestrator streamExportOrchestrator(
            ObjectProvider<List<StreamExportProvider<?, ?>>> providers,
            List<StreamFormatWriter> writers,
            ColumnMetadataResolver columnResolver,
            FieldMasker fieldMasker,
            ExportTicketStore ticketStore,
            ExportTaskRegistry taskRegistry,
            ObjectMapper objectMapper,
            StreamEngineProperties properties) {
        return new StreamExportOrchestrator(
                providers.getIfAvailable(List::of),
                writers,
                columnResolver,
                fieldMasker,
                ticketStore,
                taskRegistry,
                objectMapper,
                properties
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public StreamExportController streamExportController(StreamExportOrchestrator orchestrator,
                                                         ExportTaskRegistry taskRegistry,
                                                         StreamEngineProperties properties) {
        return new StreamExportController(orchestrator, taskRegistry, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public StreamTelemetryService streamTelemetryService(
            ExportTaskRegistry taskRegistry,
            StreamExportOrchestrator orchestrator,
            ObjectProvider<Map<String, DataSource>> dataSourcesProvider) {
        return new StreamTelemetryService(taskRegistry, orchestrator, dataSourcesProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public StreamMonitorController streamMonitorController(StreamTelemetryService telemetryService) {
        return new StreamMonitorController(telemetryService);
    }

    @Bean("streamExportAsyncExecutor")
    public AsyncTaskExecutor streamExportAsyncExecutor(StreamEngineProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.getExecutorCoreSize());
        executor.setMaxPoolSize(properties.getExecutorMaxSize());
        executor.setQueueCapacity(16);
        executor.setThreadNamePrefix("stream-export-");
        executor.setAllowCoreThreadTimeOut(true);
        executor.initialize();
        return executor;
    }

    @Bean
    public WebMvcConfigurer streamEngineWebMvcConfigurer(
            @Qualifier("streamExportAsyncExecutor") AsyncTaskExecutor asyncExecutor) {
        return new WebMvcConfigurer() {
            @Override
            public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
                configurer.setTaskExecutor(asyncExecutor);
                // Disable Spring MVC async timeout so multi-minute 10M streaming exports never get cut off
                configurer.setDefaultTimeout(-1L);
            }
        };
    }
}
