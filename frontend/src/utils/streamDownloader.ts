import type { ExportTaskSnapshot } from '../api/client'
import { orderApi } from '../api/client'

export type ExportFormat = 'XLSX' | 'PDF' | 'CSV'

export interface StreamDownloadRequest {
  bizType: string
  format: ExportFormat
  columns: string[]
  maskEnabled: boolean
  fileName?: string
  query: Record<string, unknown>
}

export interface StreamDownloadProgress {
  channel: 'FS_ACCESS_API' | 'NATIVE_TICKET'
  status: 'PICKING' | 'STREAMING' | 'COMPLETED' | 'CANCELLED' | 'FAILED'
  taskId: string | null
  fileName: string
  bytesReceived: number
  exportedRows: number | null
  mbPerSec: number
  rowsPerSec: number | null
  elapsedMs: number
  message?: string
}

export interface ActiveDownloadController {
  cancel: () => Promise<void>
}

interface FileSystemWritableFileStreamLike extends WritableStream<Uint8Array> {
  abort: () => Promise<void>
}

interface FileSystemFileHandleLike {
  name: string
  createWritable: () => Promise<FileSystemWritableFileStreamLike>
}

declare global {
  interface Window {
    showSaveFilePicker?: (options?: {
      suggestedName?: string
      types?: Array<{ description: string; accept: Record<string, string[]> }>
    }) => Promise<FileSystemFileHandleLike>
  }
}

const FORMAT_META: Record<ExportFormat, { ext: string; mime: string; desc: string }> = {
  XLSX: {
    ext: '.xlsx',
    mime: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    desc: 'Excel 工作簿 (.xlsx)'
  },
  PDF: {
    ext: '.pdf',
    mime: 'application/pdf',
    desc: 'PDF 文档 (.pdf)'
  },
  CSV: {
    ext: '.csv',
    mime: 'text/csv',
    desc: 'CSV 逗号分隔文件 (.csv)'
  }
}

/**
 * Returns true if the current browser supports Track 1 (File System Access API pure streaming).
 */
export function supportsFileSystemAccess(): boolean {
  return typeof window !== 'undefined' && typeof window.showSaveFilePicker === 'function' && window.isSecureContext
}

/**
 * Dual-track browser-side pure streaming downloader (ZERO Blob / ZERO ArrayBuffer heap accumulation):
 *
 * - Track 1 (Chromium + Secure Context):
 *     window.showSaveFilePicker() -> fetch(POST /api/export/stream).body
 *     -> ProgressTransformStream -> fileHandle.createWritable() (direct disk write!)
 *     + simultaneous SSE subscription for server-side row count & one-click SQL cancel.
 *
 * - Track 2 (Safari / Firefox / plain HTTP fallback):
 *     POST /api/export/ticket -> hidden iframe GET /api/export/stream?ticket=...
 *     (browser native download manager writes chunked HTTP stream directly to disk with 0 JS heap)
 *     + SSE subscription for live server-side progress & cancel.
 */
export async function startPureStreamDownload(
  req: StreamDownloadRequest,
  onProgress: (p: StreamDownloadProgress) => void
): Promise<ActiveDownloadController> {
  const meta = FORMAT_META[req.format]
  const ts = formatTimestamp(new Date())
  const suggestedName = req.fileName
    ? (req.fileName.endsWith(meta.ext) ? req.fileName : req.fileName + meta.ext)
    : `${req.bizType}_${ts}${meta.ext}`

  if (supportsFileSystemAccess()) {
    return runFileSystemAccessTrack(req, suggestedName, meta, onProgress)
  }
  return runNativeTicketTrack(req, suggestedName, onProgress)
}

async function runFileSystemAccessTrack(
  req: StreamDownloadRequest,
  suggestedName: string,
  meta: { ext: string; mime: string; desc: string },
  onProgress: (p: StreamDownloadProgress) => void
): Promise<ActiveDownloadController> {
  const state: StreamDownloadProgress = {
    channel: 'FS_ACCESS_API',
    status: 'PICKING',
    taskId: null,
    fileName: suggestedName,
    bytesReceived: 0,
    exportedRows: 0,
    mbPerSec: 0,
    rowsPerSec: 0,
    elapsedMs: 0
  }
  onProgress({ ...state })

  // MUST execute first while user click gesture is active!
  let fileHandle: FileSystemFileHandleLike
  try {
    fileHandle = await window.showSaveFilePicker!({
      suggestedName,
      types: [{ description: meta.desc, accept: { [meta.mime]: [meta.ext] } }]
    })
  } catch (err: unknown) {
    if (err instanceof DOMException && err.name === 'AbortError') {
      state.status = 'CANCELLED'
      state.message = '已取消文件保存选择'
      onProgress({ ...state })
      return { cancel: async () => {} }
    }
    throw err
  }

  state.fileName = fileHandle.name || suggestedName
  state.status = 'STREAMING'
  const startedAt = performance.now()
  const abortController = new AbortController()
  let sse: EventSource | null = null
  let writable: FileSystemWritableFileStreamLike | null = null
  let cancelledByUser = false

  const controller: ActiveDownloadController = {
    cancel: async () => {
      cancelledByUser = true
      abortController.abort()
      if (state.taskId) {
        orderApi.cancelExportTask(state.taskId).catch(() => {})
      }
      if (sse) {
        sse.close()
        sse = null
      }
      if (writable) {
        await writable.abort().catch(() => {})
      }
      state.status = 'CANCELLED'
      state.message = '已中止纯流式下载并通知 OceanBase 取消查询'
      onProgress({ ...state })
    }
  }

  ;(async () => {
    try {
      const response = await fetch('/api/export/stream', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ ...req, fileName: state.fileName }),
        signal: abortController.signal
      })

      if (!response.ok) {
        let errMsg = `导出失败 (HTTP ${response.status})`
        try {
          const j = await response.json()
          if (j?.message) errMsg = j.message
        } catch {
          // ignore
        }
        throw new Error(errMsg)
      }

      if (!response.body) {
        throw new Error('当前浏览器不支持 ReadableStream 响应体')
      }

      state.taskId = response.headers.get('X-Export-Task-Id')
      onProgress({ ...state })

      if (state.taskId) {
        sse = new EventSource(`/api/export/tasks/${state.taskId}/events`)
        sse.addEventListener('progress', (ev: MessageEvent) => {
          const snap = JSON.parse(ev.data) as ExportTaskSnapshot
          state.exportedRows = snap.exportedRows
          state.rowsPerSec = snap.rowsPerSec
          onProgress({ ...state })
        })
        sse.addEventListener('done', (ev: MessageEvent) => {
          const snap = JSON.parse(ev.data) as ExportTaskSnapshot
          state.exportedRows = snap.exportedRows
          state.rowsPerSec = snap.rowsPerSec
          sse?.close()
          sse = null
          onProgress({ ...state })
        })
      }

      writable = await fileHandle.createWritable()
      let lastReportAt = performance.now()

      const progressTransform = new TransformStream<Uint8Array, Uint8Array>({
        transform(chunk, ctrl) {
          state.bytesReceived += chunk.byteLength
          const now = performance.now()
          if (now - lastReportAt >= 200) {
            lastReportAt = now
            state.elapsedMs = Math.max(1, Math.round(now - startedAt))
            state.mbPerSec = Number(
              (state.bytesReceived / (1024 * 1024) / (state.elapsedMs / 1000)).toFixed(2)
            )
            onProgress({ ...state })
          }
          ctrl.enqueue(chunk)
        }
      })

      // Pure streaming pipe: HTTP socket -> TransformStream -> OS Disk File (ZERO Blob in RAM!)
      await response.body.pipeThrough(progressTransform).pipeTo(writable)

      state.elapsedMs = Math.max(1, Math.round(performance.now() - startedAt))
      state.mbPerSec = Number(
        (state.bytesReceived / (1024 * 1024) / (state.elapsedMs / 1000)).toFixed(2)
      )
      state.status = 'COMPLETED'
      state.message = `已纯流式落盘至 ${state.fileName}`
      onProgress({ ...state })
    } catch (err: unknown) {
      if (cancelledByUser || (err instanceof DOMException && err.name === 'AbortError')) {
        state.status = 'CANCELLED'
        state.message = '导出已中止'
      } else {
        if (writable) {
          await writable.abort().catch(() => {})
        }
        state.status = 'FAILED'
        state.message = err instanceof Error ? err.message : '流式下载异常'
      }
      onProgress({ ...state })
    } finally {
      if (sse) {
        sse.close()
        sse = null
      }
    }
  })()

  return controller
}

async function runNativeTicketTrack(
  req: StreamDownloadRequest,
  suggestedName: string,
  onProgress: (p: StreamDownloadProgress) => void
): Promise<ActiveDownloadController> {
  const state: StreamDownloadProgress = {
    channel: 'NATIVE_TICKET',
    status: 'STREAMING',
    taskId: null,
    fileName: suggestedName,
    bytesReceived: 0,
    exportedRows: 0,
    mbPerSec: 0,
    rowsPerSec: 0,
    elapsedMs: 0,
    message: '正在通过一次性票据启动浏览器原生纯流式下载...'
  }
  onProgress({ ...state })

  const res = await fetch('/api/export/ticket', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ ...req, fileName: suggestedName })
  })
  if (!res.ok) {
    let errMsg = `换取导出票据失败 (HTTP ${res.status})`
    try {
      const j = await res.json()
      if (j?.message) errMsg = j.message
    } catch {
      // ignore
    }
    state.status = 'FAILED'
    state.message = errMsg
    onProgress({ ...state })
    throw new Error(errMsg)
  }

  const ticket = (await res.json()) as { ticketId: string; taskId: string; expiresInSec: number }
  state.taskId = ticket.taskId
  onProgress({ ...state })

  const sse = new EventSource(`/api/export/tasks/${ticket.taskId}/events`)
  const applySnapshot = (snap: ExportTaskSnapshot, isDone: boolean) => {
    state.exportedRows = snap.exportedRows
    state.bytesReceived = snap.bytesWritten
    state.elapsedMs = snap.elapsedMs
    state.rowsPerSec = snap.rowsPerSec
    state.mbPerSec = snap.mbPerSec
    if (isDone) {
      if (snap.status === 'COMPLETED') {
        state.status = 'COMPLETED'
        state.message = '浏览器原生纯流式下载完成'
      } else if (snap.status === 'CANCELLED') {
        state.status = 'CANCELLED'
        state.message = snap.message || '导出已中止'
      } else {
        state.status = 'FAILED'
        state.message = snap.message || '导出失败'
      }
      sse.close()
    }
    onProgress({ ...state })
  }

  sse.addEventListener('progress', (ev: MessageEvent) => applySnapshot(JSON.parse(ev.data), false))
  sse.addEventListener('done', (ev: MessageEvent) => applySnapshot(JSON.parse(ev.data), true))
  sse.onerror = () => {}

  const iframe = document.createElement('iframe')
  iframe.style.display = 'none'
  iframe.src = `/api/export/stream?ticket=${encodeURIComponent(ticket.ticketId)}`
  document.body.appendChild(iframe)
  setTimeout(() => iframe.remove(), 60_000)

  return {
    cancel: async () => {
      if (state.taskId) {
        await orderApi.cancelExportTask(state.taskId).catch(() => {})
      }
      sse.close()
      state.status = 'CANCELLED'
      state.message = '已通知服务端中止导出并取消 OceanBase 查询'
      onProgress({ ...state })
    }
  }
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`
}

function formatTimestamp(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}_${pad(d.getHours())}${pad(d.getMinutes())}${pad(d.getSeconds())}`
}
