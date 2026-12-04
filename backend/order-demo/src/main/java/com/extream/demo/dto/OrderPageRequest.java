package com.extream.demo.dto;

/**
 * Dual-mode pagination request supporting both Keyset Cursor mode and shallow Deferred-Join page jump.
 */
public class OrderPageRequest {

    /** CURSOR (default) or OFFSET (shallow jump <= maxShallowJumpPage). */
    private String mode = "CURSOR";

    /** Opaque signed cursor token returned by previous response. */
    private String cursor;

    /** NEXT (default) or PREV when in CURSOR mode. */
    private String direction = "NEXT";

    /** 1-based page number when mode == OFFSET. */
    private Integer pageNum = 1;

    /** Rows per page (clamped to 10..200). */
    private Integer pageSize = 50;

    private OrderFilterQuery filter = new OrderFilterQuery();

    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }

    public String getCursor() { return cursor; }
    public void setCursor(String cursor) { this.cursor = cursor; }

    public String getDirection() { return direction; }
    public void setDirection(String direction) { this.direction = direction; }

    public Integer getPageNum() { return pageNum; }
    public void setPageNum(Integer pageNum) { this.pageNum = pageNum; }

    public Integer getPageSize() { return pageSize; }
    public void setPageSize(Integer pageSize) { this.pageSize = pageSize; }

    public OrderFilterQuery getFilter() { return filter == null ? new OrderFilterQuery() : filter; }
    public void setFilter(OrderFilterQuery filter) { this.filter = filter; }
}
