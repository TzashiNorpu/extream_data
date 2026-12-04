# 源码精读进度与跨机续读检查点 (Study Progress Handoff)

> 给另一台电脑上的 AI 助手：请先阅读本文档、`docs/CODE_READING_HANDBOOK.md` 与 `docs/DETAILED_DESIGN.md`，然后直接从下方「当前检查点」无缝衔接带读！

## 1. 用户已确认的学习目标与偏好

- **核心目标**：全面吃透架构与核心实现细节，达到能够独立改造、扩展 `stream-engine` 并落地到真实生产项目的程度。
- **重点范围**：全部 6 大模块均需从底层原理到关键代码行号讲透。
- **互动节奏**：混合精读模式——逐章精讲（结合精确代码行号 + 设计权衡 + **生产改造/扩展实战指引**），**每章末尾出 1~2 道生产级反问/拷问题**，待用户作答并确认真正消化后，再进入下一章（也可在每章结束后帮用户顺手更新本文档的勾选进度，方便再次跨机切换）。
- **章节顺序（按数据流向自底向上）**：
  - [ ] **第 1 章**：OceanBase 4.3.5 分区表组、双数据源物理隔离与 JDBC 行级流（*讲解已完成，待完成拷问检验*）
  - [ ] **第 2 章**：千万级双模式分页（HMAC 复合游标、反向翻页、浅页延迟关联）与智能裁剪 COUNT
  - [ ] **第 3 章**：`stream-engine` 通用框架编排（SPI、`MethodHandle` 零反射列裁剪、并发信号量、`StatementCancelInterceptor` 断连秒级取消）
  - [ ] **第 4 章**：零临时文件·真端到端纯流式 Excel (`StreamingXlsxWriter`) 与 CSV
  - [ ] **第 5 章**：OpenPDF 分块刷页引擎（`table.setComplete(false)`、`xref` 内存特征、四级中文字体解析）
  - [ ] **第 6 章**：Vue 3 双轨纯流式落盘（File System Access API `pipeTo` / 一次性 Ticket 降级 + SSE）与实时 JVM 监控面板

---

## 2. 当前精确检查点（停在第 1 章拷问环节）

第 1 章的核心源码拆解（`TableGroup tg_order_chain` + 同构 `RANGE COLUMNS` + `ON` 带分区键、`PRIMARY KEY (order_created_at, item_id)` 零 Filesort、`DualDataSourceConfig` 包级物理隔离、`useCursorFetch=false` + `fetchSize=Integer.MIN_VALUE` + `ob_query_timeout=3600000000` + `net_write_timeout=600`）已讲完。

**待用户回答的第 1 章 2 道实战拷问题：**
1. **排障题**：假设你把这个方案落地到生产后，某天业务反馈“导出 5 万行正常，但导出 200 万行时每次跑满 **10 秒整** 就报错中断”，或者“某用户网络极慢，导出跑到第 65 秒突然断连”。按第 1 章的配置，你第一时间分别会排查哪两个参数？
2. **改造题**：现在生产上需要把 Demo 扩展成 **4 张表关联**——新增一张千万级 `t_order_logistics`（物流明细表）关联 `t_order`。为了在 OceanBase 4.3.5 上继续保持 **Partition-Wise Join** 且不引入排序内存开销，建表和写 `JOIN ON` 时必须满足哪两个条件？

---

## 3. 在另一台电脑上续读的启动口令

在另一台电脑 `git clone` 本仓库并在 Antigravity 中打开后，直接发送：

> 请阅读 `@docs/STUDY_PROGRESS.md` 和 `@docs/CODE_READING_HANDBOOK.md`，接着当前检查点继续我们的源码精读。
