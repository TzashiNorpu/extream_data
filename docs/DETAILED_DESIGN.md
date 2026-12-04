# 千万级三表关联全链路纯流式查询与导出系统 — 详细架构设计

> [!IMPORTANT]
> 本设计文档记录了本工程完整的技术选型权衡、数据模型、全链路纯流式协议、API 契约与稳定性防护设计，供跨机器阅读与生产改造对照。

---

## 1. 设计目标与已确认技术决策

| 维度 | 已确认方案 | 核心价值 |
|---|---|---|
| **基础技术栈** | Java 17 + Spring Boot 3.3 + MyBatis-Plus 3.5.x + Vue 3 (Vite + TypeScript + Element Plus) | 现代 LTS 主流栈，前后端完全分离 |
| **数据库与驱动** | OceanBase 4.3.5 (MySQL 模式) + MySQL Connector/J 8.0/8.4 + OB 专用 DDL/调优脚本 | 兼顾 OceanBase 4.3.5 分布式特性与 MySQL/TiDB 广泛生态适配 |
| **Demo 三表模型** | 电商订单全链路：`t_order` (~500万) + `t_order_item` (1000万+) + `t_customer` (~50万) | 覆盖 1:N 事实关联（OB TableGroup 本地 Partition-Wise Join）与 N:1 维度关联 |
| **千万级分页策略** | 双模式智能分页（默认 Keyset 游标分页 + 浅页延迟关联跳页）+ 总条数独立异步查询与 Caffeine 缓存 | 深翻恒定毫秒级响应，列表首屏零 `COUNT(*)` 阻塞 |
| **Excel 纯流式引擎** | 自研零临时文件 `StreamingXlsxWriter`（先流式直写 `sheetN.xml` 至 HTTP `ZipOutputStream`，末尾补写元数据）+ 内建纯流式 CSV | 服务端 **0 临时文件、恒定低内存、首字节秒到浏览器**，超百万行自动分 Sheet |
| **PDF 纯流式引擎** | OpenPDF 分块刷页引擎（`table.setComplete(false)` 分批 flush + 每页重复表头 + 中文字体 + 可配置安全阈值提示） | 恒定低内存边写边发，支持放开阈值做百万/千万级纯流式压测 |
| **浏览器纯流式落盘** | 双轨自适应：Chromium 优先 File System Access API (`showSaveFilePicker` + `ReadableStream.pipeTo`)，其余环境无缝降级为「一次性 Ticket + 浏览器原生流式下载」 | 彻底杜绝 `axios(responseType='blob')` 撑爆浏览器内存，双路径均 0 Blob 堆积 |
| **框架分层与扩展性** | 后端拆分为通用可复用 `stream-engine` 与业务 `order-demo`；支持注解/动态列裁剪脱敏、SPI 扩展、独立连接池隔离、断连自动 Cancel SQL、前端实时监控面板 | 设计优雅、开箱复用、直观验证 `-Xmx256m` 下千万级纯流式 O(1) 内存占用 |
| **中间件与部署** | 零外部中间件（票据/缓存默认 Caffeine，预留 Redis SPI）+ OceanBase CE 4.3.5 Docker Compose 与千万级高速造数工具 | 既可本地一键拉起体验，亦可直连现有 OceanBase 4.3.5 集群 |

---

## 2. 全链路端到端纯流式架构总览

系统严格保证 **数据库服务端 → 网络传输 → Java 进程 → 反向代理/HTTP 响应 → 浏览器磁盘落盘** 五个环节全链路背压（Backpressure）驱动、零全量缓存在内存、零服务端临时磁盘文件。

```mermaid
flowchart LR
    subgraph OB["OceanBase 4.3.5 (MySQL模式)"]
        T1["t_order_item (1000万+分区表)"]
        T2["t_order (500万同TableGroup)"]
        T3["t_customer (50万复制/维表)"]
        PLAN["Partition-Wise Join<br/>流式算子 Pipeline"]
        T1 & T2 & T3 --> PLAN
    end

    subgraph JVM["Spring Boot 3.3 (限额 -Xmx256m 验证)"]
        POOL["独立 Export HikariCP 池<br/>ob_query_timeout=1h"]
        MB["MyBatis ResultHandler<br/>FORWARD_ONLY + fetchSize=MIN_VALUE"]
        ORCH["StreamExportOrchestrator<br/>限流 / 动态列裁剪 / 脱敏 / Cancel钩子"]
        WRITER["StreamFormatWriter SPI<br/>XLSX(零临时文件) / PDF(分块刷页) / CSV"]
        HTTP["StreamingResponseBody<br/>chunked + X-Accel-Buffering: no"]
        POOL --> MB --> ORCH --> WRITER --> HTTP
    end

    subgraph FE["Vue 3 浏览器端 (0 Blob 堆积)"]
        TRACK1["通道1 (Chromium)<br/>showSaveFilePicker + fetch ReadableStream<br/>TransformStream 统计进度 -> pipeTo 磁盘"]
        TRACK2["通道2 (Safari/Firefox/HTTP降级)<br/>POST 换取一次性 Ticket -> 原生 chunked 下载<br/>+ SSE 展示服务端实时进度"]
        DISK["用户本地硬盘文件"]
        TRACK1 --> DISK
        TRACK2 --> DISK
    end

    PLAN -->|"MySQL协议行级TCP流<br/>(TCP背压)"| POOL
    HTTP -->|"HTTP Chunked 字节流<br/>(首字节秒达)"| TRACK1
    HTTP -->|"HTTP Chunked 字节流<br/>Content-Disposition: attachment"| TRACK2
```

### 2.1 端到端背压与断连中止机制（关键闭环）

1. **正向流控（Backpressure）**：浏览器写磁盘慢 → TCP 接收窗口收窄 → Tomcat HTTP `OutputStream.write()` 阻塞 → `StreamingXlsxWriter`/`StreamingPdfWriter` 暂停从 `ResultHandler` 消费 → MySQL Connector/J 暂停读取 TCP Socket → OceanBase 发送窗口收窄并暂停向下游吐行。**整条链路内存水位恒定在缓冲区大小（数 MB 级）**。
2. **反向中止（Fast Cancel）**：浏览器点击“中止”或直接关闭标签页 →
   - Chromium 路径：`AbortController.abort()` 断开 HTTP 连接 + 同步调用 `POST /api/export/tasks/{taskId}/cancel`；
   - 原生下载路径：浏览器取消下载断开 Socket，或前端点击取消调用 Cancel API；
   - 服务端：`StatementCancelInterceptor` 在查询执行前已将 JDBC `Statement` 注册到 `ExportTaskRegistry`；一旦捕获 `ClientAbortException` / `IOException` 或收到 Cancel 信号，立即调用 `statement.cancel()` 向 OceanBase 下发 `KILL QUERY` 语义，**秒级释放 OceanBase CPU/内存与导出连接池连接**。

---

## 3. 数据库与 OceanBase 4.3.5 专项设计

### 3.1 三表 ER 模型与分区/表组设计

以电商订单全链路为场景，核心千万级明细驱动表为 `t_order_item`（1000万+），与订单主表 `t_order`（~500万）共享分区键 `order_created_at`（按月 `RANGE COLUMNS` 分区）并归属同一 OceanBase `TABLEGROUP`，客户维表 `t_customer`（~50万）在集群模式下支持复制表特性：

```mermaid
erDiagram
    t_customer ||--o{ t_order : "1:N (customer_id)"
    t_order ||--o{ t_order_item : "1:N (order_id + order_created_at, Partition-Wise)"

    t_customer {
        bigint customer_id PK
        varchar customer_code UK
        varchar customer_name
        varchar phone
        varchar region_code
        tinyint vip_level
        datetime created_at
    }

    t_order {
        bigint order_id PK
        datetime created_at PK "分区键(按月RANGE)"
        varchar order_no
        bigint customer_id
        tinyint order_status
        tinyint pay_channel
        decimal total_amount
        varchar province
        varchar remark
    }

    t_order_item {
        bigint item_id PK
        datetime order_created_at PK "与t_order对齐的分区键"
        bigint order_id
        bigint customer_id "冗余键，支持单表筛选裁剪"
        varchar sku_code
        varchar product_name
        varchar category_name
        int quantity
        decimal unit_price
        decimal line_amount
        tinyint item_status
    }
```

> [!TIP]
> **OceanBase 4.3.5 分布式关联性能优化要点：**
> 1. **TableGroup + Partition-Wise Join**：`t_order` 与 `t_order_item` 均按月 `RANGE COLUMNS(created_at / order_created_at)` 分区并绑定同一表组 `tg_order_chain (SHARDING = 'PARTITION')`，关联条件带上 `oi.order_created_at = o.created_at AND oi.order_id = o.order_id`。OceanBase 优化器可直接下推为**本地分区连接（Partition-Wise Join）**，且时间范围过滤触发**分区裁剪（Partition Pruning）**，大幅降低千万级跨分区 Shuffle 开销。
> 2. **维度表本地化**：在多节点 OceanBase 4.3.5 集群中，`t_customer` 可开启 `DUPLICATE_SCOPE = 'cluster'`（复制表），让三表关联完全在本地 OBServer 节点完成，零跨机网络 RPC（单节点 CE Docker 与标准 MySQL 8.0 自动兼容普通表 DDL）。
> 3. **双 DDL 适配**：仓库同时提供 [schema-oceanbase-4.3.5.sql](../sql/schema-oceanbase-4.3.5.sql) 与 [schema-mysql8.sql](../sql/schema-mysql8.sql)，确保广泛适配。

### 3.2 核心索引设计（支撑千万级分页与多条件筛选）

| 表名 | 索引名 | 索引列 | 类型 | 作用 |
|---|---|---|---|---|
| `t_order_item` | `PRIMARY` | `(order_created_at, item_id)` | 主键/聚簇 | **天然支撑按时间+ID 降序的 Keyset 游标分页与流式顺序扫描，避免 Filesort！** |
| `t_order_item` | `idx_oi_order` | `(order_created_at, order_id)` | Local | 支撑与 `t_order` 的 Partition-Wise Join 与按订单查明细 |
| `t_order_item` | `idx_oi_cat_time` | `(category_name, order_created_at, item_id)` | Local | 支撑按品类+时间筛选的覆盖索引与浅页延迟关联 |
| `t_order_item` | `idx_oi_cust_time` | `(customer_id, order_created_at, item_id)` | Local | 支撑按客户/VIP 筛选快速下推 |
| `t_order` | `PRIMARY` | `(created_at, order_id)` | 主键/聚簇 | 与 `t_order_item` 分区对齐，点查/连接极快 |
| `t_order` | `idx_order_status_time` | `(order_status, created_at, order_id)` | Local | 按订单状态过滤 |
| `t_order` | `idx_order_no` | `(order_no)` | Global (OB) / Normal | 订单号精确查询 |
| `t_customer` | `PRIMARY` | `(customer_id)` | 主键 | 维度关联回表 |
| `t_customer` | `idx_cust_vip_region` | `(vip_level, region_code, customer_id)` | Normal | 按 VIP 等级/区域过滤 |

### 3.3 OceanBase 4.3.5 流式连接专属参数（防踩坑清单）

| 参数 | 默认值 | 导出连接池推荐值 | 原因说明 |
|---|---|---|---|
| `ob_query_timeout` | `10000000` (10秒，单位微秒) | `3600000000` (1小时) | **最常见坑！** 默认 10 秒会导致大导出直接报 `4012 Timeout` |
| `ob_trx_timeout` | `86400000000` | `3600000000` (1小时) | 避免单次长流式读取事务超时 |
| `net_write_timeout` | `60` (秒) | `600` (秒) | 防止弱网浏览器背压导致 OB 服务端主动断写 |
| `useCursorFetch` (JDBC) | `false` | **`false`** | 配合 `fetchSize = Integer.MIN_VALUE` 触发真·行级协议流式读取，避免服务端临时物化 |
| `netTimeoutForStreamingResults` (JDBC) | `600` | `600` | MySQL Connector/J 流式模式下的读写超时保护 |
| `undo_retention` (OB 租户级，运维提示) | `1800` (秒) | `>= 3600` (秒) | 若单次千万导出超过 30 分钟，防止 OB 回收多版本快照触发 `-4138 OB_SNAPSHOT_DISCARDED` |

---

## 4. 千万级双模式智能分页设计

```mermaid
sequenceDiagram
    participant UI as Vue 3 分页列表
    participant API as OrderQueryController
    participant SVC as OrderQueryService
    participant CACHE as Caffeine 缓存
    participant OB as OceanBase (Primary Pool)

    UI->>API: POST /api/orders/page (filters, mode=CURSOR/OFFSET, cursor, pageNum, pageSize)
    API->>SVC: queryPage()
    alt 模式1: 游标分页 (默认，不限深度，毫秒级)
        SVC->>OB: WHERE (oi.order_created_at < :t OR (oi.order_created_at = :t AND oi.item_id < :id))<br/>ORDER BY oi.order_created_at DESC, oi.item_id DESC LIMIT (size + 1)
    else 模式2: 浅页跳页 (pageNum <= 100，支持精确跳页)
        SVC->>OB: 延迟关联(Deferred Join):<br/>子查询仅走覆盖索引取 LIMIT offset, size+1 的 (order_created_at, item_id)<br/>外层再精确 JOIN t_order 与 t_customer
    end
    OB-->>SVC: 返回 size + 1 条记录
    SVC-->>API: 截断为 size 条，生成 HMAC 签名的 nextCursor/prevCursor + hasNext
    API-->>UI: 首屏毫秒级渲染列表

    par 异步独立统计总数（不阻塞列表渲染）
        UI->>API: POST /api/orders/count (filters, 支持 AbortController 取消旧请求)
        API->>CACHE: 查询 FilterHash 缓存 (TTL 60s)
        alt 缓存命中
            CACHE-->>UI: 秒回 total (cached=true)
        else 缓存未命中
            API->>OB: 智能裁剪 COUNT（无主表/客户表过滤条件时仅 COUNT 驱动表！）
            OB-->>CACHE: 写入缓存
            CACHE-->>UI: 返回 total
        end
    end
```

---

## 5. 全链路纯流式导出引擎详细设计

### 5.1 零临时文件 `StreamingXlsxWriter` 核心原理

```mermaid
flowchart LR
    A["1. 打开 HTTP ZipOutputStream<br/>(64KB 缓冲)"] --> B["2. 流式写入<br/>xl/worksheets/sheet1.xml<br/>使用 inlineStr 零共享表"]
    B -->|"满 maxRowsPerSheet<br/>(默认 1,000,000 行)"| C["3. 关闭 sheet1.xml<br/>立即开启 sheet2.xml ... sheetK.xml"]
    C --> D["4. ResultHandler 结束<br/>动态写出 5 个小元数据条目:<br/>styles.xml / workbook.xml /<br/>workbook.xml.rels / .rels /<br/>[Content_Types].xml"]
    D --> E["5. finish() 写入 ZIP<br/>Central Directory<br/>关闭流"]
```

### 5.2 OpenPDF 分块刷页 `StreamingPdfWriter` 核心原理

- `table.setHeaderRows(1)` + `table.setComplete(false)`；
- 每接收 `flushBatchSize`（默认 `100` 行）：调用 `document.add(table)` 立即将已完成页面序列化到 HTTP `OutputStream` 并释放已写行对象；
- 末尾调用 `table.setComplete(true); document.add(table);` 并追加汇总小节后关闭文档；
- 前端超阈值（默认 20 万行）弹出确认，后端 `pdf-hard-max-rows` 默认 `-1` 以便百万/千万级纯流式压测。

### 5.3 浏览器端双轨自适应纯流式落盘（Vue 3）

```mermaid
flowchart TD
    START["用户点击导出<br/>(选格式/列/脱敏)"] --> CHECK{"浏览器支持<br/>window.showSaveFilePicker<br/>且处于安全上下文?"}
    CHECK -->|"是 (Chrome / Edge<br/>HTTPS 或 localhost)"| T1A["1. 同步弹出保存文件选择器<br/>获取 FileSystemFileHandle"]
    T1A --> T1B["2. fetch(POST /api/export/stream)<br/>携带 JSON 参数 & AbortSignal"]
    T1B --> T1C["3. response.body<br/>.pipeThrough(ProgressTransformStream)<br/>.pipeTo(fileHandle.createWritable())"]
    T1C --> T1D["实时显示: 已落盘字节 / 速率(MB/s) / 耗时<br/>点击取消 -> abort() + 通知后端 Cancel SQL"]

    CHECK -->|"否 (Safari / Firefox /<br/>普通 HTTP IP 访问)"| T2A["1. POST /api/export/ticket<br/>提交复杂筛选条件与选中列<br/>换取一次性 ticketId + taskId (TTL 60s)"]
    T2A --> T2B["2. 隐藏 iframe 触发<br/>GET /api/export/stream?ticket=xxx<br/>浏览器下载管理器原生直写硬盘(0 JS堆)"]
    T2B --> T2C["3. 同步订阅 SSE<br/>/api/export/tasks/{taskId}/events<br/>展示服务端实时导出行数与速率，支持一键 Cancel"]
```

---

## 6. 核心 API 契约

| 接口 | 方法 | 说明 |
|---|---|---|
| `/api/orders/page` | `POST` | 双模式分页查询（`CURSOR` / `OFFSET`） |
| `/api/orders/count` | `POST` | 独立异步智能裁剪 COUNT + Caffeine 60s 缓存 |
| `/api/orders/filter-options` | `GET` | 筛选下拉选项 |
| `/api/export/providers/{bizType}/metadata` | `GET` | 获取 `@StreamColumn` 列元数据与引擎阈值配置 |
| `/api/export/stream` | `POST` | 通道 1 直连纯流式导出，返回 `StreamingResponseBody` + `X-Export-Task-Id` |
| `/api/export/ticket` | `POST` | 通道 2 换取 60s 一次性导出票据 |
| `/api/export/stream?ticket={id}` | `GET` | 通道 2 浏览器原生 Chunked 流式下载 |
| `/api/export/tasks/{taskId}/events` | `GET` | SSE 实时推送导出行数、字节与速率 |
| `/api/export/tasks/{taskId}/cancel` | `POST` | 主动中止导出并触发 JDBC `Statement.cancel()` |
| `/api/monitor/stream` | `GET` | SSE 每秒推送 JVM 堆内存、GC、双连接池与活动任务遥测 |
| `/api/demo/datagen/start` & `/generate-csv` | `POST` | 启动 JDBC 多线程批量造数或 OceanBase 旁路导入 CSV 生成 |
