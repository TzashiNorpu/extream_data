-- =============================================================================
-- OceanBase 4.3.5 (MySQL 模式) 千万级三表关联 DDL 与调优脚本
-- 核心设计：
--   1. TableGroup (tg_order_chain, SHARDING='PARTITION') + 同构按月 RANGE COLUMNS 分区
--      实现 t_order_item JOIN t_order 本地 Partition-Wise Join 与时间分区裁剪
--   2. 复合聚簇主键 (order_created_at, item_id) 天然支撑千万级 Keyset 游标分页，零 Filesort
--   3. 维度表 t_customer 在多节点集群中可开启 DUPLICATE_SCOPE='cluster' 复制表，彻底消除跨机 Shuffle
-- =============================================================================

CREATE DATABASE IF NOT EXISTS extream_demo
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_general_ci;

USE extream_demo;

-- 1. 创建分区对齐表组（TableGroup）
CREATE TABLEGROUP IF NOT EXISTS tg_order_chain SHARDING = 'PARTITION';

-- 2. 客户维度表（~50万行；多节点集群部署时可追加 DUPLICATE_SCOPE = 'cluster'）
DROP TABLE IF EXISTS t_customer;
CREATE TABLE t_customer (
    customer_id     BIGINT          NOT NULL COMMENT '客户主键ID',
    customer_code   VARCHAR(32)     NOT NULL COMMENT '客户编码',
    customer_name   VARCHAR(64)     NOT NULL COMMENT '客户姓名',
    phone           VARCHAR(24)     NOT NULL COMMENT '联系电话（导出支持脱敏）',
    region_code     VARCHAR(32)     NOT NULL COMMENT '所属大区（华东/华南/华北/西南/西北/东北）',
    vip_level       TINYINT         NOT NULL DEFAULT 1 COMMENT 'VIP等级: 1-普通 2-银卡 3-金卡 4-黑金',
    created_at      DATETIME(3)     NOT NULL COMMENT '注册时间',
    PRIMARY KEY (customer_id),
    UNIQUE KEY uk_customer_code (customer_code),
    KEY idx_cust_vip_region (vip_level, region_code, customer_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '客户维度表(~50万)';

-- 3. 订单主表（~500万行，与明细表绑定同一表组 tg_order_chain）
DROP TABLE IF EXISTS t_order;
CREATE TABLE t_order (
    order_id        BIGINT          NOT NULL COMMENT '订单ID',
    created_at      DATETIME(3)     NOT NULL COMMENT '下单时间（分区键）',
    order_no        VARCHAR(40)     NOT NULL COMMENT '订单编号',
    customer_id     BIGINT          NOT NULL COMMENT '客户ID',
    order_status    TINYINT         NOT NULL COMMENT '订单状态: 1-待支付 2-已支付 3-已发货 4-已完成 5-已退款',
    pay_channel     TINYINT         NOT NULL COMMENT '支付渠道: 1-支付宝 2-微信 3-银联 4-数字人民币',
    total_amount    DECIMAL(14, 2)  NOT NULL COMMENT '订单总金额',
    province        VARCHAR(32)     NOT NULL COMMENT '收货省份',
    remark          VARCHAR(128)    NOT NULL DEFAULT '' COMMENT '订单备注',
    PRIMARY KEY (created_at, order_id),
    KEY idx_order_status_time (order_status, created_at, order_id) LOCAL,
    KEY idx_order_cust_time (customer_id, created_at, order_id) LOCAL,
    KEY idx_order_no (order_no) GLOBAL
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  TABLEGROUP = 'tg_order_chain'
  COMMENT = '订单主表(~500万)'
  PARTITION BY RANGE COLUMNS (created_at) (
      PARTITION p202501 VALUES LESS THAN ('2025-02-01 00:00:00.000'),
      PARTITION p202502 VALUES LESS THAN ('2025-03-01 00:00:00.000'),
      PARTITION p202503 VALUES LESS THAN ('2025-04-01 00:00:00.000'),
      PARTITION p202504 VALUES LESS THAN ('2025-05-01 00:00:00.000'),
      PARTITION p202505 VALUES LESS THAN ('2025-06-01 00:00:00.000'),
      PARTITION p202506 VALUES LESS THAN ('2025-07-01 00:00:00.000'),
      PARTITION p202507 VALUES LESS THAN ('2025-08-01 00:00:00.000'),
      PARTITION p202508 VALUES LESS THAN ('2025-09-01 00:00:00.000'),
      PARTITION p202509 VALUES LESS THAN ('2025-10-01 00:00:00.000'),
      PARTITION p202510 VALUES LESS THAN ('2025-11-01 00:00:00.000'),
      PARTITION p202511 VALUES LESS THAN ('2025-12-01 00:00:00.000'),
      PARTITION p202512 VALUES LESS THAN ('2026-01-01 00:00:00.000'),
      PARTITION p202601 VALUES LESS THAN ('2026-02-01 00:00:00.000'),
      PARTITION p202602 VALUES LESS THAN ('2026-03-01 00:00:00.000'),
      PARTITION p202603 VALUES LESS THAN ('2026-04-01 00:00:00.000'),
      PARTITION p202604 VALUES LESS THAN ('2026-05-01 00:00:00.000'),
      PARTITION p202605 VALUES LESS THAN ('2026-06-01 00:00:00.000'),
      PARTITION p202606 VALUES LESS THAN ('2026-07-01 00:00:00.000'),
      PARTITION p202607 VALUES LESS THAN ('2026-08-01 00:00:00.000'),
      PARTITION p202608 VALUES LESS THAN ('2026-09-01 00:00:00.000'),
      PARTITION p202609 VALUES LESS THAN ('2026-10-01 00:00:00.000'),
      PARTITION p202610 VALUES LESS THAN ('2026-11-01 00:00:00.000'),
      PARTITION p202611 VALUES LESS THAN ('2026-12-01 00:00:00.000'),
      PARTITION p202612 VALUES LESS THAN ('2027-01-01 00:00:00.000'),
      PARTITION pmax    VALUES LESS THAN (MAXVALUE)
  );

-- 4. 订单明细表（1000万+核心驱动表，与 t_order 分区完全对齐）
DROP TABLE IF EXISTS t_order_item;
CREATE TABLE t_order_item (
    item_id          BIGINT          NOT NULL COMMENT '明细ID',
    order_created_at DATETIME(3)     NOT NULL COMMENT '订单创建时间（与主表对齐的分区键）',
    order_id         BIGINT          NOT NULL COMMENT '关联订单ID',
    customer_id      BIGINT          NOT NULL COMMENT '冗余客户ID（支持直接下推过滤）',
    sku_code         VARCHAR(32)     NOT NULL COMMENT 'SKU编码',
    product_name     VARCHAR(128)    NOT NULL COMMENT '商品名称',
    category_name    VARCHAR(32)     NOT NULL COMMENT '商品类目',
    quantity         INT             NOT NULL COMMENT '购买数量',
    unit_price       DECIMAL(12, 2)  NOT NULL COMMENT '商品单价',
    line_amount      DECIMAL(14, 2)  NOT NULL COMMENT '明细小计金额',
    item_status      TINYINT         NOT NULL COMMENT '明细状态: 1-正常 2-已退货 3-换货中',
    PRIMARY KEY (order_created_at, item_id),
    KEY idx_oi_order (order_created_at, order_id) LOCAL,
    KEY idx_oi_cat_time (category_name, order_created_at, item_id) LOCAL,
    KEY idx_oi_cust_time (customer_id, order_created_at, item_id) LOCAL
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  TABLEGROUP = 'tg_order_chain'
  COMMENT = '订单明细表(1000万+)'
  PARTITION BY RANGE COLUMNS (order_created_at) (
      PARTITION p202501 VALUES LESS THAN ('2025-02-01 00:00:00.000'),
      PARTITION p202502 VALUES LESS THAN ('2025-03-01 00:00:00.000'),
      PARTITION p202503 VALUES LESS THAN ('2025-04-01 00:00:00.000'),
      PARTITION p202504 VALUES LESS THAN ('2025-05-01 00:00:00.000'),
      PARTITION p202505 VALUES LESS THAN ('2025-06-01 00:00:00.000'),
      PARTITION p202506 VALUES LESS THAN ('2025-07-01 00:00:00.000'),
      PARTITION p202507 VALUES LESS THAN ('2025-08-01 00:00:00.000'),
      PARTITION p202508 VALUES LESS THAN ('2025-09-01 00:00:00.000'),
      PARTITION p202509 VALUES LESS THAN ('2025-10-01 00:00:00.000'),
      PARTITION p202510 VALUES LESS THAN ('2025-11-01 00:00:00.000'),
      PARTITION p202511 VALUES LESS THAN ('2025-12-01 00:00:00.000'),
      PARTITION p202512 VALUES LESS THAN ('2026-01-01 00:00:00.000'),
      PARTITION p202601 VALUES LESS THAN ('2026-02-01 00:00:00.000'),
      PARTITION p202602 VALUES LESS THAN ('2026-03-01 00:00:00.000'),
      PARTITION p202603 VALUES LESS THAN ('2026-04-01 00:00:00.000'),
      PARTITION p202604 VALUES LESS THAN ('2026-05-01 00:00:00.000'),
      PARTITION p202605 VALUES LESS THAN ('2026-06-01 00:00:00.000'),
      PARTITION p202606 VALUES LESS THAN ('2026-07-01 00:00:00.000'),
      PARTITION p202607 VALUES LESS THAN ('2026-08-01 00:00:00.000'),
      PARTITION p202608 VALUES LESS THAN ('2026-09-01 00:00:00.000'),
      PARTITION p202609 VALUES LESS THAN ('2026-10-01 00:00:00.000'),
      PARTITION p202610 VALUES LESS THAN ('2026-11-01 00:00:00.000'),
      PARTITION p202611 VALUES LESS THAN ('2026-12-01 00:00:00.000'),
      PARTITION p202612 VALUES LESS THAN ('2027-01-01 00:00:00.000'),
      PARTITION pmax    VALUES LESS THAN (MAXVALUE)
  );

-- =============================================================================
-- OceanBase 4.3.5 千万级流式导出推荐租户级参数（按需在 DBA 会话中执行）
-- =============================================================================
-- SET GLOBAL undo_retention = 3600;         -- 避免超长流式导出(>30min)触发 -4138 OB_SNAPSHOT_DISCARDED
-- SET GLOBAL ob_query_timeout = 3600000000; -- 或由应用独立 exportDataSource connectionInitSql 自动设置
--
-- 验证 Partition-Wise Join 执行计划：
-- EXPLAIN EXTENDED
-- SELECT oi.item_id, o.order_no, c.customer_name
-- FROM t_order_item oi
-- JOIN t_order o ON oi.order_created_at = o.created_at AND oi.order_id = o.order_id
-- JOIN t_customer c ON oi.customer_id = c.customer_id
-- WHERE oi.order_created_at >= '2026-01-01 00:00:00.000'
-- ORDER BY oi.order_created_at DESC, oi.item_id DESC
-- LIMIT 50;
--
-- OB 旁路极速导入 CSV（配合 DataGenCli --mode=csv 生成的文件）：
-- LOAD DATA /*+ direct(true, 0) parallel(8) */ LOCAL INFILE 'datagen_output/t_customer.csv'
--   INTO TABLE t_customer FIELDS TERMINATED BY ',' OPTIONALLY ENCLOSED BY '"' LINES TERMINATED BY '\n';
-- LOAD DATA /*+ direct(true, 0) parallel(8) */ LOCAL INFILE 'datagen_output/t_order.csv'
--   INTO TABLE t_order FIELDS TERMINATED BY ',' OPTIONALLY ENCLOSED BY '"' LINES TERMINATED BY '\n';
-- LOAD DATA /*+ direct(true, 0) parallel(8) */ LOCAL INFILE 'datagen_output/t_order_item.csv'
--   INTO TABLE t_order_item FIELDS TERMINATED BY ',' OPTIONALLY ENCLOSED BY '"' LINES TERMINATED BY '\n';
