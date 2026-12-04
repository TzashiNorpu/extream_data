<template>
  <el-dialog
    :model-value="visible"
    title="千万级三表测试数据高速造数工具"
    width="560px"
    @update:model-value="$emit('update:visible', $event)"
  >
    <el-form label-position="top">
      <el-form-item label="造数模式">
        <el-radio-group v-model="genMode">
          <el-radio-button value="JDBC">JDBC 多线程直插（快速体验 10万~200万）</el-radio-button>
          <el-radio-button value="CSV">生成旁路 CSV（OceanBase LOAD DATA 极速千万导入）</el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item label="目标明细行数 (t_order_item，自动按比例生成 t_order 与 t_customer)">
        <el-radio-group v-model="itemCount">
          <el-radio-button :value="100000">10 万行</el-radio-button>
          <el-radio-button :value="1000000">100 万行</el-radio-button>
          <el-radio-button :value="5000000">500 万行</el-radio-button>
          <el-radio-button :value="10000000">1,000 万行</el-radio-button>
        </el-radio-group>
      </el-form-item>

      <el-form-item v-if="genMode === 'JDBC'" label="并发写入线程数与清空策略">
        <div style="display: flex; align-items: center; gap: 16px">
          <el-input-number v-model="threads" :min="1" :max="16" />
          <el-checkbox v-model="truncateFirst">造数前 TRUNCATE 清空三张表</el-checkbox>
        </div>
      </el-form-item>

      <el-form-item v-else label="CSV 输出目录（服务端相对路径）">
        <el-input v-model="outputDir" placeholder="datagen_output" />
      </el-form-item>
    </el-form>

    <div v-if="status" class="status-box">
      <div class="status-header">
        <el-tag :type="statusTag(status.status)" size="small">{{ status.status }}</el-tag>
        <span class="mono" style="font-size: 12px">{{ status.itemsPerSec.toLocaleString() }} 行/秒</span>
      </div>
      <el-progress :percentage="progressPct" :stroke-width="12" style="margin: 8px 0" />
      <div class="status-msg">{{ status.message }}</div>
      <div class="status-counts mono">
        客户: {{ status.generatedCustomers.toLocaleString() }} |
        订单: {{ status.generatedOrders.toLocaleString() }} |
        明细: {{ status.generatedItems.toLocaleString() }} / {{ status.targetItems.toLocaleString() }}
      </div>
    </div>

    <template #footer>
      <el-button v-if="status?.running" type="danger" @click="stopGen">停止造数</el-button>
      <el-button @click="$emit('update:visible', false)">关闭</el-button>
      <el-button type="primary" :disabled="status?.running" @click="startGen">开始造数</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { orderApi, type DataGenStatus } from '../api/client'

const props = defineProps<{ visible: boolean }>()
const emit = defineEmits<{
  (e: 'update:visible', val: boolean): void
  (e: 'completed'): void
}>()

const genMode = ref<'JDBC' | 'CSV'>('JDBC')
const itemCount = ref<number>(100_000)
const threads = ref<number>(6)
const truncateFirst = ref<boolean>(true)
const outputDir = ref<string>('datagen_output')
const status = ref<DataGenStatus | null>(null)
let pollTimer: number | null = null

const progressPct = computed(() => {
  if (!status.value || status.value.targetItems <= 0) return 0
  return Math.min(100, Math.round((status.value.generatedItems / status.value.targetItems) * 100))
})

async function refreshStatus() {
  try {
    const prevRunning = status.value?.running
    const next = await orderApi.getDataGenStatus()
    status.value = next
    if (prevRunning && !next.running && next.status === 'COMPLETED') {
      emit('completed')
    }
    if (!next.running) {
      stopPolling()
    }
  } catch {
    stopPolling()
  }
}

function startPolling() {
  stopPolling()
  pollTimer = window.setInterval(refreshStatus, 800)
}

function stopPolling() {
  if (pollTimer !== null) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

async function startGen() {
  try {
    if (genMode.value === 'JDBC') {
      status.value = await orderApi.startDataGen(itemCount.value, threads.value, truncateFirst.value)
    } else {
      status.value = await orderApi.startCsvDataGen(itemCount.value, outputDir.value)
    }
    startPolling()
  } catch (e: unknown) {
    ElMessage.error(e instanceof Error ? e.message : '启动造数失败')
  }
}

async function stopGen() {
  status.value = await orderApi.stopDataGen()
}

function statusTag(s: string) {
  if (s === 'RUNNING') return 'primary'
  if (s === 'COMPLETED') return 'success'
  if (s === 'FAILED') return 'danger'
  return 'info'
}

watch(
  () => props.visible,
  (open) => {
    if (open) {
      refreshStatus().then(() => {
        if (status.value?.running) startPolling()
      })
    } else {
      stopPolling()
    }
  }
)

onUnmounted(() => stopPolling())
</script>

<style scoped>
.status-box {
  background: #f8fafc;
  border: 1px solid var(--border-subtle);
  border-radius: 8px;
  padding: 12px;
}

.status-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.status-msg {
  font-size: 12px;
  color: #334155;
  margin-bottom: 4px;
}

.status-counts {
  font-size: 12px;
  color: var(--text-muted);
}
</style>
