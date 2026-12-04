package com.extream.demo;

import com.extream.demo.dto.CountResultVO;
import com.extream.demo.dto.OrderDetailRowVO;
import com.extream.demo.dto.OrderFilterQuery;
import com.extream.demo.dto.OrderPageRequest;
import com.extream.demo.service.OrderQueryService;
import com.extream.stream.core.StreamExportOrchestrator;
import com.extream.stream.pagination.DualModePageResult;
import com.extream.stream.spi.StreamFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.io.ByteArrayOutputStream;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class OrderDemoIntegrationTest {

    @Autowired
    @Qualifier("primaryDataSource")
    private DataSource primaryDataSource;

    @Autowired
    private OrderQueryService orderQueryService;

    @Autowired
    private StreamExportOrchestrator orchestrator;

    @BeforeEach
    void setupSchemaAndSeed() throws Exception {
        try (Connection conn = primaryDataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("DROP TABLE IF EXISTS t_order_item");
            st.execute("DROP TABLE IF EXISTS t_order");
            st.execute("DROP TABLE IF EXISTS t_customer");

            st.execute("""
                    CREATE TABLE t_customer (
                        customer_id BIGINT PRIMARY KEY,
                        customer_code VARCHAR(32) NOT NULL,
                        customer_name VARCHAR(64) NOT NULL,
                        phone VARCHAR(24) NOT NULL,
                        region_code VARCHAR(32) NOT NULL,
                        vip_level INT NOT NULL,
                        created_at TIMESTAMP(3) NOT NULL
                    )""");
            st.execute("""
                    CREATE TABLE t_order (
                        order_id BIGINT NOT NULL,
                        created_at TIMESTAMP(3) NOT NULL,
                        order_no VARCHAR(40) NOT NULL,
                        customer_id BIGINT NOT NULL,
                        order_status INT NOT NULL,
                        pay_channel INT NOT NULL,
                        total_amount DECIMAL(14,2) NOT NULL,
                        province VARCHAR(32) NOT NULL,
                        remark VARCHAR(128) NOT NULL,
                        PRIMARY KEY (created_at, order_id)
                    )""");
            st.execute("""
                    CREATE TABLE t_order_item (
                        item_id BIGINT NOT NULL,
                        order_created_at TIMESTAMP(3) NOT NULL,
                        order_id BIGINT NOT NULL,
                        customer_id BIGINT NOT NULL,
                        sku_code VARCHAR(32) NOT NULL,
                        product_name VARCHAR(128) NOT NULL,
                        category_name VARCHAR(32) NOT NULL,
                        quantity INT NOT NULL,
                        unit_price DECIMAL(12,2) NOT NULL,
                        line_amount DECIMAL(14,2) NOT NULL,
                        item_status INT NOT NULL,
                        PRIMARY KEY (order_created_at, item_id)
                    )""");

            st.execute("INSERT INTO t_customer VALUES (1, 'CUST001', '张思远', '13812345678', '华东', 4, '2025-01-01 08:00:00')");
            st.execute("INSERT INTO t_customer VALUES (2, 'CUST002', '李浩然', '13987654321', '华南', 2, '2025-01-02 08:00:00')");

            for (int i = 1; i <= 25; i++) {
                String ts = String.format("2026-03-%02d 12:00:00.000", (i % 28) + 1);
                long custId = (i % 2 == 0) ? 2 : 1;
                String cat = (i % 2 == 0) ? "家用电器" : "数码电子";
                st.execute(String.format(
                        "INSERT INTO t_order VALUES (%d, '%s', 'ORD%05d', %d, 4, 1, 1000.00, '浙江省', 'ok')",
                        i, ts, i, custId));
                st.execute(String.format(
                        "INSERT INTO t_order_item VALUES (%d, '%s', %d, %d, 'SKU%03d', '测试商品%d', '%s', 2, 500.00, 1000.00, 1)",
                        i, ts, i, custId, i, i, cat));
            }
        }
        orderQueryService.invalidateCountCache();
    }

    @Test
    void dualModePaginationAndSmartPrunedCountWorkEndToEnd() {
        // 1. Keyset Cursor Page 1 -> Page 2 -> Prev back to Page 1
        OrderPageRequest req = new OrderPageRequest();
        req.setMode("CURSOR");
        req.setPageSize(10);
        DualModePageResult<OrderDetailRowVO> p1 = orderQueryService.queryPage(req);
        assertThat(p1.records()).hasSize(10);
        assertThat(p1.hasPrev()).isFalse();
        assertThat(p1.hasNext()).isTrue();
        assertThat(p1.nextCursor()).isNotBlank();
        assertThat(p1.records().get(0).getOrderStatusName()).isEqualTo("已完成");

        OrderPageRequest req2 = new OrderPageRequest();
        req2.setMode("CURSOR");
        req2.setPageSize(10);
        req2.setCursor(p1.nextCursor());
        req2.setDirection("NEXT");
        DualModePageResult<OrderDetailRowVO> p2 = orderQueryService.queryPage(req2);
        assertThat(p2.records()).hasSize(10);
        assertThat(p2.hasPrev()).isTrue();
        assertThat(p2.hasNext()).isTrue();
        assertThat(p2.records().get(0).getItemId()).isNotEqualTo(p1.records().get(9).getItemId());

        // Navigate PREV from Page 2 back to Page 1
        OrderPageRequest back = new OrderPageRequest();
        back.setMode("CURSOR");
        back.setPageSize(10);
        back.setCursor(p2.prevCursor());
        back.setDirection("PREV");
        DualModePageResult<OrderDetailRowVO> p1Again = orderQueryService.queryPage(back);
        assertThat(p1Again.records().get(0).getItemId()).isEqualTo(p1.records().get(0).getItemId());

        // 2. Shallow Deferred-Join Jump to Page 3 (5 remaining rows)
        OrderPageRequest jump = new OrderPageRequest();
        jump.setMode("OFFSET");
        jump.setPageNum(3);
        jump.setPageSize(10);
        DualModePageResult<OrderDetailRowVO> p3 = orderQueryService.queryPage(jump);
        assertThat(p3.records()).hasSize(5);
        assertThat(p3.hasNext()).isFalse();

        // Reject jump exceeding maxShallowJumpPage
        OrderPageRequest tooDeep = new OrderPageRequest();
        tooDeep.setMode("OFFSET");
        tooDeep.setPageNum(101);
        assertThatThrownBy(() -> orderQueryService.queryPage(tooDeep))
                .isInstanceOf(IllegalArgumentException.class);

        // 3. Smart pruned COUNT + Caffeine cache hit
        OrderFilterQuery itemOnlyFilter = new OrderFilterQuery();
        itemOnlyFilter.setCategoryName("数码电子");
        CountResultVO c1 = orderQueryService.countAsync(itemOnlyFilter);
        assertThat(c1.total()).isEqualTo(13L);
        assertThat(c1.joinPruned()).isTrue();
        assertThat(c1.cached()).isFalse();

        CountResultVO c2 = orderQueryService.countAsync(itemOnlyFilter);
        assertThat(c2.total()).isEqualTo(13L);
        assertThat(c2.cached()).isTrue();
    }

    @Test
    void endToEndThreeTableStreamingExportWorksForXlsxPdfCsvAndTicketTrack() throws Exception {
        for (StreamFormat format : List.of(StreamFormat.XLSX, StreamFormat.PDF, StreamFormat.CSV)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            StreamExportOrchestrator.PreparedExport prepared = orchestrator.prepareDirect(
                    "order-details", format, List.of("itemId", "orderNo", "productName", "customerName", "phone", "lineAmount"),
                    true, null, null);
            orchestrator.executeStream(prepared, out);
            assertThat(out.size()).isGreaterThan(200);
        }

        // Verify fallback Track 2 one-time ticket flow
        StreamExportOrchestrator.TicketResult ticket = orchestrator.issueTicket(
                "order-details", StreamFormat.XLSX, List.of("itemId", "orderNo"), true, "fallback_test", null);
        assertThat(ticket.ticketId()).isNotBlank();
        StreamExportOrchestrator.PreparedExport fromTicket = orchestrator.consumeTicket(ticket.ticketId()).orElseThrow();
        // Ticket must be strictly single-use
        assertThat(orchestrator.consumeTicket(ticket.ticketId())).isEmpty();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        orchestrator.executeStream(fromTicket, out);
        assertThat(out.size()).isGreaterThan(500);
    }
}
