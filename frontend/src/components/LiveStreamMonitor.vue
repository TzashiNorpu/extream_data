<template>
  <el-drawer
    :model-value="visible"
    title="实时流式引擎 & JVM 低内存遥测面板"
    size="640px"
    @update:model-value="$emit('update:visible', $event)"
  >
    <div v-if="!latest" class="empty-tip">
      正在建立 SSE 遥测通道 (/api/monitor/stream)...
    </div>

    <div v-else class="monitor-body">
      <!-- JVM Memory Sparkline Card -->
      <div class="metric-card">
        <div class="card-header">
          <span>JVM 堆内存实时水位（验证 -Xmx256m 下恒定锯齿波形）</span>
          <el-tag :type="heapRatio > 85 ? 'danger' : 'success'" size="small">
            {{ latest.heapUsedMb }} MB / {{ latest.heapMaxMb }} MB ({{ heapRatio }}%)
          </el-tag>
        </div>

        <svg class="sparkline" viewBox="0 0 560 110" preserveAspectRatio="none">
          <defs>
            <linearGradient id="heapGrad" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" stop-color="#2563eb" stop-opacity="0.32" />
              <stop offset="100%" stop-color="#2563eb" stop-opacity="0.02" />
            </linearGradient>
          </defs>
          <line x1="0" y1="28" x2="560" y2="28" stroke="#e2e8f0" stroke-dasharray="4 4" />
          <line x1="0" y1="56" x2="560" y2="56" stroke="#e2e8f0" stroke-dasharray="4 4" />
          <line x1="0" y1="84" x2="560" y2="84" stroke="#e2e8f0" stroke-dasharray="4 4" />
          <polygon v-if="areaPoints" :points="areaPoints" fill="url(#heapGrad)" />
          <polyline
            v-if="linePoints"
            :points="linePoints"
            fill="none"
            stroke="#2563eb"
            stroke-width="2.2"
            stroke-linejoin="round"
          />
        </svg>

        <div class="kpi-row">
          <div class="kpi">
            <span class="kpi-label">已用堆内存</span>
            <strong class="mono">{{ latest.heapUsedMb }} MB</strong>
          </div>
          <div class="kpi">
            <span class="kpi-label">已提交堆</span>
            <strong class="mono">{{ latest.heapCommittedMb }} MB</strong>
          </div>
          <div class="kpi">
            <span class="kpi-label">堆上限 (-Xmx)</span>
            <strong class="mono">{{ latest.heapMaxMb }} MB</strong>
          </div>
          <div class="kpi">
            <span class="kpi-label">累计 GC</span>
            <strong class="mono">{{ latest.gcCount }} 次 ({{ latest.gcTimeMs }} ms)</strong>
          </div>
        </div>
      </div>

      <!-- Dual HikariCP Pool Isolation -->
      <div class="metric-card">
        <div class="card-header">
          <span>双连接池物理隔离状态（OLTP 分页池 vs 纯流式导出池）</span>
          <el-tag type="info" size="small">
            导出并发槽: {{ latest.exportActiveSlots }} / {{ latest.exportMaxConcurrent }}
          </el-tag>
        </div>
        <div class="pool-grid">
          <div v-for="pool in latest.connectionPools" :key="pool.poolName" class="pool-item">
            <div class="pool-title mono">{{ pool.poolName }}</div>
            <el-progress
              :percentage="pool.maxPoolSize > 0 ? Math.round((pool.active / pool.maxPoolSize) * 100) : 0"
              :status="pool.active >= pool.maxPoolSize ? 'warning' : undefined"
              :stroke-width="10"
            />
            <div class="pool-stats mono">
              活跃 {{ pool.active }} / 空闲 {{ pool.idle }} / 总计 {{ pool.total }} / 上限 {{ pool.maxPoolSize }}
            </div>
          </div>
        </div>
      </div>

      <!-- Active & Recent Streaming Tasks -->
      <div class="metric-card">
        <div class="card-header">
          <span>流式导出任务监控（最近 15 分钟）</span>
          <span class="muted">共 {{ latest.tasks.length }} 条</span>
        </div>

        <el-table :data="latest.tasks" size="small" border max-height="280">
          <el-table-column prop="taskId" label="Task ID" width="110">
            <template #default="{ row }">
              <span class="mono" style="font-size: 11px">{{ row.taskId.slice(0, 10) }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="format" label="格式" width="64" align="center" />
          <el-table-column label="状态" width="90" align="center">
            <template #default="{ row }">
              <el-tag :type="statusTag(row.status)" size="small">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="已流式输出" min-width="140">
            <template #default="{ row }">
              <div class="mono" style="font-size: 12px">
                {{ row.exportedRows.toLocaleString() }} 行 · {{ formatBytes(row.bytesWritten) }}
              </div>
              <div class="muted mono" style="font-size: 11px">
                {{ row.rowsPerSec.toLocaleString() }} 行/s · {{ row.mbPerSec }} MB/s
              </div>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="76" align="center">
            <template #default="{ row }">
              <el-button
                v-if="row.status === 'STREAMING' || row.status === 'QUEUED'"
                type="danger"
                link
                size="small"
                @click="cancelTask(row.taskId)"
              >
                中止
              </el-button>
              <span v-else class="muted mono" style="font-size: 11px">
                {{ (row.elapsedMs / 1000).toFixed(1) }}s
              </span>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { orderApi, type TelemetrySnapshot } from '../api/client'
import { formatBytes } from '../utils/streamDownloader'

const props = defineProps<{ visible: boolean }>()
defineEmits<{ (e: 'update:visible', val: boolean): void }>()

const latest = ref<TelemetrySnapshot | null>(null)
const history = ref<number[]>([])
const MAX_POINTS = 60
let sse: EventSource | null = null

const heapRatio = computed(() => {
  if (!latest.value || latest.value.heapMaxMb <= 0) return 0
  return Math.min(100, Math.round((latest.value.heapUsedMb / latest.value.heapMaxMb) * 100))
})

const linePoints = computed(() => {
  if (history.value.length < 2 || !latest.value || latest.value.heapMaxMb <= 0) return ''
  const maxMb = latest.value.heapMaxMb
  const stepX = 560 / (MAX_POINTS - 1)
  return history.value
    .map((mb, idx) => {
      const x = Math.round(idx * stepX)
      const y = Math.round(106 - Math.min(1, mb / maxMb) * 100)
      return `${x},${y}`
    })
    .join(' ')
})

const areaPoints = computed(() => {
  if (!linePoints.value) return ''
  const lastX = Math.round((history.value.length - 1) * (560 / (MAX_POINTS - 1)))
  return `0,108 ${linePoints.value} ${lastX},108`
})

function connect() {
  disconnect()
  sse = new EventSource('/api/monitor/stream')
  sse.addEventListener('telemetry', (ev: MessageEvent) => {
    const snap = JSON.parse(ev.data) as TelemetrySnapshot
    latest.value = snap
    history.value.push(snap.heapUsedMb)
    if (history.value.length > MAX_POINTS) {
      history.value.shift()
    }
  })
}

function disconnect() {
  if (sse) {
    sse.close()
    sse = null
  }
}

async function cancelTask(taskId: string) {
  try {
    await orderApi.cancelExportTask(taskId)
    ElMessage.warning(`已发送中止指令至任务 ${taskId.slice(0, 10)}`)
  } catch (e: unknown) {
    ElMessage.error(e instanceof Error ? e.message : '中止失败')
  }
}

function statusTag(status: string) {
  switch (status) {
    case 'STREAMING':
      return 'primary'
    case 'COMPLETED':
      return 'success'
    case 'CANCELLED':
      return 'warning'
    case 'FAILED':
      return 'danger'
    default:
      return 'info'
  }
}

watch(
  () => props.visible,
  (open) => {
    if (open) connect()
    else disconnect()
  }
)

onUnmounted(() => disconnect())
</script>

<style scoped>
.monitor-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.metric-card {
  background: #ffffff;
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
  padding: 14px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  font-weight: 600;
  color: #1e293b;
  margin-bottom: 10px;
}

.sparkline {
  width: 100%;
  height: 110px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
}

.kpi-row {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 8px;
  margin-top: 10px;
}

.kpi {
  background: #f8fafc;
  padding: 8px;
  border-radius: 6px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.kpi-label {
  font-size: 11px;
  color: var(--text-muted);
}

.pool-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

.pool-item {
  background: #f8fafc;
  border-radius: 8px;
  padding: 10px;
}

.pool-title {
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 6px;
  color: #334155;
}

.pool-stats {
  font-size: 11px;
  color: var(--text-muted);
  margin-top: 6px;
}

.muted {
  color: var(--text-muted);
}

.empty-tip {
  text-align: center;
  padding: 40px 0;
  color: var(--text-muted);
}
</style>
