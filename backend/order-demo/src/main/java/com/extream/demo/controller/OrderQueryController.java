package com.extream.demo.controller;

import com.extream.demo.dto.CountResultVO;
import com.extream.demo.dto.OrderDetailRowVO;
import com.extream.demo.dto.OrderFilterQuery;
import com.extream.demo.dto.OrderPageRequest;
import com.extream.demo.service.OrderQueryService;
import com.extream.stream.pagination.DualModePageResult;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Endpoints for 10M+ 3-table dual-mode pagination and decoupled async total count.
 */
@RestController
@RequestMapping("/api/orders")
public class OrderQueryController {

    private final OrderQueryService queryService;

    public OrderQueryController(OrderQueryService queryService) {
        this.queryService = queryService;
    }

    @PostMapping("/page")
    public DualModePageResult<OrderDetailRowVO> page(@RequestBody(required = false) OrderPageRequest req) {
        return queryService.queryPage(req == null ? new OrderPageRequest() : req);
    }

    @PostMapping("/count")
    public CountResultVO count(@RequestBody(required = false) OrderFilterQuery filter) {
        return queryService.countAsync(filter);
    }

    @GetMapping("/filter-options")
    public Map<String, Object> filterOptions() {
        return Map.of(
                "categories", List.of("数码电子", "家用电器", "服饰鞋包", "美妆个护", "食品生鲜", "家居家装", "运动户外", "图书文娱"),
                "regions", List.of("华东", "华南", "华北", "西南", "西北", "东北"),
                "provinces", List.of("浙江省", "江苏省", "上海市", "广东省", "北京市", "四川省", "湖北省", "陕西省", "山东省", "福建省"),
                "orderStatuses", List.of(
                        Map.of("value", 1, "label", "待支付"),
                        Map.of("value", 2, "label", "已支付"),
                        Map.of("value", 3, "label", "已发货"),
                        Map.of("value", 4, "label", "已完成"),
                        Map.of("value", 5, "label", "已退款")
                ),
                "payChannels", List.of(
                        Map.of("value", 1, "label", "支付宝"),
                        Map.of("value", 2, "label", "微信支付"),
                        Map.of("value", 3, "label", "银联卡"),
                        Map.of("value", 4, "label", "数字人民币")
                ),
                "vipLevels", List.of(
                        Map.of("value", 1, "label", "普通会员"),
                        Map.of("value", 2, "label", "银卡会员"),
                        Map.of("value", 3, "label", "金卡会员"),
                        Map.of("value", 4, "label", "黑金会员")
                )
        );
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleBadArg(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("code", 400, "message", ex.getMessage()));
    }
}
