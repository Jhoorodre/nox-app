// Generic adaptive performance profile for modest PCs (4-8GB RAM, <=4 cores, iGPU)
// Never caps FPS artificially and never changes the visual palette.

export type PerfModePref = 'auto' | 'standard' | 'lite';

export interface AdaptivePerfSnapshot {
  liteActive: boolean;
  reason: string;
  cores: number;
  deviceMemoryGb: number | null;
  emaFrameMs: number;
}

export function detectHardwareHint(): { cores: number; deviceMemoryGb: number | null; lowEnd: boolean } {
  const nav = typeof navigator !== 'undefined' ? (navigator as any) : null;
  const cores = typeof nav?.hardwareConcurrency === 'number' && nav.hardwareConcurrency > 0 ? nav.hardwareConcurrency : 8;
  const mem = typeof nav?.deviceMemory === 'number' && nav.deviceMemory > 0 ? nav.deviceMemory : null;
  const lowEnd = cores <= 4 || (mem !== null && mem <= 8);
  return { cores, deviceMemoryGb: mem, lowEnd };
}

export function applyAdaptivePerfAttrs(liteActive: boolean, reason: string) {
  if (typeof document === 'undefined') return;
  const root = document.documentElement;
  root.dataset.noxPerfLite = liteActive ? 'true' : 'false';
  root.dataset.noxPerfReason = reason;
}

export function computeEffectiveLite(pref: PerfModePref, emaFrameMs: number): AdaptivePerfSnapshot {
  const hw = detectHardwareHint();
  if (pref === 'lite') {
    return { liteActive: true, reason: 'user_lite', cores: hw.cores, deviceMemoryGb: hw.deviceMemoryGb, emaFrameMs };
  }
  if (pref === 'standard') {
    return { liteActive: false, reason: 'user_standard', cores: hw.cores, deviceMemoryGb: hw.deviceMemoryGb, emaFrameMs };
  }
  if (hw.lowEnd) {
    return { liteActive: true, reason: 'low_end_hw', cores: hw.cores, deviceMemoryGb: hw.deviceMemoryGb, emaFrameMs };
  }
  if (emaFrameMs > 24) {
    return { liteActive: true, reason: 'frame_time_pressure', cores: hw.cores, deviceMemoryGb: hw.deviceMemoryGb, emaFrameMs };
  }
  return { liteActive: false, reason: 'normal', cores: hw.cores, deviceMemoryGb: hw.deviceMemoryGb, emaFrameMs };
}
