import { invoke } from '@tauri-apps/api/core';

export type SmartCacheMode = 'auto' | 'eco' | 'balanced' | 'performance';

export interface SmartCacheStatus {
  mode: SmartCacheMode;
  effectiveTier: string;
  totalRamMb: number;
  availableRamMb: number;
  cpuCores: number;
  dataSaver: boolean;
  coverRamBudgetMb: number;
  thumbRamBudgetMb: number;
  pageRamBudgetMb: number;
  recommendedConcurrency: number;
  recommendedPrefetchPages: number;
  recommendedEffectsLite: boolean;
}

const DEFAULT_SMART_CACHE: SmartCacheStatus = {
  mode: 'auto',
  effectiveTier: 'balanced',
  totalRamMb: 8192,
  availableRamMb: 4096,
  cpuCores: 4,
  dataSaver: false,
  coverRamBudgetMb: 48,
  thumbRamBudgetMb: 24,
  pageRamBudgetMb: 96,
  recommendedConcurrency: 6,
  recommendedPrefetchPages: 4,
  recommendedEffectsLite: false,
};

let cachedStatus: SmartCacheStatus | null = null;

export function getCachedSmartCache(): SmartCacheStatus {
  return cachedStatus ?? DEFAULT_SMART_CACHE;
}

export async function fetchSmartCacheStatus(): Promise<SmartCacheStatus> {
  try {
    const res = await invoke<SmartCacheStatus>('smart_cache_status');
    if (res && typeof res.recommendedPrefetchPages === 'number') {
      cachedStatus = res;
      return res;
    }
  } catch {}
  return DEFAULT_SMART_CACHE;
}

export async function configureSmartCache(mode: SmartCacheMode, dataSaver: boolean): Promise<SmartCacheStatus> {
  try {
    const res = await invoke<SmartCacheStatus>('smart_cache_configure', { mode, dataSaver });
    if (res && typeof res.recommendedPrefetchPages === 'number') {
      cachedStatus = res;
      return res;
    }
  } catch {}
  return DEFAULT_SMART_CACHE;
}
