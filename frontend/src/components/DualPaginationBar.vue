<template>
  <div class="pagination-bar">
    <div class="left-meta">
      <el-tag :type="mode === 'CURSOR' ? 'success' : 'warning'" effect="light" size="small">
        {{ mode === 'CURSOR' ? '游标深翻模式 (O(log N))' : `浅页延迟关联跳页 (第 ${currentPage ?? 1} 页)` }}
      </el-tag>
      <span class="meta-item">
        本次翻页耗时 <strong class="mono">{{ elapsedMs }} ms</strong>
      </span>
      <span class="meta-divider">|</span>
      <span class="meta-item">
        <template v-if="countLoading">
          <el-icon class="is-loading"><Loading /></el-icon>
          <span>异步统计总数中...</span>
        </template>
        <template v-else-if="countResult">
          总计 <strong class="mono">{{ countResult.total.toLocaleString() }}</strong> 条
          <el-tooltip
            :content="`COUNT 耗时 ${countResult.elapsedMs}ms · ${countResult.cached ? '命中Caffeine缓存' : '实时查询'} · ${countResult.joinPruned ? '已自动裁剪无谓JOIN' : '三表关联统计'}`"
            placement="top"
          >
            <el-tag size="small" type="info" effect="plain" style="margin-left: 6px; cursor: help">
              {{ countResult.cached ? '缓存' : `${countResult.elapsedMs}ms` }}
            </el-tag>
          </el-tooltip>
        </template>
        <template v-else>
          <span class="muted">总数待加载</span>
        </template>
      </span>
    </div>

    <div class="right-controls">
      <el-select
        :model-value="pageSize"
        size="small"
        style="width: 108px"
        @update:model-value="$emit('change-size', $event)"
      >
        <el-option :value="20" label="20 条/页" />
        <el-option :value="50" label="50 条/页" />
        <el-option :value="100" label="100 条/页" />
        <el-option :value="200" label="200 条/页" />
      </el-select>

      <el-button-group size="small">
        <el-button :disabled="loading || !hasPrev" @click="$emit('first')">首页</el-button>
        <el-button :disabled="loading || !hasPrev" @click="$emit('prev')">上一页</el-button>
        <el-button :disabled="loading || !hasNext" type="primary" @click="$emit('next')">下一页</el-button>
      </el-button-group>

      <div class="jump-box">
        <span class="jump-label">浅页跳至</span>
        <el-input-number
          v-model="jumpPageInput"
          :min="1"
          :max="maxShallowJumpPage"
          size="small"
          controls-position="right"
          style="width: 84px"
        />
        <el-button size="small" :disabled="loading" @click="triggerJump">跳转</el-button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { Loading } from '@element-plus/icons-vue'
import type { CountResult } from '../api/client'

const props = defineProps<{
  mode: 'CURSOR' | 'OFFSET'
  currentPage: number | null
  pageSize: number
  hasNext: boolean
  hasPrev: boolean
  elapsedMs: number
  maxShallowJumpPage: number
  loading: boolean
  countLoading: boolean
  countResult: CountResult | null
}>()

const emit = defineEmits<{
  (e: 'first'): void
  (e: 'prev'): void
  (e: 'next'): void
  (e: 'jump', pageNum: number): void
  (e: 'change-size', size: number): void
}>()

const jumpPageInput = ref<number>(1)

watch(
  () => props.currentPage,
  (val) => {
    if (val && val >= 1) {
      jumpPageInput.value = val
    }
  }
)

function triggerJump() {
  if (jumpPageInput.value >= 1 && jumpPageInput.value <= props.maxShallowJumpPage) {
    emit('jump', jumpPageInput.value)
  }
}
</script>

<style scoped>
.pagination-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 16px;
  background: #f8fafc;
  border-top: 1px solid var(--border-subtle);
  border-radius: 0 0 10px 10px;
}

.left-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  font-size: 13px;
  color: #334155;
}

.meta-divider {
  color: #cbd5e1;
}

.meta-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.muted {
  color: var(--text-muted);
}

.right-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}

.jump-box {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding-left: 8px;
  border-left: 1px solid #cbd5e1;
}

.jump-label {
  font-size: 12px;
  color: var(--text-muted);
}
</style>
