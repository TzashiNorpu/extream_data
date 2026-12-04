package com.extream.demo.provider;

import com.extream.demo.dto.OrderDetailRowVO;
import com.extream.demo.dto.OrderFilterQuery;
import com.extream.demo.mapper.export.OrderExportMapper;
import com.extream.demo.service.OrderLabelEnricher;
import com.extream.stream.spi.StreamExportProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Business provider plugging the 10M-row 3-table order join into {@code stream-engine}.
 * Notice how little boilerplate is required to gain full pure streaming XLSX/PDF/CSV export,
 * dynamic column pruning, masking, concurrency guard, and Statement.cancel() abort support.
 */
@Component
public class OrderStreamExportProvider implements StreamExportProvider<OrderFilterQuery, OrderDetailRowVO> {

    public static final String BIZ_TYPE = "order-details";

    private final OrderExportMapper orderExportMapper;

    public OrderStreamExportProvider(OrderExportMapper orderExportMapper) {
        this.orderExportMapper = orderExportMapper;
    }

    @Override
    public String bizType() {
        return BIZ_TYPE;
    }

    @Override
    public String displayName() {
        return "千万级电商订单全链路明细报表";
    }

    @Override
    public Class<OrderFilterQuery> queryClass() {
        return OrderFilterQuery.class;
    }

    @Override
    public Class<OrderDetailRowVO> rowClass() {
        return OrderDetailRowVO.class;
    }

    @Override
    public void streamQuery(OrderFilterQuery query, Consumer<OrderDetailRowVO> rowConsumer) {
        OrderFilterQuery effective = query == null ? new OrderFilterQuery() : query;
        orderExportMapper.streamOrderDetails(effective, resultContext -> {
            OrderDetailRowVO row = resultContext.getResultObject();
            OrderLabelEnricher.enrich(row);
            rowConsumer.accept(row);
        });
    }

    @Override
    public String describeFilters(OrderFilterQuery q) {
        if (q == null) {
            return "全部数据";
        }
        List<String> parts = new ArrayList<>();
        if (q.getStartTime() != null || q.getEndTime() != null) {
            parts.add("时间:" + (q.getStartTime() != null ? q.getStartTime() : "*")
                    + "~" + (q.getEndTime() != null ? q.getEndTime() : "*"));
        }
        if (q.getCategoryName() != null && !q.getCategoryName().isBlank()) {
            parts.add("类目:" + q.getCategoryName());
        }
        if (q.getOrderStatus() != null) {
            parts.add("订单状态:" + OrderLabelEnricher.orderStatusLabel(q.getOrderStatus()));
        }
        if (q.getRegionCode() != null && !q.getRegionCode().isBlank()) {
            parts.add("大区:" + q.getRegionCode());
        }
        if (q.getVipLevel() != null) {
            parts.add("VIP:" + OrderLabelEnricher.vipLevelLabel(q.getVipLevel()));
        }
        if (q.getOrderNo() != null && !q.getOrderNo().isBlank()) {
            parts.add("订单号:" + q.getOrderNo());
        }
        return parts.isEmpty() ? "全部数据" : String.join(" | ", parts);
    }
}
