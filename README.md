# Extream Data — OceanBase 4.3.5 千万级三表关联全链路纯流式查询与导出系统

基于 **Spring Boot 3.3 + Java 17 + MyBatis-Plus 3.5.9 + OceanBase 4.3.5 (MySQL 模式) + Vue 3 (Vite + TypeScript + Element Plus)** 构建的前后端分离纯流式数据架构。

核心目标：实现 **OceanBase 数据库 → Java 进程（`-Xmx256m`） → 浏览器本地硬盘** 全链路端到端纯流式运行与存储，零服务端临时文件、零浏览器 `Blob` 堆内存堆积，且通过 `stream-engine` 通用框架层让任意多表业务以极少代码接入。

---

## 核心特性

1. **OceanBase 4.3.5 千万级三表关联专项优化**
   - `t_order` (~500万) 与 `t_order_item` (1000万+) 按月 `RANGE COLUMNS` 同构分区并绑定同一 `TABLEGROUP (tg_order_chain)`，实现 **Partition-Wise Join 本地连接**与**时间分区裁剪**。
   - 复合聚簇主键 `(order_created_at, item_id)` 天然支撑毫秒级游标深翻，零 Filesort。
   - 同时提供标准 MySQL 8.0 兼容 DDL 与 `--spring.profiles.active=mysql` 配置，适配范围广。
2. **双模式智能分页 + 解耦异步总数**
   - 默认 **Keyset 游标分页**（HMAC 签名防篡改复合游标），无论翻至第几百万行均恒定 O(log N) 毫秒级响应。
   - 兼容前 100 页 **延迟关联（Deferred Join）浅页跳页**。
   - 总条数 `COUNT(*)` 与列表查询解耦，独立异步加载，并支持**智能裁剪无谓 JOIN** 与 **Caffeine 60 秒缓存**。
3. **真·零临时文件端到端纯流式导出引擎 (`stream-engine`)**
   - **Excel (`StreamingXlsxWriter`)**：自研 `Sheet-First, Metadata-Last` 纯流式 OOXML Zip 引擎，先直写 `sheet1.xml..sheetK.xml`（`inlineStr` 零共享字符串池），末尾补写元数据；**服务端 0 临时文件、首字节秒达浏览器、超 100 万行自动切分 Sheet**。
   - **PDF (`StreamingPdfWriter`)**：基于 OpenPDF `table.setComplete(false)` 分块刷页释放内存，支持自动中文字体发现、每页重复表头与可配安全阈值确认。
   - **CSV (`StreamingCsvWriter`)**：UTF-8 BOM + RFC 4180 纯流式输出，极限吞吐。
   - **生产防护**：OLTP 连接池与导出连接池物理隔离（导出池自动设置 `ob_query_timeout=3600000000` 与 `useCursorFetch=false`）、全局并发信号量 fast-fail (HTTP 429)、`StatementCancelInterceptor` 在浏览器断连或点击中止时立刻执行 JDBC `Statement.cancel()` 释放数据库算力。
4. **浏览器端双轨自适应纯流式落盘（彻底告别 `axios(responseType='blob')`）**
   - **通道 1 (Chrome / Edge 安全上下文)**：File System Access API (`showSaveFilePicker`) + `fetch().body.pipeThrough(ProgressTransformStream).pipeTo(writable)` 直接写入本地硬盘，0 Blob 内存、实时显示字节/速率并可一键中止。
   - **通道 2 (Safari / Firefox / 非 HTTPS HTTP 自动降级)**：先换取 60 秒一次性 Ticket，再通过浏览器原生 Chunked 下载直写磁盘（同样 0 JS 堆内存），并辅以 SSE 回显服务端实时导出行数与中止按钮。
5. **内置实时流式 & JVM 低内存监控面板**
   - 通过 SSE `/api/monitor/stream` 每秒展示 JVM 堆内存实时锯齿曲线、双 HikariCP 连接池状态与活动导出任务吞吐。

---

## 目录结构

```text
extream_data/
├── backend/
│   ├── pom.xml                  # Maven 多模块父工程
│   ├── stream-engine/           # 通用纯流式框架（SPI、零临时文件XLSX/PDF/CSV、Cancel拦截器、监控）
│   └── order-demo/              # 千万级三表电商订单业务 Demo 与高速造数工具
├── frontend/                    # Vue 3 + Vite + TypeScript + Element Plus 前端工作台
├── sql/
│   ├── schema-oceanbase-4.3.5.sql
│   └── schema-mysql8.sql
└── docker/
    └── docker-compose.oceanbase.yml
```

---

## 快速启动

### 1. 启动 OceanBase 4.3.5（或直连已有 OB / MySQL 8 集群）

```bash
# 方式 A：使用 Docker Compose 启动本地 OceanBase CE 4.3.5（自动初始化三张表）
docker compose -f docker/docker-compose.oceanbase.yml up -d

# 方式 B：直连已有 OceanBase 4.3.5 集群，手工导入 DDL
obclient -h<OB_HOST> -P2881 -u<USER> -p<PASS> < sql/schema-oceanbase-4.3.5.sql
```

### 2. 编译并以 `-Xmx256m` 启动后端（直接验证低内存纯流式！）

```bash
cd backend
mvn clean package -DskipTests

# 故意限制堆内存仅为 256MB 启动，验证千万级纯流式不 OOM：
java -Xms128m -Xmx256m -jar order-demo/target/order-demo-1.0.0-SNAPSHOT.jar

# 若连接标准 MySQL 8.0，可启用 mysql profile：
# java -Xms128m -Xmx256m -jar order-demo/target/order-demo-1.0.0-SNAPSHOT.jar --spring.profiles.active=mysql
```

常用环境变量覆盖：`OB_JDBC_URL`、`OB_EXPORT_JDBC_URL`、`OB_USERNAME`、`OB_PASSWORD`、`PDF_FONT_PATH`。

### 3. 启动前端工作台

```bash
cd frontend
npm install
npm run dev
```

打开浏览器访问 `http://localhost:5173`：
1. 点击右上角 **「千万造数工具」** 生成测试数据（快速体验选 JDBC 10万~100万行；千万级压测选「生成旁路 CSV」后执行 `sql/schema-oceanbase-4.3.5.sql` 末尾的 `LOAD DATA /*+ direct(true, 0) parallel(8) */` 旁路极速导入）。
2. 点击 **「实时 JVM & 流式监控」** 打开右侧遥测面板。
3. 点击 **「纯流式导出 (Excel / PDF / CSV)」** 发起大表流式导出，观察 JVM 堆内存保持平稳低水位、浏览器首字节秒级落盘，以及点击 **「中止下载 & Cancel SQL」** 秒级中断数据库扫描。

---

## 新业务接入 `stream-engine` 示例（仅需两步）

1. 在行 VO 上标注 `@StreamColumn`：
```java
@StreamColumn(title = "客户姓名", order = 1, width = 16, mask = MaskType.NAME)
private String customerName;
```
2. 实现 `StreamExportProvider<MyQuery, MyRow>` Spring Bean，调用带 `ResultHandler` 的 MyBatis Mapper 即可自动获得 `/api/export/stream`、`/api/export/ticket`、动态列裁剪、脱敏、并发限流、断连 Cancel 与监控能力。

---

## 生产环境 Nginx 反向代理必配项

为避免 Nginx 将流式响应缓存到代理磁盘破坏全链路纯流式，请确保在 `/api/export/` 与 `/api/monitor/` 路由下关闭缓冲：

```nginx
location /api/ {
    proxy_pass http://127.0.0.1:8080;
    proxy_http_version 1.1;
    proxy_set_header Connection "";
    proxy_buffering off;
    proxy_request_buffering off;
    proxy_read_timeout 3600s;
}
```
