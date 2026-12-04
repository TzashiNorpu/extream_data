package com.extream.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.BufferedWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * High-speed streaming data generator for 100K ~ 10M+ 3-table OceanBase 4.3.5 datasets.
 *
 * <p>Supports two modes:
 * <ul>
 *   <li><b>JDBC Parallel Batch Direct Insert</b>: streams directly into OceanBase/MySQL using
 *       multi-threaded batched PreparedStatements with O(1) memory.</li>
 *   <li><b>Streaming CSV Export for OceanBase Bypass Load</b>: streams 3 CSV files directly to disk
 *       ready for {@code LOAD DATA /*+ direct(true, 0) parallel(8) *\/ LOCAL INFILE}.</li>
 * </ul>
 */
@Service
public class OrderDataGenService {

    private static final Logger log = LoggerFactory.getLogger(OrderDataGenService.class);
    private static final DateTimeFormatter CSV_TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private static final String[] SURNAMES = {"张", "王", "李", "赵", "陈", "刘", "杨", "黄", "周", "吴", "徐", "孙", "胡", "朱", "高", "林"};
    private static final String[] GIVEN = {"伟", "芳", "敏", "静", "强", "磊", "洋", "勇", "艳", "杰", "明", "超", "秀英", "浩然", "子涵", "思远"};
    private static final String[] REGIONS = {"华东", "华南", "华北", "西南", "西北", "东北"};
    private static final String[] PROVINCES = {"浙江省", "江苏省", "上海市", "广东省", "北京市", "四川省", "湖北省", "陕西省", "山东省", "福建省"};
    private static final String[] CATEGORIES = {"数码电子", "家用电器", "服饰鞋包", "美妆个护", "食品生鲜", "家居家装", "运动户外", "图书文娱"};
    private static final String[] PRODUCTS = {
            "超薄商务笔记本 Pro 14", "降噪蓝牙无线耳机 Max", "智能变频滚筒洗衣机", "全自动意式咖啡机",
            "轻量化碳板马拉松跑鞋", "高端蚕丝四季被套装", "玻尿酸修护精华液礼盒", "有机特级初榨橄榄油",
            "机械手感静音无线键盘", "4K HDR 护眼专业显示器", "户外超轻防风冲锋衣", "分布式数据库架构实战"
    };

    private final DataSource primaryDataSource;
    private final OrderQueryService queryService;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private final AtomicLong targetItems = new AtomicLong(0);
    private final AtomicLong generatedCustomers = new AtomicLong(0);
    private final AtomicLong generatedOrders = new AtomicLong(0);
    private final AtomicLong generatedItems = new AtomicLong(0);
    private final AtomicReference<String> status = new AtomicReference<>("IDLE");
    private final AtomicReference<String> mode = new AtomicReference<>("JDBC");
    private final AtomicReference<String> message = new AtomicReference<>("");
    private volatile long startedAtMs = 0L;
    private volatile long finishedAtMs = 0L;

    public OrderDataGenService(@Qualifier("primaryDataSource") DataSource primaryDataSource,
                               OrderQueryService queryService) {
        this.primaryDataSource = primaryDataSource;
        this.queryService = queryService;
    }

    public DataGenStatus startJdbcInsert(long itemCount, int threads, boolean truncateFirst) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("已有造数任务正在运行，请等待完成或先停止");
        }
        long clampedItems = Math.max(1_000L, Math.min(50_000_000L, itemCount));
        int workerThreads = Math.max(1, Math.min(16, threads));
        resetCounters(clampedItems, "JDBC", "正在初始化造数任务...");

        Thread launcher = new Thread(() -> runJdbcGeneration(clampedItems, workerThreads, truncateFirst), "datagen-launcher");
        launcher.setDaemon(true);
        launcher.start();
        return getStatus();
    }

    public DataGenStatus startCsvGeneration(long itemCount, String outputDir) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("已有造数任务正在运行，请等待完成或先停止");
        }
        long clampedItems = Math.max(1_000L, Math.min(50_000_000L, itemCount));
        Path dir = Path.of((outputDir == null || outputDir.isBlank()) ? "datagen_output" : outputDir);
        resetCounters(clampedItems, "CSV", "正在流式生成 OceanBase 旁路导入 CSV...");

        Thread launcher = new Thread(() -> runCsvGeneration(clampedItems, dir), "datagen-csv");
        launcher.setDaemon(true);
        launcher.start();
        return getStatus();
    }

    public DataGenStatus stop() {
        if (running.get()) {
            stopRequested.set(true);
            message.set("正在优雅中止造数任务...");
        }
        return getStatus();
    }

    public DataGenStatus getStatus() {
        long end = finishedAtMs > 0 ? finishedAtMs : (startedAtMs > 0 ? System.currentTimeMillis() : 0);
        long elapsedMs = startedAtMs > 0 ? Math.max(1L, end - startedAtMs) : 0L;
        long items = generatedItems.get();
        long itemsPerSec = elapsedMs > 0 ? (items * 1000L) / elapsedMs : 0L;
        return new DataGenStatus(
                running.get(),
                status.get(),
                mode.get(),
                targetItems.get(),
                generatedCustomers.get(),
                generatedOrders.get(),
                items,
                elapsedMs,
                itemsPerSec,
                message.get()
        );
    }

    private void resetCounters(long items, String runMode, String msg) {
        stopRequested.set(false);
        targetItems.set(items);
        generatedCustomers.set(0);
        generatedOrders.set(0);
        generatedItems.set(0);
        status.set("RUNNING");
        mode.set(runMode);
        message.set(msg);
        startedAtMs = System.currentTimeMillis();
        finishedAtMs = 0L;
    }

    private void runJdbcGeneration(long totalItems, int threads, boolean truncateFirst) {
        long totalOrders = Math.max(500L, totalItems / 2); // avg 2 items per order
        long totalCustomers = Math.max(200L, Math.min(500_000L, totalItems / 20));
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            if (truncateFirst) {
                message.set("清空旧表数据 (TRUNCATE)...");
                try (Connection conn = primaryDataSource.getConnection(); Statement st = conn.createStatement()) {
                    st.execute("TRUNCATE TABLE t_order_item");
                    st.execute("TRUNCATE TABLE t_order");
                    st.execute("TRUNCATE TABLE t_customer");
                }
            }

            // Phase 1: Customers
            message.set(String.format("阶段 1/2: 并发写入客户维表 (%,d 行)...", totalCustomers));
            insertCustomersParallel(pool, threads, totalCustomers);
            if (stopRequested.get()) {
                finish("STOPPED", "用户已手动中止造数");
                return;
            }

            // Phase 2: Orders + Order Items (2 items/order -> exact partition key alignment)
            message.set(String.format("阶段 2/2: 并发写入订单主表(%,d) + 明细表(%,d)...", totalOrders, totalItems));
            insertOrdersAndItemsParallel(pool, threads, totalCustomers, totalOrders, totalItems);

            queryService.invalidateCountCache();
            if (stopRequested.get()) {
                finish("STOPPED", "造数已中途停止");
            } else {
                finish("COMPLETED", String.format("完成！共写入客户 %,d / 订单 %,d / 明细 %,d 行",
                        generatedCustomers.get(), generatedOrders.get(), generatedItems.get()));
            }
        } catch (Exception e) {
            log.error("JDBC data generation failed", e);
            finish("FAILED", "造数失败: " + e.getMessage());
        } finally {
            pool.shutdownNow();
            running.set(false);
        }
    }

    private void insertCustomersParallel(ExecutorService pool, int threads, long totalCustomers) throws Exception {
        long chunk = (totalCustomers + threads - 1) / threads;
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            long startId = t * chunk + 1;
            long endId = Math.min(totalCustomers, (t + 1) * chunk);
            if (startId > endId) continue;
            final int seed = t + 101;
            futures.add(pool.submit(() -> {
                String sql = "INSERT INTO t_customer (customer_id, customer_code, customer_name, phone, region_code, vip_level, created_at) VALUES (?,?,?,?,?,?,?)";
                SplittableRandom rnd = new SplittableRandom(seed);
                long baseEpochMs = LocalDateTime.of(2024, 1, 1, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
                try (Connection conn = primaryDataSource.getConnection()) {
                    conn.setAutoCommit(false);
                    try (PreparedStatement ps = conn.prepareStatement(sql)) {
                        int batch = 0;
                        for (long id = startId; id <= endId && !stopRequested.get(); id++) {
                            ps.setLong(1, id);
                            ps.setString(2, String.format("CUST%09d", id));
                            ps.setString(3, SURNAMES[rnd.nextInt(SURNAMES.length)] + GIVEN[rnd.nextInt(GIVEN.length)]);
                            ps.setString(4, "1" + (3 + rnd.nextInt(6)) + String.format("%09d", rnd.nextInt(1_000_000_000)));
                            ps.setString(5, REGIONS[rnd.nextInt(REGIONS.length)]);
                            ps.setInt(6, 1 + rnd.nextInt(4));
                            ps.setTimestamp(7, new Timestamp(baseEpochMs + rnd.nextLong(365L * 86400_000L)));
                            ps.addBatch();
                            batch++;
                            if (batch >= 2000) {
                                ps.executeBatch();
                                conn.commit();
                                generatedCustomers.addAndGet(batch);
                                batch = 0;
                            }
                        }
                        if (batch > 0) {
                            ps.executeBatch();
                            conn.commit();
                            generatedCustomers.addAndGet(batch);
                        }
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }));
        }
        for (Future<?> f : futures) {
            f.get();
        }
    }

    private void insertOrdersAndItemsParallel(ExecutorService pool,
                                              int threads,
                                              long totalCustomers,
                                              long totalOrders,
                                              long totalItems) throws Exception {
        long orderChunk = (totalOrders + threads - 1) / threads;
        long startEpochMs = LocalDateTime.of(2025, 1, 1, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
        long spanMs = 700L * 86400_000L; // spans 2025-01 ~ 2026-12 partitions evenly

        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            long startOrder = t * orderChunk + 1;
            long endOrder = Math.min(totalOrders, (t + 1) * orderChunk);
            if (startOrder > endOrder) continue;
            final int seed = t + 2026;
            futures.add(pool.submit(() -> {
                String orderSql = "INSERT INTO t_order (order_id, created_at, order_no, customer_id, order_status, pay_channel, total_amount, province, remark) VALUES (?,?,?,?,?,?,?,?,?)";
                String itemSql = "INSERT INTO t_order_item (item_id, order_created_at, order_id, customer_id, sku_code, product_name, category_name, quantity, unit_price, line_amount, item_status) VALUES (?,?,?,?,?,?,?,?,?,?,?)";
                SplittableRandom rnd = new SplittableRandom(seed);
                try (Connection conn = primaryDataSource.getConnection()) {
                    conn.setAutoCommit(false);
                    try (PreparedStatement orderPs = conn.prepareStatement(orderSql);
                         PreparedStatement itemPs = conn.prepareStatement(itemSql)) {
                        int orderBatch = 0;
                        int itemBatch = 0;
                        for (long orderId = startOrder; orderId <= endOrder && !stopRequested.get(); orderId++) {
                            long tsMs = startEpochMs + ((orderId * 9973L + rnd.nextInt(1000)) % spanMs);
                            Timestamp ts = new Timestamp(tsMs);
                            long customerId = 1 + rnd.nextLong(totalCustomers);

                            long baseItemId = (orderId - 1) * 2 + 1;
                            int itemsForOrder = (baseItemId + 1 <= totalItems) ? 2 : 1;
                            BigDecimal orderTotal = BigDecimal.ZERO;

                            for (int k = 0; k < itemsForOrder; k++) {
                                long itemId = baseItemId + k;
                                int qty = 1 + rnd.nextInt(5);
                                BigDecimal unitPrice = BigDecimal.valueOf(1900 + rnd.nextInt(498000), 2)
                                        .setScale(2, RoundingMode.HALF_UP);
                                BigDecimal lineAmt = unitPrice.multiply(BigDecimal.valueOf(qty));
                                orderTotal = orderTotal.add(lineAmt);

                                int prodIdx = rnd.nextInt(PRODUCTS.length);
                                itemPs.setLong(1, itemId);
                                itemPs.setTimestamp(2, ts);
                                itemPs.setLong(3, orderId);
                                itemPs.setLong(4, customerId);
                                itemPs.setString(5, String.format("SKU%06d", 1000 + rnd.nextInt(90000)));
                                itemPs.setString(6, PRODUCTS[prodIdx]);
                                itemPs.setString(7, CATEGORIES[prodIdx % CATEGORIES.length]);
                                itemPs.setInt(8, qty);
                                itemPs.setBigDecimal(9, unitPrice);
                                itemPs.setBigDecimal(10, lineAmt);
                                itemPs.setInt(11, rnd.nextInt(20) == 0 ? 2 : 1);
                                itemPs.addBatch();
                                itemBatch++;
                            }

                            orderPs.setLong(1, orderId);
                            orderPs.setTimestamp(2, ts);
                            orderPs.setString(3, String.format("ORD2026%011d", orderId));
                            orderPs.setLong(4, customerId);
                            orderPs.setInt(5, 1 + rnd.nextInt(5));
                            orderPs.setInt(6, 1 + rnd.nextInt(4));
                            orderPs.setBigDecimal(7, orderTotal);
                            orderPs.setString(8, PROVINCES[rnd.nextInt(PROVINCES.length)]);
                            orderPs.setString(9, "常规履约单");
                            orderPs.addBatch();
                            orderBatch++;

                            if (orderBatch >= 1500) {
                                orderPs.executeBatch();
                                itemPs.executeBatch();
                                conn.commit();
                                generatedOrders.addAndGet(orderBatch);
                                generatedItems.addAndGet(itemBatch);
                                orderBatch = 0;
                                itemBatch = 0;
                            }
                        }
                        if (orderBatch > 0) {
                            orderPs.executeBatch();
                            itemPs.executeBatch();
                            conn.commit();
                            generatedOrders.addAndGet(orderBatch);
                            generatedItems.addAndGet(itemBatch);
                        }
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }));
        }
        for (Future<?> f : futures) {
            f.get();
        }
    }

    private void runCsvGeneration(long totalItems, Path dir) {
        long totalOrders = Math.max(500L, totalItems / 2);
        long totalCustomers = Math.max(200L, Math.min(500_000L, totalItems / 20));
        try {
            Files.createDirectories(dir);
            SplittableRandom rnd = new SplittableRandom(42);
            long custBaseMs = LocalDateTime.of(2024, 1, 1, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
            long ordBaseMs = LocalDateTime.of(2025, 1, 1, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
            long spanMs = 700L * 86400_000L;

            Path custFile = dir.resolve("t_customer.csv");
            Path ordFile = dir.resolve("t_order.csv");
            Path itemFile = dir.resolve("t_order_item.csv");

            try (BufferedWriter cw = Files.newBufferedWriter(custFile, StandardCharsets.UTF_8)) {
                for (long id = 1; id <= totalCustomers && !stopRequested.get(); id++) {
                    LocalDateTime ts = LocalDateTime.ofEpochSecond((custBaseMs + rnd.nextLong(365L * 86400_000L)) / 1000, 0, ZoneOffset.UTC);
                    cw.write(id + "," + String.format("CUST%09d", id) + ","
                            + SURNAMES[rnd.nextInt(SURNAMES.length)] + GIVEN[rnd.nextInt(GIVEN.length)] + ","
                            + "1" + (3 + rnd.nextInt(6)) + String.format("%09d", rnd.nextInt(1_000_000_000)) + ","
                            + REGIONS[rnd.nextInt(REGIONS.length)] + ","
                            + (1 + rnd.nextInt(4)) + ","
                            + CSV_TS.format(ts) + "\n");
                    if ((id & 0xFFF) == 0) generatedCustomers.set(id);
                }
                generatedCustomers.set(totalCustomers);
            }

            try (BufferedWriter ow = Files.newBufferedWriter(ordFile, StandardCharsets.UTF_8);
                 BufferedWriter iw = Files.newBufferedWriter(itemFile, StandardCharsets.UTF_8)) {
                for (long orderId = 1; orderId <= totalOrders && !stopRequested.get(); orderId++) {
                    long tsMs = ordBaseMs + ((orderId * 9973L + rnd.nextInt(1000)) % spanMs);
                    LocalDateTime ldt = LocalDateTime.ofEpochSecond(tsMs / 1000, (int) ((tsMs % 1000) * 1_000_000), ZoneOffset.UTC);
                    String tsStr = CSV_TS.format(ldt);
                    long customerId = 1 + rnd.nextLong(totalCustomers);
                    long baseItemId = (orderId - 1) * 2 + 1;
                    int itemsForOrder = (baseItemId + 1 <= totalItems) ? 2 : 1;
                    BigDecimal orderTotal = BigDecimal.ZERO;

                    for (int k = 0; k < itemsForOrder; k++) {
                        long itemId = baseItemId + k;
                        int qty = 1 + rnd.nextInt(5);
                        BigDecimal unitPrice = BigDecimal.valueOf(1900 + rnd.nextInt(498000), 2);
                        BigDecimal lineAmt = unitPrice.multiply(BigDecimal.valueOf(qty));
                        orderTotal = orderTotal.add(lineAmt);
                        int prodIdx = rnd.nextInt(PRODUCTS.length);
                        iw.write(itemId + "," + tsStr + "," + orderId + "," + customerId + ","
                                + String.format("SKU%06d", 1000 + rnd.nextInt(90000)) + ","
                                + PRODUCTS[prodIdx] + ","
                                + CATEGORIES[prodIdx % CATEGORIES.length] + ","
                                + qty + "," + unitPrice + "," + lineAmt + ","
                                + (rnd.nextInt(20) == 0 ? 2 : 1) + "\n");
                    }
                    ow.write(orderId + "," + tsStr + "," + String.format("ORD2026%011d", orderId) + ","
                            + customerId + "," + (1 + rnd.nextInt(5)) + "," + (1 + rnd.nextInt(4)) + ","
                            + orderTotal + "," + PROVINCES[rnd.nextInt(PROVINCES.length)] + ",常规履约单\n");
                    if ((orderId & 0xFFF) == 0) {
                        generatedOrders.set(orderId);
                        generatedItems.set(Math.min(totalItems, orderId * 2));
                    }
                }
                generatedOrders.set(totalOrders);
                generatedItems.set(totalItems);
            }

            finish(stopRequested.get() ? "STOPPED" : "COMPLETED",
                    "CSV 流式生成完成，目录: " + dir.toAbsolutePath() + "（可执行 OB LOAD DATA 旁路极速导入）");
        } catch (IOException e) {
            log.error("CSV data generation failed", e);
            finish("FAILED", "CSV 生成失败: " + e.getMessage());
        } finally {
            running.set(false);
        }
    }

    private void finish(String finalStatus, String msg) {
        status.set(finalStatus);
        message.set(msg);
        finishedAtMs = System.currentTimeMillis();
    }

    public record DataGenStatus(
            boolean running,
            String status,
            String mode,
            long targetItems,
            long generatedCustomers,
            long generatedOrders,
            long generatedItems,
            long elapsedMs,
            long itemsPerSec,
            String message
    ) {}
}
