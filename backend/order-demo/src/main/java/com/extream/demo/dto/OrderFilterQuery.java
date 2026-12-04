package com.extream.demo.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * Multi-table filter query spanning t_order_item, t_order, and t_customer.
 */
public class OrderFilterQuery {

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime startTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;

    // t_order_item filters
    private String categoryName;
    private Integer itemStatus;
    private BigDecimal minAmount;
    private BigDecimal maxAmount;

    // t_order filters
    private String orderNo;
    private Integer orderStatus;
    private Integer payChannel;
    private String province;

    // t_customer filters
    private String customerName;
    private String regionCode;
    private Integer vipLevel;

    public boolean hasOrderTableFilters() {
        return isNotBlank(orderNo) || orderStatus != null || payChannel != null || isNotBlank(province);
    }

    public boolean hasCustomerTableFilters() {
        return isNotBlank(customerName) || isNotBlank(regionCode) || vipLevel != null;
    }

    public String cacheKey() {
        return Objects.toString(startTime, "") + "|" +
                Objects.toString(endTime, "") + "|" +
                Objects.toString(categoryName, "") + "|" +
                Objects.toString(itemStatus, "") + "|" +
                Objects.toString(minAmount, "") + "|" +
                Objects.toString(maxAmount, "") + "|" +
                Objects.toString(orderNo, "") + "|" +
                Objects.toString(orderStatus, "") + "|" +
                Objects.toString(payChannel, "") + "|" +
                Objects.toString(province, "") + "|" +
                Objects.toString(customerName, "") + "|" +
                Objects.toString(regionCode, "") + "|" +
                Objects.toString(vipLevel, "");
    }

    private static boolean isNotBlank(String s) {
        return s != null && !s.isBlank();
    }

    public LocalDateTime getStartTime() { return startTime; }
    public void setStartTime(LocalDateTime startTime) { this.startTime = startTime; }

    public LocalDateTime getEndTime() { return endTime; }
    public void setEndTime(LocalDateTime endTime) { this.endTime = endTime; }

    public String getCategoryName() { return categoryName; }
    public void setCategoryName(String categoryName) { this.categoryName = categoryName; }

    public Integer getItemStatus() { return itemStatus; }
    public void setItemStatus(Integer itemStatus) { this.itemStatus = itemStatus; }

    public BigDecimal getMinAmount() { return minAmount; }
    public void setMinAmount(BigDecimal minAmount) { this.minAmount = minAmount; }

    public BigDecimal getMaxAmount() { return maxAmount; }
    public void setMaxAmount(BigDecimal maxAmount) { this.maxAmount = maxAmount; }

    public String getOrderNo() { return orderNo; }
    public void setOrderNo(String orderNo) { this.orderNo = orderNo; }

    public Integer getOrderStatus() { return orderStatus; }
    public void setOrderStatus(Integer orderStatus) { this.orderStatus = orderStatus; }

    public Integer getPayChannel() { return payChannel; }
    public void setPayChannel(Integer payChannel) { this.payChannel = payChannel; }

    public String getProvince() { return province; }
    public void setProvince(String province) { this.province = province; }

    public String getCustomerName() { return customerName; }
    public void setCustomerName(String customerName) { this.customerName = customerName; }

    public String getRegionCode() { return regionCode; }
    public void setRegionCode(String regionCode) { this.regionCode = regionCode; }

    public Integer getVipLevel() { return vipLevel; }
    public void setVipLevel(Integer vipLevel) { this.vipLevel = vipLevel; }
}
