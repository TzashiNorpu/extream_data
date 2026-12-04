<template>
  <div class="workbench">
    <!-- Top Brand & Architecture Bar -->
    <header class="topbar">
      <div class="brand">
        <div class="brand-badge">OB 4.3.5</div>
        <div>
          <h1 class="brand-title">Extream Data · 千万级三表关联全链路纯流式工作台</h1>
          <p class="brand-sub">
            OceanBase 4.3.5 (TableGroup Partition-Wise Join) → MyBatis-Plus Streaming → 零临时文件 XLSX / 分块刷页 PDF → 浏览器直写磁盘
          </p>
        </div>
      </div>

      <div class="topbar-actions">
        <el-button @click="dataGenVisible = true">千万造数工具</el-button>
        <el-button type="info" plain @click="monitorVisible = true">
          实时 JVM & 流式监控
        </el-button>
        <el-button type="primary" @click="exportDialogVisible = true">
          纯流式导出 (Excel / PDF / CSV)
        </el-button>
      </div>
    </header>

    <!-- Active Streaming Download Banner -->
    <transition name="el-fade-in">
      <div v-if="downloadProgress" class="stream-banner" :class="`status-${downloadProgress.status.toLowerCase()}`">
        <div class="stream-banner-left">
          <el-tag size="small" :type="downloadTagType(downloadProgress.status)" effect="dark">
            {{ downloadProgress.channel === 'FS_ACCESS_API' ? '通道1 · FS Access 直写磁盘' : '通道2 · Ticket 原生流式' }}
          </el-tag>
          <span class="stream-file mono">{{ downloadProgress.fileName }}</span>
          <span class="stream-metrics mono">
            已落盘 <strong>{{ formatBytes(downloadProgress.bytesReceived) }}</strong>
            <template v-if="downloadProgress.exportedRows !== null">
              · 已流式处理 <strong>{{ downloadProgress.exportedRows.toLocaleString() }}</strong> 行
            </template>
            · 速率 <strong>{{ downloadProgress.mbPerSec }} MB/s</strong>
            <template v-if="downloadProgress.rowsPerSec">
              ({{ downloadProgress.rowsPerSec.toLocaleString() }} 行/s)
            </template>
            · 耗时 {{ (downloadProgress.elapsedMs / 1000).toFixed(1) }}s
          </span>
          <span v-if="downloadProgress.message" class="stream-msg">{{ downloadProgress.message }}</span>
        </div>

        <div class="stream-banner-right">
          <el-button
            v-if="downloadProgress.status === 'STREAMING'"
            type="danger"
            size="small"
            @click="cancelActiveDownload"
          >
            中止下载 & Cancel SQL
          </el-button>
          <el-button
            v-else
            link
            size="small"
            @click="downloadProgress = null"
          >
            关闭提示
          </el-button>
        </div>
      </div>
    </transition>

    <!-- Multi-Table 3-Way Filter Card -->
    <section class="card filter-card">
      <el-form :model="filter" inline size="small" class="filter-form">
        <el-form-item label="下单时间范围 (分区裁剪)">
          <el-date-picker
            v-model="dateRange"
            type="datetimerange"
            value-format="YYYY-MM-DD HH:mm:ss"
            start-placeholder="开始时间"
            end-placeholder="结束时间"
            style="width: 340px"
            clearable
          />
        </el-form-item>

        <el-form-item label="商品类目 (明细表)">
          <el-select v-model="filter.categoryName" placeholder="全部类目" clearable style="width: 130px">
            <el-option v-for="c in filterOptions?.categories || []" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>

        <el-form-item label="订单状态 (订单表)">
          <el-select v-model="filter.orderStatus" placeholder="全部状态" clearable style="width: 120px">
            <el-option
              v-for="s in filterOptions?.orderStatuses || []"
              :key="s.value"
              :label="s.label"
              :value="s.value"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="所属大区 (客户表)">
          <el-select v-model="filter.regionCode" placeholder="全部大区" clearable style="width: 120px">
            <el-option v-for="r in filterOptions?.regions || []" :key="r" :label="r" :value="r" />
          </el-select>
        </el-form-item>

        <el-form-item label="VIP 等级 (客户表)">
          <el-select v-model="filter.vipLevel" placeholder="全部等级" clearable style="width: 120px">
            <el-option
              v-for="v in filterOptions?.vipLevels || []"
              :key="v.value"
              :label="v.label"
              :value="v.value"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="订单号">
          <el-input v-model="filter.orderNo" placeholder="精确订单号" clearable style="width: 170px" />
        </el-form-item>

        <el-form-item label="客户姓名">
          <el-input v-model="filter.customerName" placeholder="前缀匹配" clearable style="width: 120px" />
        </el-form-item>

        <el-form-item>
          <el-button type="primary" :loading="tableLoading" @click="handleSearch">查询</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </section>

    <!-- Data Grid + Dual-Mode Pagination -->
    <section class="card table-card">
      <el-table
        v-loading="tableLoading"
        :data="rows"
        stripe
        border
        size="small"
        height="calc(100vh - 305px)"
        style="width: 100%"
      >
        <el-table-column prop="itemId" label="明细ID" width="110" align="right" fixed="left">
          <template #default="{ row }"><span class="mono">{{ row.itemId }}</span></template>
        </el-table-column>
        <el-table-column prop="orderCreatedAt" label="下单时间" width="160" align="center">
          <template #default="{ row }"><span class="mono">{{ row.orderCreatedAt }}</span></template>
        </el-table-column>
        <el-table-column prop="orderNo" label="订单编号" width="175">
          <template #default="{ row }"><span class="mono">{{ row.orderNo }}</span></template>
        </el-table-column>
        <el-table-column prop="orderStatusName" label="订单状态" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="orderStatusTag(row.orderStatus)" size="small" effect="plain">
              {{ row.orderStatusName }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="productName" label="商品名称" min-width="190" show-overflow-tooltip />
        <el-table-column prop="categoryName" label="类目" width="95" align="center" />
        <el-table-column prop="quantity" label="数量" width="68" align="right" />
        <el-table-column prop="unitPrice" label="单价(元)" width="100" align="right">
          <template #default="{ row }"><span class="mono">{{ Number(row.unitPrice).toFixed(2) }}</span></template>
        </el-table-column>
        <el-table-column prop="lineAmount" label="明细金额(元)" width="115" align="right">
          <template #default="{ row }"><strong class="mono">{{ Number(row.lineAmount).toFixed(2) }}</strong></template>
        </el-table-column>
        <el-table-column prop="payChannelName" label="支付渠道" width="100" align="center" />
        <el-table-column prop="customerName" label="客户姓名" width="95" />
        <el-table-column prop="phone" label="联系电话" width="125" align="center">
          <template #default="{ row }"><span class="mono">{{ row.phone }}</span></template>
        </el-table-column>
        <el-table-column prop="regionCode" label="大区" width="76" align="center" />
        <el-table-column prop="province" label="收货省份" width="95" align="center" />
        <el-table-column prop="vipLevelName" label="VIP等级" width="95" align="center" />
      </el-table>

      <DualPaginationBar
        :mode="pageMode"
        :current-page="currentPageNum"
        :page-size="pageSize"
        :has-next="hasNext"
        :has-prev="hasPrev"
        :elapsed-ms="pageElapsedMs"
        :max-shallow-jump-page="maxShallowJumpPage"
        :loading="tableLoading"
        :count-loading="countLoading"
        :count-result="countResult"
        @first="goFirst"
        @prev="goPrev"
        @next="goNext"
        @jump="goShallowJump"
        @change-size="handleSizeChange"
      />
    </section>

    <!-- Modals & Drawers -->
    <ExportConfigDialog
      v-model:visible="exportDialogVisible"
      :metadata="exportMetadata"
      :estimated-total="countResult?.total ?? null"
      @confirm="handleConfirmExport"
    />
    <LiveStreamMonitor v-model:visible="monitorVisible" />
    <DataGenDialog v-model:visible="dataGenVisible" @completed="handleSearch" />
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  orderApi,
  type CountResult,
  type ExportProviderMetadata,
  type FilterOptions,
  type OrderDetailRow,
  type OrderFilterQuery
} from '../api/client'
import {
  formatBytes,
  startPureStreamDownload,
  type ActiveDownloadController,
  type ExportFormat,
  type StreamDownloadProgress
} from '../utils/streamDownloader'
import DualPaginationBar from '../components/DualPaginationBar.vue'
import ExportConfigDialog from '../components/ExportConfigDialog.vue'
import LiveStreamMonitor from '../components/LiveStreamMonitor.vue'
import DataGenDialog from '../components/DataGenDialog.vue'

const filter = reactive<OrderFilterQuery>({
  startTime: null,
  endTime: null,
  categoryName: null,
  orderStatus: null,
  regionCode: null,
  vipLevel: null,
  orderNo: null,
  customerName: null
})
const dateRange = ref<[string, string] | null>(null)
const filterOptions = ref<FilterOptions | null>(null)
const exportMetadata = ref<ExportProviderMetadata | null>(null)

const rows = ref<OrderDetailRow[]>([])
const tableLoading = ref(false)
const pageMode = ref<'CURSOR' | 'OFFSET'>('CURSOR')
const currentPageNum = ref<number | null>(1)
const pageSize = ref(50)
const hasNext = ref(false)
const hasPrev = ref(false)
const nextCursor = ref<string | null>(null)
const prevCursor = ref<string | null>(null)
const pageElapsedMs = ref(0)
const maxShallowJumpPage = ref(100)

const countLoading = ref(false)
const countResult = ref<CountResult | null>(null)
let countAbortController: AbortController | null = null

const exportDialogVisible = ref(false)
const monitorVisible = ref(false)
const dataGenVisible = ref(false)

const downloadProgress = ref<StreamDownloadProgress | null>(null)
let activeDownloadCtrl: ActiveDownloadController | null = null

function buildEffectiveFilter(): OrderFilterQuery {
  return {
    ...filter,
    startTime: dateRange.value ? dateRange.value[0] : null,
    endTime: dateRange.value ? dateRange.value[1] : null
  }
}

async function fetchPage(req: {
  mode: 'CURSOR' | 'OFFSET'
  cursor?: string | null
  direction?: 'NEXT' | 'PREV'
  pageNum?: number
}) {
  tableLoading.value = true
  try {
    const res = await orderApi.queryPage({
      mode: req.mode,
      cursor: req.cursor ?? null,
      direction: req.direction ?? 'NEXT',
      pageNum: req.pageNum,
      pageSize: pageSize.value,
      filter: buildEffectiveFilter()
    })
    rows.value = res.records
    pageMode.value = res.mode
    currentPageNum.value = res.pageNum
    hasNext.value = res.hasNext
    hasPrev.value = res.hasPrev
    nextCursor.value = res.nextCursor
    prevCursor.value = res.prevCursor
    pageElapsedMs.value = res.elapsedMs
    maxShallowJumpPage.value = res.maxShallowJumpPage
  } catch (e: unknown) {
    ElMessage.error(e instanceof Error ? e.message : '分页查询失败')
  } finally {
    tableLoading.value = false
  }
}

async function fetchAsyncCount() {
  if (countAbortController) {
    countAbortController.abort()
  }
  countAbortController = new AbortController()
  countLoading.value = true
  try {
    countResult.value = await orderApi.queryCount(buildEffectiveFilter(), countAbortController.signal)
  } catch (e: unknown) {
    if (!(e instanceof DOMException && e.name === 'AbortError')) {
      countResult.value = null
    }
  } finally {
    countLoading.value = false
  }
}

function handleSearch() {
  // Decoupled: list page loads in milliseconds while count computes independently in background
  fetchPage({ mode: 'CURSOR', cursor: null, direction: 'NEXT' })
  fetchAsyncCount()
}

function handleReset() {
  dateRange.value = null
  filter.categoryName = null
  filter.orderStatus = null
  filter.regionCode = null
  filter.vipLevel = null
  filter.orderNo = null
  filter.customerName = null
  handleSearch()
}

function goFirst() {
  fetchPage({ mode: 'CURSOR', cursor: null, direction: 'NEXT' })
}

function goNext() {
  if (!nextCursor.value) return
  fetchPage({ mode: 'CURSOR', cursor: nextCursor.value, direction: 'NEXT' })
}

function goPrev() {
  if (!prevCursor.value) return
  fetchPage({ mode: 'CURSOR', cursor: prevCursor.value, direction: 'PREV' })
}

function goShallowJump(pageNum: number) {
  fetchPage({ mode: 'OFFSET', pageNum })
}

function handleSizeChange(newSize: number) {
  pageSize.value = newSize
  fetchPage({ mode: 'CURSOR', cursor: null, direction: 'NEXT' })
}

async function handleConfirmExport(cfg: {
  format: ExportFormat
  columns: string[]
  maskEnabled: boolean
  fileName: string
}) {
  try {
    activeDownloadCtrl = await startPureStreamDownload(
      {
        bizType: 'order-details',
        format: cfg.format,
        columns: cfg.columns,
        maskEnabled: cfg.maskEnabled,
        fileName: cfg.fileName || undefined,
        query: buildEffectiveFilter() as Record<string, unknown>
      },
      (progress) => {
        downloadProgress.value = progress
      }
    )
  } catch (e: unknown) {
    ElMessage.error(e instanceof Error ? e.message : '发起纯流式导出失败')
  }
}

async function cancelActiveDownload() {
  if (activeDownloadCtrl) {
    await activeDownloadCtrl.cancel()
  }
}

function orderStatusTag(status: number) {
  if (status === 4) return 'success'
  if (status === 5) return 'danger'
  if (status === 1) return 'warning'
  return 'primary'
}

function downloadTagType(status: StreamDownloadProgress['status']) {
  if (status === 'COMPLETED') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'CANCELLED') return 'warning'
  return 'primary'
}

onMounted(async () => {
  try {
    const [opts, meta] = await Promise.all([
      orderApi.getFilterOptions(),
      orderApi.getExportMetadata('order-details')
    ])
    filterOptions.value = opts
    exportMetadata.value = meta
  } catch {
    // Backend may still be booting
  }
  handleSearch()
})
</script>

<style scoped>
.workbench {
  min-height: 100vh;
  padding: 16px 20px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.topbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  background: linear-gradient(135deg, #0f172a 0%, #1e3a5f 100%);
  color: #ffffff;
  padding: 14px 20px;
  border-radius: 12px;
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.14);
}

.brand {
  display: flex;
  align-items: center;
  gap: 14px;
}

.brand-badge {
  background: rgba(56, 189, 248, 0.18);
  border: 1px solid rgba(56, 189, 248, 0.45);
  color: #7dd3fc;
  font-weight: 700;
  font-size: 12px;
  padding: 6px 10px;
  border-radius: 8px;
  letter-spacing: 0.5px;
}

.brand-title {
  margin: 0;
  font-size: 17px;
  font-weight: 600;
}

.brand-sub {
  margin: 3px 0 0;
  font-size: 12px;
  color: #cbd5e1;
}

.topbar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.stream-banner {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 16px;
  border-radius: 10px;
  background: #eff6ff;
  border: 1px solid #bfdbfe;
  font-size: 13px;
}

.stream-banner.status-completed {
  background: #f0fdf4;
  border-color: #bbf7d0;
}

.stream-banner.status-failed {
  background: #fef2f2;
  border-color: #fecaca;
}

.stream-banner.status-cancelled {
  background: #fffbeb;
  border-color: #fde68a;
}

.stream-banner-left {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.stream-file {
  font-weight: 600;
  color: #0f172a;
}

.stream-metrics {
  color: #1e3a5f;
}

.stream-msg {
  color: var(--text-muted);
  font-size: 12px;
}

.card {
  background: var(--bg-card);
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.04);
}

.filter-card {
  padding: 14px 16px 2px;
}

.filter-form :deep(.el-form-item) {
  margin-bottom: 12px;
}

.table-card {
  overflow: hidden;
}
</style>
