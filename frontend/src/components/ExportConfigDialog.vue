<template>
  <el-dialog
    :model-value="visible"
    title="全链路纯流式导出配置"
    width="680px"
    destroy-on-close
    @update:model-value="$emit('update:visible', $event)"
  >
    <div class="channel-banner">
      <el-alert
        :type="isFsApi ? 'success' : 'info'"
        :closable="false"
        show-icon
      >
        <template #title>
          <span v-if="isFsApi">
            当前浏览器将启用 <strong>通道 1：File System Access API 纯流式直写磁盘</strong>（0 Blob 堆内存、支持实时字节进度与一键中止 OceanBase 查询）
          </span>
          <span v-else>
            当前环境将自动降级为 <strong>通道 2：一次性 Ticket + 浏览器原生 Chunked 流式下载</strong>（同样 0 JS 内存堆积，并通过 SSE 实时回显服务端进度）
          </span>
        </template>
      </el-alert>
    </div>

    <el-form label-position="top" style="margin-top: 14px">
      <el-form-item label="1. 选择纯流式导出格式">
        <el-radio-group v-model="selectedFormat" size="default">
          <el-radio-button value="XLSX">
            Excel (.xlsx) · 零临时文件多Sheet纯流式
          </el-radio-button>
          <el-radio-button value="PDF">
            PDF (.pdf) · OpenPDF 分块刷页纯流式
          </el-radio-button>
          <el-radio-button value="CSV">
            CSV (.csv) · 极限吞吐 UTF-8 BOM
          </el-radio-button>
        </el-radio-group>
        <div class="format-hint">
          <template v-if="selectedFormat === 'XLSX'">
            Sheet-First Metadata-Last 协议直写 HTTP Zip 流，单 Sheet 满
            <strong class="mono">{{ (metadata?.xlsxMaxRowsPerSheet ?? 1000000).toLocaleString() }}</strong>
            行自动切分新工作表，服务端零磁盘临时文件。
          </template>
          <template v-else-if="selectedFormat === 'PDF'">
            采用 <code>table.setComplete(false)</code> 分批刷页释放内存，支持每页重复表头与中文字体。
          </template>
          <template v-else>
            RFC-4180 标准流式输出，带 UTF-8 BOM 防止 Excel 打开中文乱码，适合千万级极速导出。
          </template>
        </div>
      </el-form-item>

      <el-alert
        v-if="showPdfLargeWarning"
        type="warning"
        show-icon
        :closable="false"
        style="margin-bottom: 14px"
      >
        <template #title>
          当前预估数据量 ({{ estimatedTotal?.toLocaleString() }} 行) 超过 PDF 推荐阅读阈值
          ({{ (metadata?.pdfWarnRows ?? 200000).toLocaleString() }} 行)
        </template>
        <template #default>
          <div style="font-size: 12px; line-height: 1.6">
            后端 PDF 引擎仍保持 O(1) 纯流式分块刷页，但数十万页 PDF 文件体积巨大且阅读器打开较慢。
            建议优先切换 <strong>Excel / CSV</strong>；如需压测 PDF 极限纯流式，请勾选下方确认继续：
          </div>
          <el-checkbox v-model="confirmLargePdf" style="margin-top: 6px">
            我已了解，确认放开阈值继续纯流式导出 PDF
          </el-checkbox>
        </template>
      </el-alert>

      <el-form-item label="2. 敏感字段脱敏与文件名">
        <div class="inline-row">
          <el-switch
            v-model="maskEnabled"
            active-text="开启敏感字段流式脱敏（客户姓名/手机号）"
            inactive-text="原样输出"
          />
          <el-input
            v-model="fileName"
            placeholder="自定义文件名（可选，留空自动带时间戳）"
            style="width: 260px"
            clearable
          />
        </div>
      </el-form-item>

      <el-form-item label="3. 动态列裁剪（仅流式输出所选列，减少网络与格式化开销）">
        <div class="col-toolbar">
          <el-button link type="primary" @click="selectAll">全选</el-button>
          <el-button link type="primary" @click="selectDefaults">恢复默认列</el-button>
          <span class="col-count">已选 {{ selectedColumns.length }} / {{ metadata?.columns.length ?? 0 }} 列</span>
        </div>
        <el-checkbox-group v-model="selectedColumns" class="col-grid">
          <el-checkbox
            v-for="col in metadata?.columns || []"
            :key="col.fieldName"
            :value="col.fieldName"
            border
            size="small"
          >
            {{ col.title }}
            <span v-if="col.maskType !== 'NONE'" class="mask-badge">脱敏</span>
          </el-checkbox>
        </el-checkbox-group>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="$emit('update:visible', false)">取消</el-button>
      <el-button
        type="primary"
        :disabled="selectedColumns.length === 0 || (showPdfLargeWarning && !confirmLargePdf)"
        @click="handleConfirm"
      >
        立即启动全链路纯流式导出
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { ExportProviderMetadata } from '../api/client'
import { supportsFileSystemAccess, type ExportFormat } from '../utils/streamDownloader'

const props = defineProps<{
  visible: boolean
  metadata: ExportProviderMetadata | null
  estimatedTotal: number | null
}>()

const emit = defineEmits<{
  (e: 'update:visible', val: boolean): void
  (e: 'confirm', payload: { format: ExportFormat; columns: string[]; maskEnabled: boolean; fileName: string }): void
}>()

const isFsApi = supportsFileSystemAccess()
const selectedFormat = ref<ExportFormat>('XLSX')
const maskEnabled = ref(true)
const fileName = ref('')
const selectedColumns = ref<string[]>([])
const confirmLargePdf = ref(false)

const showPdfLargeWarning = computed(() => {
  if (selectedFormat.value !== 'PDF') return false
  const warn = props.metadata?.pdfWarnRows ?? 200_000
  return props.estimatedTotal !== null && props.estimatedTotal > warn
})

watch(
  () => props.visible,
  (open) => {
    if (open) {
      confirmLargePdf.value = false
      if (selectedColumns.value.length === 0 && props.metadata) {
        selectDefaults()
      }
    }
  }
)

watch(
  () => props.metadata,
  (meta) => {
    if (meta && selectedColumns.value.length === 0) {
      selectDefaults()
    }
  },
  { immediate: true }
)

function selectAll() {
  selectedColumns.value = (props.metadata?.columns || []).map((c) => c.fieldName)
}

function selectDefaults() {
  selectedColumns.value = (props.metadata?.columns || [])
    .filter((c) => c.defaultSelected)
    .map((c) => c.fieldName)
}

function handleConfirm() {
  // Emit synchronously so File System Access API showSaveFilePicker stays inside user click gesture!
  emit('confirm', {
    format: selectedFormat.value,
    columns: [...selectedColumns.value],
    maskEnabled: maskEnabled.value,
    fileName: fileName.value.trim()
  })
  emit('update:visible', false)
}
</script>

<style scoped>
.format-hint {
  margin-top: 8px;
  font-size: 12px;
  color: var(--text-muted);
  line-height: 1.5;
}

.inline-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
}

.col-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 8px;
}

.col-count {
  margin-left: auto;
  font-size: 12px;
  color: var(--text-muted);
}

.col-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  width: 100%;
}

.col-grid :deep(.el-checkbox.is-bordered) {
  margin: 0;
  width: 100%;
}

.mask-badge {
  display: inline-block;
  margin-left: 4px;
  padding: 0 4px;
  font-size: 10px;
  border-radius: 3px;
  background: #fef3c7;
  color: #b45309;
}
</style>
