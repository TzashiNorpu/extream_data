# Extream Data 全链路深度源码精读手册（总览地图）

> [!TIP]
> 本手册是 6 章交互精读总地图（全部使用跨平台相对路径，在任意电脑与 GitHub 上均可直接跳转）：按 **数据流向自底向上** 组织，涵盖所有核心源码文件的精确行号锚点、端到端调用关系与生产改造索引。

---

## 一、全局数据流与代码文件映射

```mermaid
flowchart TB
    subgraph CH1["第1章：OceanBase 4.3.5 与双数据源物理隔离"]
        DDL["schema-oceanbase-4.3.5.sql<br/>TableGroup + RANGE COLUMNS 分区"]
        YML["application.yml<br/>ob_query_timeout=1h / useCursorFetch=false"]
        DS["DualDataSourceConfig.java<br/>primaryPool vs exportPool 隔离"]
    end

    subgraph CH2["第2章：千万级双模式分页与智能 COUNT"]
        CODEC["CursorCodec.java<br/>HMAC-SHA256 复合游标"]
        QSVC["OrderQueryService.java<br/>游标深翻 + 延迟关联浅页 + Caffeine COUNT"]
        QXML["OrderQueryMapper.xml<br/>selectCursorNext/Prev / DeferredJoin / countSmart"]
    end

    subgraph CH3["第3章：stream-engine 通用框架编排与断连取消"]
        AUTO["StreamEngineAutoConfiguration.java<br/>SPI 自动装配与 AsyncTimeout=-1"]
        META["ColumnMetadataResolver.java<br/>@StreamColumn + MethodHandle 零反射"]
        INT["StatementCancelInterceptor.java<br/>自动 fetchSize=MIN_VALUE + 绑定 Statement"]
        ORCH["StreamExportOrchestrator.java<br/>Semaphore 限流 + ResultHandler 消费 + 断连 Cancel"]
        PROV["OrderStreamExportProvider.java<br/>50行接入业务 Demo"]
    end

    subgraph CH4["第4章：零临时文件纯流式 Excel 引擎"]
        XLSX["StreamingXlsxWriter.java<br/>Sheet-First Metadata-Last / inlineStr / 自动分Sheet"]
        CSV["StreamingCsvWriter.java<br/>UTF-8 BOM + RFC-4180"]
    end

    subgraph CH5["第5章：OpenPDF 分块刷页引擎"]
        PDF["StreamingPdfWriter.java<br/>table.setComplete(false) 分批刷页"]
        FONT["PdfFontResolver.java<br/>跨平台中文字体自动解析"]
    end

    subgraph CH6["第6章：Vue 3 双轨纯流式落盘与实时监控"]
        DL["streamDownloader.ts<br/>Track1 FS Access pipeTo / Track2 Ticket + SSE"]
        MON["LiveStreamMonitor.vue + StreamTelemetryService.java<br/>-Xmx256m 堆内存实时锯齿波形"]
    end

    CH1 --> CH2
    CH1 --> CH3
    CH3 --> CH4
    CH3 --> CH5
    CH4 & CH5 --> CH6
```

---

## 二、6 章精读路线与精确源码锚点

### 第 1 章：OceanBase 4.3.5 分区表组、双数据源隔离与 JDBC 行级流
- **DDL 与分布式本地连接**：[schema-oceanbase-4.3.5.sql](../sql/schema-oceanbase-4.3.5.sql#L17-L135)（`tg_order_chain`、`RANGE COLUMNS` 分区、复合主键、Local/Global 索引）
- **OceanBase 会话参数与连接串调优**：[application.yml](../backend/order-demo/src/main/resources/application.yml#L18-L48)（`ob_query_timeout`、`useCursorFetch=false`、`netTimeoutForStreamingResults`）
- **双 HikariCP 池与双 SqlSessionFactory 隔离**：[DualDataSourceConfig.java](../backend/order-demo/src/main/java/com/extream/demo/config/DualDataSourceConfig.java#L31-L108)
- **流式 Mapper 声明**：[OrderExportMapper.java](../backend/order-demo/src/main/java/com/extream/demo/mapper/export/OrderExportMapper.java#L19-L26)、[OrderExportMapper.xml](../backend/order-demo/src/main/resources/mapper/export/OrderExportMapper.xml#L11-L72)

### 第 2 章：千万级双模式分页与智能裁剪 COUNT
- **HMAC-SHA256 复合游标编解码**：[CursorCodec.java](../backend/stream-engine/src/main/java/com/extream/stream/pagination/CursorCodec.java#L16-L77)
- **双模式路由、双向游标反序与缓存 COUNT**：[OrderQueryService.java](../backend/order-demo/src/main/java/com/extream/demo/service/OrderQueryService.java#L36-L176)
- **核心分页与裁剪 SQL**：[OrderQueryMapper.xml](../backend/order-demo/src/main/resources/mapper/primary/OrderQueryMapper.xml#L77-L169)（`selectCursorNext`、`selectCursorPrev`、`selectShallowDeferredJoin`、`countSmart`）

### 第 3 章：`stream-engine` 核心编排、SPI 抽象与断连秒级取消
- **MyBatis 双拦截点（自动 `fetchSize` + 捕获 `Statement`）**：[StatementCancelInterceptor.java](../backend/stream-engine/src/main/java/com/extream/stream/core/StatementCancelInterceptor.java#L27-L87)
- **线程上下文与 `Statement.cancel()` 闭环**：[ExportExecutionContext.java](../backend/stream-engine/src/main/java/com/extream/stream/core/ExportExecutionContext.java#L54-L98)
- **并发信号量、背压消费与异常收口**：[StreamExportOrchestrator.java](../backend/stream-engine/src/main/java/com/extream/stream/core/StreamExportOrchestrator.java#L123-L258)
- **零反射 `MethodHandle` 动态列裁剪与脱敏**：[ColumnMetadataResolver.java](../backend/stream-engine/src/main/java/com/extream/stream/core/ColumnMetadataResolver.java#L25-L115)、[DefaultFieldMasker.java](../backend/stream-engine/src/main/java/com/extream/stream/core/DefaultFieldMasker.java#L11-L52)
- **HTTP Streaming 响应头与 `X-Accel-Buffering: no`**：[StreamExportController.java](../backend/stream-engine/src/main/java/com/extream/stream/controller/StreamExportController.java#L114-L135)
- **极简业务接入范例**：[OrderStreamExportProvider.java](../backend/order-demo/src/main/java/com/extream/demo/provider/OrderStreamExportProvider.java#L17-L79)

### 第 4 章：零临时文件·真端到端纯流式 Excel (`StreamingXlsxWriter`) 与 CSV
- **Sheet-First, Metadata-Last 协议与多 Sheet 切分**：[StreamingXlsxWriter.java](../backend/stream-engine/src/main/java/com/extream/stream/writer/StreamingXlsxWriter.java#L70-L162)
- **无 SharedStringsTable 的 `inlineStr` + 非法 XML 字符清洗**：[StreamingXlsxWriter.java](../backend/stream-engine/src/main/java/com/extream/stream/writer/StreamingXlsxWriter.java#L115-L135) & [L307-L324](../backend/stream-engine/src/main/java/com/extream/stream/writer/StreamingXlsxWriter.java#L307-L324)
- **末尾 5 个 OOXML 元数据条目动态拼装**：[StreamingXlsxWriter.java](../backend/stream-engine/src/main/java/com/extream/stream/writer/StreamingXlsxWriter.java#L220-L295)
- **Apache POI 合规校验与 25 万行低内存压测**：[StreamingWritersVerificationTest.java](../backend/stream-engine/src/test/java/com/extream/stream/StreamingWritersVerificationTest.java#L75-L115) & [L218-L246](../backend/stream-engine/src/test/java/com/extream/stream/StreamingWritersVerificationTest.java#L218-L246)

### 第 5 章：OpenPDF 分块刷页纯流式引擎
- **`table.setComplete(false)` 分批刷页与末尾汇总收口**：[StreamingPdfWriter.java](../backend/stream-engine/src/main/java/com/extream/stream/writer/StreamingPdfWriter.java#L105-L216)
- **页眉页脚事件（刻意不回填总页数避免长期持有模板）**：[StreamingPdfWriter.java](../backend/stream-engine/src/main/java/com/extream/stream/writer/StreamingPdfWriter.java#L242-L283)
- **四级中文字体解析链**：[PdfFontResolver.java](../backend/stream-engine/src/main/java/com/extream/stream/writer/PdfFontResolver.java#L39-L97)

### 第 6 章：Vue 3 双轨纯流式落盘与实时遥测监控
- **双轨判定与 File System Access API 管道（`showSaveFilePicker` + `TransformStream` + `pipeTo`）**：[streamDownloader.ts](../frontend/src/utils/streamDownloader.ts#L71-L263)
- **一次性 Ticket + 隐藏 iframe 原生下载 + SSE 联动**：[streamDownloader.ts](../frontend/src/utils/streamDownloader.ts#L265-L343)
- **主工作台异步 COUNT 竞态取消（`AbortController`）**：[OrderExplorerView.vue](../frontend/src/views/OrderExplorerView.vue#L254-L270)
- **实时 JVM 堆曲线与双连接池监控**：[LiveStreamMonitor.vue](../frontend/src/components/LiveStreamMonitor.vue#L1-L180)、[StreamTelemetryService.java](../backend/stream-engine/src/main/java/com/extream/stream/monitor/StreamTelemetryService.java#L35-L88)

---

## 三、常见生产改造速查表（预留 SPI 扩展点）

| 生产诉求 | 替换/扩展哪个 SPI | 改动位置 |
|---|---|---|
| 多实例部署替换本地票据为 Redis | 实现 `ExportTicketStore` 并注册为 `@Bean`（自动覆盖默认 Caffeine） | [ExportTicketStore.java](../backend/stream-engine/src/main/java/com/extream/stream/spi/ExportTicketStore.java) |
| 多实例跨节点导出并发限流 | 在 `StreamExportOrchestrator` 或切面接入 Redisson `RSemaphore` | [StreamExportOrchestrator.java](../backend/stream-engine/src/main/java/com/extream/stream/core/StreamExportOrchestrator.java#L133) |
| 新增 Parquet / JSONL / ZIP分片格式 | 实现 `StreamFormatWriter` 并注册为 `@Bean` | [StreamFormatWriter.java](../backend/stream-engine/src/main/java/com/extream/stream/spi/StreamFormatWriter.java) |
| 新增新业务表导出（如财务流水） | 新建 VO 标 `@StreamColumn` + 实现 `StreamExportProvider` | 参考 [OrderStreamExportProvider.java](../backend/order-demo/src/main/java/com/extream/demo/provider/OrderStreamExportProvider.java) |
| 导出查询路由到 OceanBase 只读副本 | 在 `exportDataSource` 增加 `/*+ READ_CONSISTENCY(WEAK) */` 或连只读节点 | [OrderExportMapper.xml](../backend/order-demo/src/main/resources/mapper/export/OrderExportMapper.xml#L11) |
| 自定义行业脱敏规则（如车牌/地址） | 实现 `FieldMasker` 并注册为 `@Bean`（`@ConditionalOnMissingBean` 自动生效） | [FieldMasker.java](../backend/stream-engine/src/main/java/com/extream/stream/spi/FieldMasker.java) |
