-- =============================================================================
-- 标准 MySQL 8.0 / TiDB 兼容 DDL（与 OceanBase 4.3.5 版保持完全一致的表结构与索引）
-- =============================================================================

CREATE DATABASE IF NOT EXISTS extream_demo
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE extream_demo;

DROP TABLE IF EXISTS t_customer;
CREATE TABLE t_customer (
    customer_id     BIGINT          NOT NULL COMMENT '客户主键ID',
    customer_code   VARCHAR(32)     NOT NULL COMMENT '客户编码',
    customer_name   VARCHAR(64)     NOT NULL COMMENT '客户姓名',
    phone           VARCHAR(24)     NOT NULL COMMENT '联系电话（导出支持脱敏）',
    region_code     VARCHAR(32)     NOT NULL COMMENT '所属大区',
    vip_level       TINYINT         NOT NULL DEFAULT 1 COMMENT 'VIP等级: 1-普通 2-银卡 3-金卡 4-黑金',
    created_at      DATETIME(3)     NOT NULL COMMENT '注册时间',
    PRIMARY KEY (customer_id),
    UNIQUE KEY uk_customer_code (customer_code),
    KEY idx_cust_vip_region (vip_level, region_code, customer_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '客户维度表(~50万)';

DROP TABLE IF EXISTS t_order;
CREATE TABLE t_order (
    order_id        BIGINT          NOT NULL COMMENT '订单ID',
    created_at      DATETIME(3)     NOT NULL COMMENT '下单时间',
    order_no        VARCHAR(40)     NOT NULL COMMENT '订单编号',
    customer_id     BIGINT          NOT NULL COMMENT '客户ID',
    order_status    TINYINT         NOT NULL COMMENT '订单状态: 1-待支付 2-已支付 3-已发货 4-已完成 5-已退款',
    pay_channel     TINYINT         NOT NULL COMMENT '支付渠道: 1-支付宝 2-微信 3-银联 4-数字人民币',
    total_amount    DECIMAL(14, 2)  NOT NULL COMMENT '订单总金额',
    province        VARCHAR(32)     NOT NULL COMMENT '收货省份',
    remark          VARCHAR(128)    NOT NULL DEFAULT '' COMMENT '订单备注',
    PRIMARY KEY (created_at, order_id),
    KEY idx_order_status_time (order_status, created_at, order_id),
    KEY idx_order_cust_time (customer_id, created_at, order_id),
    KEY idx_order_no (order_no)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '订单主表(~500万)';

DROP TABLE IF EXISTS t_order_item;
CREATE TABLE t_order_item (
    item_id          BIGINT          NOT NULL COMMENT '明细ID',
    order_created_at DATETIME(3)     NOT NULL COMMENT '订单创建时间',
    order_id         BIGINT          NOT NULL COMMENT '关联订单ID',
    customer_id      BIGINT          NOT NULL COMMENT '冗余客户ID',
    sku_code         VARCHAR(32)     NOT NULL COMMENT 'SKU编码',
    product_name     VARCHAR(128)    NOT NULL COMMENT '商品名称',
    category_name    VARCHAR(32)     NOT NULL COMMENT '商品类目',
    quantity         INT             NOT NULL COMMENT '购买数量',
    unit_price       DECIMAL(12, 2)  NOT NULL COMMENT '商品单价',
    line_amount      DECIMAL(14, 2)  NOT NULL COMMENT '明细小计金额',
    item_status      TINYINT         NOT NULL COMMENT '明细状态: 1-正常 2-已退货 3-换货中',
    PRIMARY KEY (order_created_at, item_id),
    KEY idx_oi_order (order_created_at, order_id),
    KEY idx_oi_cat_time (category_name, order_created_at, item_id),
    KEY idx_oi_cust_time (customer_id, order_created_at, item_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '订单明细表(1000万+)';
