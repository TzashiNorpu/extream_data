export interface OrderFilterQuery {
  startTime?: string | null
  endTime?: string | null
  categoryName?: string | null
  itemStatus?: number | null
  minAmount?: number | null
  maxAmount?: number | null
  orderNo?: string | null
  orderStatus?: number | null
  payChannel?: number | null
  province?: string | null
  customerName?: string | null
  regionCode?: string | null
  vipLevel?: number | null
}

export interface OrderPageRequest {
  mode: 'CURSOR' | 'OFFSET'
  cursor?: string | null
  direction?: 'NEXT' | 'PREV'
  pageNum?: number
  pageSize: number
  filter: OrderFilterQuery
}

export interface OrderDetailRow {
  itemId: number
  orderCreatedAt: string
  orderNo: string
  orderStatus: number
  orderStatusName: string
  payChannel: number
  payChannelName: string
  skuCode: string
  productName: string
  categoryName: string
  quantity: number
  unitPrice: number
  lineAmount: number
  orderTotalAmount: number
  itemStatus: number
  itemStatusName: string
  customerCode: string
  customerName: string
  phone: string
  regionCode: string
  province: string
  vipLevel: number
  vipLevelName: string
}

export interface DualModePageResult<T> {
  records: T[]
  mode: 'CURSOR' | 'OFFSET'
  pageNum: number | null
  pageSize: number
  hasNext: boolean
  hasPrev: boolean
  nextCursor: string | null
  prevCursor: string | null
  elapsedMs: number
  maxShallowJumpPage: number
}

export interface CountResult {
  total: number
  cached: boolean
  joinPruned: boolean
  elapsedMs: number
}

export interface ColumnMeta {
  fieldName: string
  title: string
  width: number
  order: number
  defaultSelected: boolean
  maskType: string
  align: string
}

export interface ExportProviderMetadata {
  bizType: string
  displayName: string
  columns: ColumnMeta[]
  formats: ('XLSX' | 'PDF' | 'CSV')[]
  xlsxMaxRowsPerSheet: number
  pdfWarnRows: number
  pdfHardMaxRows: number
  maxConcurrent: number
}

export interface ExportTaskSnapshot {
  taskId: string
  bizType: string
  format: string
  status: string
  exportedRows: number
  bytesWritten: number
  elapsedMs: number
  rowsPerSec: number
  mbPerSec: number
  startedAt: string
  message: string | null
}

export interface PoolStats {
  poolName: string
  active: number
  idle: number
  total: number
  awaiting: number
  maxPoolSize: number
}

export interface TelemetrySnapshot {
  timestampMs: number
  heapUsedMb: number
  heapCommittedMb: number
  heapMaxMb: number
  nonHeapUsedMb: number
  gcCount: number
  gcTimeMs: number
  exportMaxConcurrent: number
  exportActiveSlots: number
  connectionPools: PoolStats[]
  tasks: ExportTaskSnapshot[]
}

export interface DataGenStatus {
  running: boolean
  status: string
  mode: string
  targetItems: number
  generatedCustomers: number
  generatedOrders: number
  generatedItems: number
  elapsedMs: number
  itemsPerSec: number
  message: string
}

export interface FilterOptions {
  categories: string[]
  regions: string[]
  provinces: string[]
  orderStatuses: { value: number; label: string }[]
  payChannels: { value: number; label: string }[]
  vipLevels: { value: number; label: string }[]
}

async function requestJson<T>(url: string, init?: RequestInit): Promise<T> {
  const res = await fetch(url, {
    headers: { 'Content-Type': 'application/json', ...(init?.headers || {}) },
    ...init
  })
  if (!res.ok) {
    let msg = `请求失败 (HTTP ${res.status})`
    try {
      const err = await res.json()
      if (err?.message) msg = err.message
    } catch {
      // ignore non-json body
    }
    throw new Error(msg)
  }
  return res.json() as Promise<T>
}

export const orderApi = {
  queryPage: (payload: OrderPageRequest) =>
    requestJson<DualModePageResult<OrderDetailRow>>('/api/orders/page', {
      method: 'POST',
      body: JSON.stringify(payload)
    }),

  queryCount: (filter: OrderFilterQuery, signal?: AbortSignal) =>
    requestJson<CountResult>('/api/orders/count', {
      method: 'POST',
      body: JSON.stringify(filter),
      signal
    }),

  getFilterOptions: () => requestJson<FilterOptions>('/api/orders/filter-options'),

  getExportMetadata: (bizType = 'order-details') =>
    requestJson<ExportProviderMetadata>(`/api/export/providers/${bizType}/metadata`),

  cancelExportTask: (taskId: string) =>
    requestJson<{ taskId: string; cancelled: boolean }>(`/api/export/tasks/${taskId}/cancel`, {
      method: 'POST'
    }),

  startDataGen: (itemCount: number, threads: number, truncateFirst: boolean) =>
    requestJson<DataGenStatus>('/api/demo/datagen/start', {
      method: 'POST',
      body: JSON.stringify({ itemCount, threads, truncateFirst })
    }),

  startCsvDataGen: (itemCount: number, outputDir: string) =>
    requestJson<DataGenStatus>('/api/demo/datagen/generate-csv', {
      method: 'POST',
      body: JSON.stringify({ itemCount, outputDir })
    }),

  stopDataGen: () => requestJson<DataGenStatus>('/api/demo/datagen/stop', { method: 'POST' }),

  getDataGenStatus: () => requestJson<DataGenStatus>('/api/demo/datagen/status')
}
