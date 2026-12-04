package com.extream.demo.dto;

import com.extream.stream.annotation.MaskType;
import com.extream.stream.annotation.StreamColumn;
import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Flat 3-table joined row VO (t_order_item JOIN t_order JOIN t_customer).
 * Declaratively annotated with {@link StreamColumn} for zero-boilerplate streaming XLSX/PDF/CSV export.
 */
public class OrderDetailRowVO {

    @StreamColumn(title = "明细ID", order = 1, width = 16, numberStyle = "integer", align = "RIGHT")
    private Long itemId;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @StreamColumn(title = "下单时间", order = 2, width = 22, datePattern = "yyyy-MM-dd HH:mm:ss", align = "CENTER")
    private LocalDateTime orderCreatedAt;

    @StreamColumn(title = "订单编号", order = 3, width = 24)
    private String orderNo;

    @StreamColumn(title = "订单状态", order = 4, width = 12, align = "CENTER")
    private String orderStatusName;

    @StreamColumn(title = "支付渠道", order = 5, width = 12, align = "CENTER")
    private String payChannelName;

    @StreamColumn(title = "SKU编码", order = 6, width = 16)
    private String skuCode;

    @StreamColumn(title = "商品名称", order = 7, width = 28)
    private String productName;

    @StreamColumn(title = "商品类目", order = 8, width = 14, align = "CENTER")
    private String categoryName;

    @StreamColumn(title = "数量", order = 9, width = 10, numberStyle = "integer", align = "RIGHT")
    private Integer quantity;

    @StreamColumn(title = "单价(元)", order = 10, width = 14, numberStyle = "currency", align = "RIGHT")
    private BigDecimal unitPrice;

    @StreamColumn(title = "明细金额(元)", order = 11, width = 16, numberStyle = "currency", align = "RIGHT")
    private BigDecimal lineAmount;

    @StreamColumn(title = "订单总额(元)", order = 12, width = 16, numberStyle = "currency", align = "RIGHT", defaultSelected = false)
    private BigDecimal orderTotalAmount;

    @StreamColumn(title = "明细状态", order = 13, width = 12, align = "CENTER")
    private String itemStatusName;

    @StreamColumn(title = "客户编码", order = 14, width = 16, defaultSelected = false)
    private String customerCode;

    @StreamColumn(title = "客户姓名", order = 15, width = 14, mask = MaskType.NAME)
    private String customerName;

    @StreamColumn(title = "联系电话", order = 16, width = 16, mask = MaskType.PHONE, align = "CENTER")
    private String phone;

    @StreamColumn(title = "所属大区", order = 17, width = 12, align = "CENTER")
    private String regionCode;

    @StreamColumn(title = "收货省份", order = 18, width = 12, align = "CENTER")
    private String province;

    @StreamColumn(title = "VIP等级", order = 19, width = 12, align = "CENTER")
    private String vipLevelName;

    // Raw codes (used for UI tag styling, not exported by default)
    private Integer orderStatus;
    private Integer payChannel;
    private Integer itemStatus;
    private Integer vipLevel;

    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }

    public LocalDateTime getOrderCreatedAt() { return orderCreatedAt; }
    public void setOrderCreatedAt(LocalDateTime orderCreatedAt) { this.orderCreatedAt = orderCreatedAt; }

    public String getOrderNo() { return orderNo; }
    public void setOrderNo(String orderNo) { this.orderNo = orderNo; }

    public String getOrderStatusName() { return orderStatusName; }
    public void setOrderStatusName(String orderStatusName) { this.orderStatusName = orderStatusName; }

    public String getPayChannelName() { return payChannelName; }
    public void setPayChannelName(String payChannelName) { this.payChannelName = payChannelName; }

    public String getSkuCode() { return skuCode; }
    public void setSkuCode(String skuCode) { this.skuCode = skuCode; }

    public String getProductName() { return productName; }
    public void setProductName(String productName) { this.productName = productName; }

    public String getCategoryName() { return categoryName; }
    public void setCategoryName(String categoryName) { this.categoryName = categoryName; }

    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }

    public BigDecimal getUnitPrice() { return unitPrice; }
    public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = unitPrice; }

    public BigDecimal getLineAmount() { return lineAmount; }
    public void setLineAmount(BigDecimal lineAmount) { this.lineAmount = lineAmount; }

    public BigDecimal getOrderTotalAmount() { return orderTotalAmount; }
    public void setOrderTotalAmount(BigDecimal orderTotalAmount) { this.orderTotalAmount = orderTotalAmount; }

    public String getItemStatusName() { return itemStatusName; }
    public void setItemStatusName(String itemStatusName) { this.itemStatusName = itemStatusName; }

    public String getCustomerCode() { return customerCode; }
    public void setCustomerCode(String customerCode) { this.customerCode = customerCode; }

    public String getCustomerName() { return customerName; }
    public void setCustomerName(String customerName) { this.customerName = customerName; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public String getRegionCode() { return regionCode; }
    public void setRegionCode(String regionCode) { this.regionCode = regionCode; }

    public String getProvince() { return province; }
    public void setProvince(String province) { this.province = province; }

    public String getVipLevelName() { return vipLevelName; }
    public void setVipLevelName(String vipLevelName) { this.vipLevelName = vipLevelName; }

    public Integer getOrderStatus() { return orderStatus; }
    public void setOrderStatus(Integer orderStatus) { this.orderStatus = orderStatus; }

    public Integer getPayChannel() { return payChannel; }
    public void setPayChannel(Integer payChannel) { this.payChannel = payChannel; }

    public Integer getItemStatus() { return itemStatus; }
    public void setItemStatus(Integer itemStatus) { this.itemStatus = itemStatus; }

    public Integer getVipLevel() { return vipLevel; }
    public void setVipLevel(Integer vipLevel) { this.vipLevel = vipLevel; }
}
