import { invoke } from '@tauri-apps/api/core';
import { listen, type UnlistenFn } from '@tauri-apps/api/event';
import { SvelteMap } from 'svelte/reactivity';

export type DownloadStatus =
  | 'queued'
  | 'preparing'
  | 'downloading'
  | 'paused'
  | 'done'
  | 'error'
  | 'canceled';

export interface DownloadStateItem {
  id: string;
  mediaType: string;
  pkgName: string;
  sourceId: string;
  sourceName: string;
  workTitle: string;
  itemName: string;
  itemUrl: string;
  status: DownloadStatus;
  progressPct: number | null;
  bytesDone: number;
  totalBytes: number | null;
  unitsDone: number;
  totalUnits: number | null;
  speedBps: number;
  etaSec: number | null;
  savedPath: string | null;
  error: string | null;
  updatedAt: string;
}

export interface EnqueueDownloadInput {
  id?: string;
  mediaType: string;
  pkgName: string;
  sourceId: string;
  sourceName: string;
  workTitle: string;
  itemName: string;
  itemUrl: string;
  directUrl?: string;
  headers?: Record<string, string>;
  subtitleUrls?: string[];
  preferredQuality?: string;
  saveAsCbz?: boolean | null;
}

/**
 * Always preserves 64-bit source IDs (> Number.MAX_SAFE_INTEGER, e.g. `6048846597387652068`)
 * by preferring the string wire field `sourceIdStr`.
 */
export function exactSourceId(item: any): string {
  if (!item) return '';
  if (typeof item === 'string') return item.trim();
  const s = item.sourceIdStr ?? item.source_id_str;
  if (typeof s === 'string' && s.trim()) return s.trim();
  const raw = item.sourceId ?? item.source_id;
  if (raw === null || raw === undefined) return '';
  return String(raw).trim();
}

export function downloadKeyFor(mediaType: string, sourceId: string, itemUrl: string): string {
  return `${(mediaType || 'manga').toLowerCase()}:${(sourceId || '').trim()}:${(itemUrl || '').trim()}`;
}

export function downloadNameKey(mediaType: string, workTitle: string, itemName: string): string {
  return `${(mediaType || 'manga').toLowerCase()}::${(workTitle || '').trim().toLowerCase()}::${(itemName || '').trim().toLowerCase()}`;
}

class DownloadStore {
  byId = new SvelteMap<string, DownloadStateItem>();
  byUrl = new SvelteMap<string, string>();
  downloadedByName = new SvelteMap<string, { path: string; sizeBytes: number; itemUrl?: string }>();
  initialized = false;
  private unlistenState: UnlistenFn | null = null;
  private unlistenClear: UnlistenFn | null = null;

  async init() {
    if (this.initialized) return;
    this.initialized = true;
    await this.hydrate();
    try {
      this.unlistenState = await listen<DownloadStateItem>('nox://download-state', (ev) => {
        if (ev.payload) this.upsert(ev.payload);
      });
      this.unlistenClear = await listen<string[]>('nox://download-state-clear', (ev) => {
        if (Array.isArray(ev.payload)) {
          for (const id of ev.payload) {
            const prev = this.byId.get(id);
            if (prev?.itemUrl) this.byUrl.delete(downloadKeyFor(prev.mediaType, prev.sourceId, prev.itemUrl));
            this.byId.delete(id);
          }
        }
      });
    } catch {}
  }

  dispose() {
    this.unlistenState?.();
    this.unlistenClear?.();
    this.unlistenState = null;
    this.unlistenClear = null;
    this.initialized = false;
  }

  async hydrate() {
    try {
      const rows = await invoke<DownloadStateItem[]>('download_queue_snapshot');
      if (Array.isArray(rows)) {
        for (const r of rows) this.upsert(r);
      }
    } catch {}
    await this.refreshDiskIndex();
  }

  async refreshDiskIndex() {
    try {
      const indexed = await invoke<Array<{
        mediaType: string;
        workTitle: string;
        chapterName: string;
        path: string;
        sizeBytes: number;
        itemUrl?: string;
      }>>('storage_index_downloads');
      this.downloadedByName.clear();
      if (Array.isArray(indexed)) {
        for (const it of indexed) {
          this.downloadedByName.set(downloadNameKey(it.mediaType, it.workTitle, it.chapterName), {
            path: it.path,
            sizeBytes: it.sizeBytes,
            itemUrl: it.itemUrl,
          });
        }
      }
    } catch {}
  }

  upsert(item: DownloadStateItem) {
    this.byId.set(item.id, item);
    if (item.itemUrl) {
      this.byUrl.set(downloadKeyFor(item.mediaType, item.sourceId, item.itemUrl), item.id);
    }
    if (item.status === 'done' && item.savedPath) {
      this.downloadedByName.set(downloadNameKey(item.mediaType, item.workTitle, item.itemName), {
        path: item.savedPath,
        sizeBytes: item.bytesDone,
        itemUrl: item.itemUrl,
      });
    }
  }

  getForItem(mediaType: string, sourceId: string, workTitle: string, itemName: string, itemUrl: string): DownloadStateItem | null {
    const exactId = downloadKeyFor(mediaType, sourceId, itemUrl);
    const direct = this.byId.get(exactId);
    if (direct) return direct;
    const mappedId = this.byUrl.get(exactId);
    if (mappedId) {
      const row = this.byId.get(mappedId);
      if (row) return row;
    }
    const disk = this.downloadedByName.get(downloadNameKey(mediaType, workTitle, itemName));
    if (disk) {
      return {
        id: exactId,
        mediaType,
        pkgName: '',
        sourceId,
        sourceName: '',
        workTitle,
        itemName,
        itemUrl,
        status: 'done',
        progressPct: 100,
        bytesDone: disk.sizeBytes,
        totalBytes: disk.sizeBytes,
        unitsDone: 1,
        totalUnits: 1,
        speedBps: 0,
        etaSec: null,
        savedPath: disk.path,
        error: null,
        updatedAt: '',
      };
    }
    return null;
  }

  markDeletedFromDisk(mediaType: string, workTitle: string, itemNames: string[], itemUrls: string[]) {
    for (const nm of itemNames) {
      this.downloadedByName.delete(downloadNameKey(mediaType, workTitle, nm));
    }
    const urlSet = new Set(itemUrls);
    for (const [id, row] of this.byId.entries()) {
      if (row.status === 'done' && (urlSet.has(row.itemUrl) || (row.workTitle === workTitle && itemNames.includes(row.itemName)))) {
        this.byUrl.delete(downloadKeyFor(row.mediaType, row.sourceId, row.itemUrl));
        this.byId.delete(id);
      }
    }
  }

  async enqueue(input: EnqueueDownloadInput): Promise<DownloadStateItem> {
    const payload = await invoke<DownloadStateItem>('download_enqueue', { request: input });
    this.upsert(payload);
    return payload;
  }

  async enqueueBatch(inputs: EnqueueDownloadInput[]): Promise<DownloadStateItem[]> {
    const rows = await invoke<DownloadStateItem[]>('download_enqueue_batch', { requests: inputs });
    for (const r of rows) this.upsert(r);
    return rows;
  }

  async pause(id: string) { await invoke('download_pause', { id }); }
  async resume(id: string) { await invoke('download_resume', { id }); }
  async pauseAll() { await invoke('download_pause_all'); }
  async resumeAll() { await invoke('download_resume_all'); }
  async cancel(id: string) { await invoke('download_cancel', { id }); }
  async retry(id: string) { await invoke('download_retry', { id }); }
  async clearDone() { await invoke('download_clear_done'); }
  async removeTask(id: string) {
    await invoke('download_remove_task', { id });
    const prev = this.byId.get(id);
    if (prev?.itemUrl) this.byUrl.delete(downloadKeyFor(prev.mediaType, prev.sourceId, prev.itemUrl));
    this.byId.delete(id);
  }

  get all(): DownloadStateItem[] {
    return Array.from(this.byId.values()).sort((a, b) => (b.updatedAt || '').localeCompare(a.updatedAt || ''));
  }

  get summary() {
    let active = 0;
    let queued = 0;
    let speedBps = 0;
    let bytesKnownDone = 0;
    let bytesKnownTotal = 0;
    let pctSum = 0;
    let pctCount = 0;
    let allKnown = true;
    for (const r of this.byId.values()) {
      if (r.status === 'downloading' || r.status === 'preparing') {
        active++;
        speedBps += r.speedBps || 0;
        if (r.totalBytes && r.totalBytes > 0) {
          bytesKnownDone += r.bytesDone || 0;
          bytesKnownTotal += r.totalBytes;
        } else if (typeof r.progressPct === 'number') {
          pctSum += r.progressPct;
          pctCount++;
        } else {
          allKnown = false;
        }
      } else if (r.status === 'queued') {
        queued++;
        allKnown = false;
      }
    }
    let overallPct: number | null = null;
    if (active > 0) {
      if (bytesKnownTotal > 0 && allKnown) {
        overallPct = Math.min(100, (bytesKnownDone / bytesKnownTotal) * 100);
      } else if (pctCount > 0) {
        overallPct = Math.min(100, pctSum / pctCount);
      }
    }
    const remainingBytes = bytesKnownTotal > bytesKnownDone ? bytesKnownTotal - bytesKnownDone : 0;
    return { active, queued, speedBps, overallPct, remainingBytes };
  }
}

export const downloadStore = new DownloadStore();
