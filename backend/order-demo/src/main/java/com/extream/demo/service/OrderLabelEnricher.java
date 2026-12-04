package com.extream.demo.service;

import com.extream.demo.dto.OrderDetailRowVO;

/**
 * Fast zero-allocation label enrichment avoiding SQL CASE WHEN overhead on 10M+ streaming rows.
 */
public final class OrderLabelEnricher {

    private OrderLabelEnricher() {}

    public static void enrich(OrderDetailRowVO row) {
        if (row == null) {
            return;
        }
        row.setOrderStatusName(orderStatusLabel(row.getOrderStatus()));
        row.setPayChannelName(payChannelLabel(row.getPayChannel()));
        row.setItemStatusName(itemStatusLabel(row.getItemStatus()));
        row.setVipLevelName(vipLevelLabel(row.getVipLevel()));
    }

    public static String orderStatusLabel(Integer code) {
        if (code == null) return "-";
        return switch (code) {
            case 1 -> "待支付";
            case 2 -> "已支付";
            case 3 -> "已发货";
            case 4 -> "已完成";
            case 5 -> "已退款";
            default -> "未知(" + code + ")";
        };
    }

    public static String payChannelLabel(Integer code) {
        if (code == null) return "-";
        return switch (code) {
            case 1 -> "支付宝";
            case 2 -> "微信支付";
            case 3 -> "银联卡";
            case 4 -> "数字人民币";
            default -> "其他";
        };
    }

    public static String itemStatusLabel(Integer code) {
        if (code == null) return "-";
        return switch (code) {
            case 1 -> "正常";
            case 2 -> "已退货";
            case 3 -> "换货中";
            default -> "未知";
        };
    }

    public static String vipLevelLabel(Integer code) {
        if (code == null) return "-";
        return switch (code) {
            case 1 -> "普通会员";
            case 2 -> "银卡会员";
            case 3 -> "金卡会员";
            case 4 -> "黑金会员";
            default -> "普通会员";
        };
    }
}
