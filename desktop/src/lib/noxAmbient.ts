import { invoke } from '@tauri-apps/api/core';

export type WorkDetailStyle = 'nox' | 'cinematic' | 'centered' | 'compact';
export type NoxAmbientIntensity = 'low' | 'medium' | 'high';

export interface CoverPalette {
  primaryHex: string;
  secondaryHex: string;
  glowRgb: string;
  secondaryRgb: string;
  contrastSafe: boolean;
  cached: boolean;
}

export const DEFAULT_NOX_PALETTE: CoverPalette = {
  primaryHex: '#9333EA',
  secondaryHex: '#FBBF24',
  glowRgb: '147, 51, 234',
  secondaryRgb: '251, 191, 36',
  contrastSafe: true,
  cached: false,
};

const clientPaletteCache = new Map<string, CoverPalette>();
const MAX_CLIENT_PALETTE_CACHE = 256;

export function normalizeWorkDetailStyle(raw: unknown): WorkDetailStyle {
  const v = String(raw || '').trim().toLowerCase();
  if (v === 'nox' || v === 'centered' || v === 'compact' || v === 'cinematic') return v;
  return 'nox';
}

export function normalizeAmbientIntensity(raw: unknown): NoxAmbientIntensity {
  if (raw === 1 || raw === '1' || raw === 'low') return 'low';
  if (raw === 3 || raw === '3' || raw === 'high') return 'high';
  return 'medium';
}

export function ambientAlphaFor(intensity: NoxAmbientIntensity, liteActive = false): number {
  const base = intensity === 'low' ? 0.14 : intensity === 'high' ? 0.34 : 0.23;
  return liteActive ? Number((base * 0.55).toFixed(2)) : base;
}

export async function resolveAmbientPalette(coverUrl: string | null | undefined): Promise<CoverPalette> {
  const key = (coverUrl || '').trim();
  if (!key) return DEFAULT_NOX_PALETTE;
  const hit = clientPaletteCache.get(key);
  if (hit) return { ...hit, cached: true };
  try {
    const res = await invoke<CoverPalette>('extract_cover_palette', { coverUrl: key });
    if (res && typeof res.glowRgb === 'string' && res.glowRgb.includes(',')) {
      if (clientPaletteCache.size >= MAX_CLIENT_PALETTE_CACHE) {
        const first = clientPaletteCache.keys().next().value;
        if (first) clientPaletteCache.delete(first);
      }
      clientPaletteCache.set(key, res);
      return res;
    }
  } catch {}
  return DEFAULT_NOX_PALETTE;
}

export function applyAmbientCssVars(
  el: HTMLElement | null | undefined,
  palette: CoverPalette,
  enabled: boolean,
  intensity: NoxAmbientIntensity,
  liteActive = false
) {
  if (!el) return;
  if (!enabled) {
    el.style.setProperty('--nox-ambient-rgb', DEFAULT_NOX_PALETTE.glowRgb);
    el.style.setProperty('--nox-ambient-sec-rgb', DEFAULT_NOX_PALETTE.secondaryRgb);
    el.style.setProperty('--nox-ambient-alpha', '0');
    el.dataset.noxAmbient = 'off';
    return;
  }
  el.style.setProperty('--nox-ambient-rgb', palette.glowRgb || DEFAULT_NOX_PALETTE.glowRgb);
  el.style.setProperty('--nox-ambient-sec-rgb', palette.secondaryRgb || DEFAULT_NOX_PALETTE.secondaryRgb);
  el.style.setProperty('--nox-ambient-alpha', String(ambientAlphaFor(intensity, liteActive)));
  el.dataset.noxAmbient = intensity;
}
