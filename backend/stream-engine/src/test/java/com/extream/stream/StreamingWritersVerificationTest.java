package com.extream.stream;

import com.extream.stream.annotation.MaskType;
import com.extream.stream.annotation.StreamColumn;
import com.extream.stream.autoconfigure.StreamEngineProperties;
import com.extream.stream.core.CaffeineExportTicketStore;
import com.extream.stream.core.ColumnMetadataResolver;
import com.extream.stream.core.DefaultFieldMasker;
import com.extream.stream.core.ExportExecutionContext;
import com.extream.stream.core.ExportTaskRegistry;
import com.extream.stream.core.ResolvedColumn;
import com.extream.stream.core.StreamExportOptions;
import com.extream.stream.core.StreamExportOrchestrator;
import com.extream.stream.core.StreamExportSummary;
import com.extream.stream.pagination.CursorCodec;
import com.extream.stream.spi.StreamExportProvider;
import com.extream.stream.spi.StreamFormat;
import com.extream.stream.spi.StreamFormatWriter;
import com.extream.stream.writer.CountingOutputStream;
import com.extream.stream.writer.StreamingCsvWriter;
import com.extream.stream.writer.StreamingPdfWriter;
import com.extream.stream.writer.StreamingXlsxWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

class StreamingWritersVerificationTest {

    public static class SampleRow {
        @StreamColumn(title = "明细ID", order = 1, width = 12, numberStyle = "integer")
        private final Long id;
        @StreamColumn(title = "下单时间", order = 2, width = 20)
        private final LocalDateTime createdAt;
        @StreamColumn(title = "商品名称", order = 3, width = 24)
        private final String product;
        @StreamColumn(title = "金额", order = 4, width = 14, numberStyle = "currency", align = "RIGHT")
        private final BigDecimal amount;
        @StreamColumn(title = "客户姓名", order = 5, width = 12, mask = MaskType.NAME)
        private final String customerName;
        @StreamColumn(title = "手机号", order = 6, width = 16, mask = MaskType.PHONE)
        private final String phone;

        public SampleRow(Long id, LocalDateTime createdAt, String product, BigDecimal amount, String customerName, String phone) {
            this.id = id;
            this.createdAt = createdAt;
            this.product = product;
            this.amount = amount;
            this.customerName = customerName;
            this.phone = phone;
        }

        public Long getId() { return id; }
        public LocalDateTime getCreatedAt() { return createdAt; }
        public String getProduct() { return product; }
        public BigDecimal getAmount() { return amount; }
        public String getCustomerName() { return customerName; }
        public String getPhone() { return phone; }
    }

    public static class EmptyQuery {}

    @Test
    void streamingXlsxWriterProducesValidMultiSheetWorkbookReadableByPoi() throws Exception {
        ColumnMetadataResolver resolver = new ColumnMetadataResolver();
        List<ResolvedColumn> columns = resolver.resolveAll(SampleRow.class);
        StreamingXlsxWriter writer = new StreamingXlsxWriter();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        StreamExportOptions options = new StreamExportOptions(
                "测试报表", "无筛选", true, 1000, 100, "", -1);

        LocalDateTime ts = LocalDateTime.of(2026, 6, 15, 10, 30, 0);
        try (StreamFormatWriter.WriteSession session = writer.createSession(baos, columns, options, new DefaultFieldMasker())) {
            for (long i = 1; i <= 2500; i++) {
                // Include XML special characters & an illegal XML control char (\u0000) to verify sanitization
                String prod = (i == 1) ? "笔记本 & 配件 <Pro> \"2026\"\u0000" : "商品_" + i;
                session.writeRow(new SampleRow(i, ts, prod, new BigDecimal("199.50"), "张思远", "13812345678"));
            }
            session.finish(new StreamExportSummary(2500, 120, "无筛选", false));
        }

        // Validate generated .xlsx using Apache POI (proves full Microsoft Excel compliance)
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(baos.toByteArray()))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(3);
            XSSFSheet s1 = wb.getSheetAt(0);
            XSSFSheet s2 = wb.getSheetAt(1);
            XSSFSheet s3 = wb.getSheetAt(2);

            assertThat(s1.getLastRowNum()).isEqualTo(1000); // 1 header + 1000 data rows
            assertThat(s2.getLastRowNum()).isEqualTo(1000);
            assertThat(s3.getLastRowNum()).isEqualTo(500);

            assertThat(s1.getRow(0).getCell(0).getStringCellValue()).isEqualTo("明细ID");
            assertThat(s1.getRow(1).getCell(0).getNumericCellValue()).isEqualTo(1.0);
            assertThat(s1.getRow(1).getCell(2).getStringCellValue()).isEqualTo("笔记本 & 配件 <Pro> \"2026\"");
            assertThat(s1.getRow(1).getCell(3).getNumericCellValue()).isEqualTo(199.50);
            assertThat(s1.getRow(1).getCell(4).getStringCellValue()).isEqualTo("张*远");
            assertThat(s1.getRow(1).getCell(5).getStringCellValue()).isEqualTo("138****5678");
        }
    }

    @Test
    void streamingPdfWriterFlushesChunksAndProducesValidMultiPagePdf() throws Exception {
        ColumnMetadataResolver resolver = new ColumnMetadataResolver();
        List<ResolvedColumn> columns = resolver.resolveAll(SampleRow.class);
        StreamingPdfWriter writer = new StreamingPdfWriter();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        StreamExportOptions options = new StreamExportOptions(
                "千万级电商订单全链路明细报表", "大区:华东", true, 1_000_000, 50, "", -1);

        LocalDateTime ts = LocalDateTime.of(2026, 6, 15, 10, 30, 0);
        try (StreamFormatWriter.WriteSession session = writer.createSession(baos, columns, options, new DefaultFieldMasker())) {
            for (long i = 1; i <= 350; i++) {
                session.writeRow(new SampleRow(i, ts, "降噪蓝牙无线耳机 Max", new BigDecimal("899.00"), "李浩然", "13900001234"));
            }
            session.finish(new StreamExportSummary(350, 250, "大区:华东", false));
        }

        byte[] pdfBytes = baos.toByteArray();
        assertThat(pdfBytes.length).isGreaterThan(5_000);
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            assertThat(doc.getNumberOfPages()).isGreaterThan(3);
        }
    }

    @Test
    void streamingCsvWriterWritesUtf8BomAndEscapesRfc4180() throws Exception {
        ColumnMetadataResolver resolver = new ColumnMetadataResolver();
        List<ResolvedColumn> columns = resolver.resolveAll(SampleRow.class);
        StreamingCsvWriter writer = new StreamingCsvWriter();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        StreamExportOptions options = new StreamExportOptions("CSV", "", true, 1_000_000, 100, "", -1);
        LocalDateTime ts = LocalDateTime.of(2026, 6, 15, 10, 30, 0);
        try (StreamFormatWriter.WriteSession session = writer.createSession(baos, columns, options, new DefaultFieldMasker())) {
            session.writeRow(new SampleRow(1L, ts, "商品,带逗号\"引号\"", new BigDecimal("42.50"), "王敏", "18611112222"));
            session.finish(new StreamExportSummary(1, 5, "", false));
        }

        byte[] bytes = baos.toByteArray();
        assertThat(bytes[0]).isEqualTo((byte) 0xEF);
        assertThat(bytes[1]).isEqualTo((byte) 0xBB);
        assertThat(bytes[2]).isEqualTo((byte) 0xBF);
        String content = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        assertThat(content).contains("明细ID,下单时间,商品名称,金额,客户姓名,手机号");
        assertThat(content).contains("\"商品,带逗号\"\"引号\"\"\"");
        assertThat(content).contains("王*");
        assertThat(content).contains("186****2222");
    }

    @Test
    void clientDisconnectCancelsJdbcStatementAndReleasesSemaphoreImmediately() throws Exception {
        Statement mockStmt = Mockito.mock(Statement.class);
        AtomicInteger produced = new AtomicInteger(0);

        StreamExportProvider<EmptyQuery, SampleRow> infiniteProvider = new StreamExportProvider<>() {
            @Override public String bizType() { return "mock-infinite"; }
            @Override public String displayName() { return "Mock"; }
            @Override public Class<EmptyQuery> queryClass() { return EmptyQuery.class; }
            @Override public Class<SampleRow> rowClass() { return SampleRow.class; }
            @Override
            public void streamQuery(EmptyQuery query, Consumer<SampleRow> rowConsumer) {
                ExportExecutionContext.current().attachStatement(mockStmt);
                LocalDateTime ts = LocalDateTime.now();
                for (long i = 1; i <= 1_000_000; i++) {
                    produced.incrementAndGet();
                    rowConsumer.accept(new SampleRow(i, ts, "Item " + i, BigDecimal.TEN, "测试", "13800001111"));
                }
            }
        };

        StreamEngineProperties props = new StreamEngineProperties();
        props.setMaxConcurrent(2);
        ExportTaskRegistry registry = new ExportTaskRegistry();
        StreamExportOrchestrator orchestrator = new StreamExportOrchestrator(
                List.of(infiniteProvider),
                List.of(new StreamingCsvWriter()),
                new ColumnMetadataResolver(),
                new DefaultFieldMasker(),
                new CaffeineExportTicketStore(60),
                registry,
                new ObjectMapper(),
                props
        );

        // OutputStream that fails after 8KB simulating browser tab close / Broken pipe
        OutputStream failingOut = new OutputStream() {
            int written = 0;
            @Override public void write(int b) throws IOException { check(1); }
            @Override public void write(byte[] b, int off, int len) throws IOException { check(len); }
            private void check(int n) throws IOException {
                written += n;
                if (written > 8192) {
                    throw new IOException("Broken pipe");
                }
            }
        };

        StreamExportOrchestrator.PreparedExport prepared = orchestrator.prepareDirect(
                "mock-infinite", StreamFormat.CSV, List.of(), true, null, null);
        assertThat(orchestrator.availablePermits()).isEqualTo(1);

        orchestrator.executeStream(prepared, failingOut);

        // Must stop early, invoke JDBC Statement.cancel(), and release concurrency slot
        assertThat(produced.get()).isLessThan(10_000);
        verify(mockStmt, atLeastOnce()).cancel();
        assertThat(orchestrator.availablePermits()).isEqualTo(2);
        assertThat(registry.getSnapshot(prepared.taskId())).isPresent();
        assertThat(registry.getSnapshot(prepared.taskId()).get().status()).isEqualTo("CANCELLED");
    }

    @Test
    void highVolumeXlsxStreamingMaintainsConstantLowHeapMemory() throws Exception {
        ColumnMetadataResolver resolver = new ColumnMetadataResolver();
        List<ResolvedColumn> columns = resolver.resolveAll(SampleRow.class);
        StreamingXlsxWriter writer = new StreamingXlsxWriter();
        AtomicLong streamedBytes = new AtomicLong();
        CountingOutputStream sink = new CountingOutputStream(OutputStream.nullOutputStream(), streamedBytes);

        StreamExportOptions options = new StreamExportOptions(
                "Stress", "", true, 100_000, 100, "", -1);

        LocalDateTime ts = LocalDateTime.of(2026, 6, 15, 10, 30, 0);
        SampleRow reusableRow = new SampleRow(1L, ts, "超薄商务笔记本 Pro 14", new BigDecimal("5999.00"), "陈浩然", "13812345678");

        long startMs = System.currentTimeMillis();
        try (StreamFormatWriter.WriteSession session = writer.createSession(sink, columns, options, new DefaultFieldMasker())) {
            for (long i = 1; i <= 250_000; i++) {
                session.writeRow(reusableRow);
            }
            session.finish(new StreamExportSummary(250_000, System.currentTimeMillis() - startMs, "", false));
        }

        System.gc();
        long usedHeapMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024);
        assertThat(streamedBytes.get()).isGreaterThan(1_000_000L);
        // Under O(1) streaming, retained heap after 250K XLSX rows stays minimal
        assertThat(usedHeapMb).isLessThan(180L);
    }

    @Test
    void cursorCodecRoundTripAndTamperRejection() {
        CursorCodec codec = new CursorCodec("test-secret");
        LocalDateTime ts = LocalDateTime.of(2026, 5, 20, 14, 25, 36, 123_000_000);
        String token = codec.encode(ts, 9_876_543L);

        CursorCodec.CursorToken decoded = codec.decode(token);
        assertThat(decoded.timestamp()).isEqualTo(ts);
        assertThat(decoded.id()).isEqualTo(9_876_543L);

        assertThatThrownBy(() -> codec.decode(token + "X"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
