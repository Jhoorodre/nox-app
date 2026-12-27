/**
 * Color normalization, WCAG 2.1 contrast utilities, and dynamic accent application
 * for Project Nox Desktop (v0.4.0 Obsidian Purple defaults preserved).
 */

export const DEFAULT_PRIMARY_HEX = '#9333ea';
export const DEFAULT_SECONDARY_HEX = '#fbbf24';

const DEFAULT_PRIMARY_HOVER_HEX = '#a855f7';
const DEFAULT_ON_PRIMARY_HEX = '#faf5ff';
const DEFAULT_ON_ACCENT_HEX = '#1f1402';

export function normalizeHex(raw: string): string | null {
  if (typeof raw !== 'string') return null;
  let cleaned = raw.trim();
  if (!cleaned) return null;
  if (cleaned.startsWith('#')) cleaned = cleaned.slice(1);
  if (/^[0-9a-fA-F]{3}$/.test(cleaned)) {
    cleaned = cleaned
      .split('')
      .map((ch) => ch + ch)
      .join('');
  }
  if (!/^[0-9a-fA-F]{6}$/.test(cleaned)) return null;
  return `#${cleaned.toLowerCase()}`;
}

function parseRgb(hex: string): [number, number, number] | null {
  const norm = normalizeHex(hex);
  if (!norm) return null;
  const r = parseInt(norm.slice(1, 3), 16);
  const g = parseInt(norm.slice(3, 5), 16);
  const b = parseInt(norm.slice(5, 7), 16);
  return [r, g, b];
}

export function hexToRgbTuple(hex: string): string {
  const rgb = parseRgb(hex);
  if (!rgb) return '0, 0, 0';
  return `${rgb[0]}, ${rgb[1]}, ${rgb[2]}`;
}

function relativeLuminance(rgb: [number, number, number]): number {
  const [r, g, b] = rgb.map((channel) => {
    const s = channel / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

export function contrastRatio(hexA: string, hexB: string): number {
  const rgbA = parseRgb(hexA);
  const rgbB = parseRgb(hexB);
  if (!rgbA || !rgbB) return 1;
  const lA = relativeLuminance(rgbA);
  const lB = relativeLuminance(rgbB);
  const lighter = Math.max(lA, lB);
  const darker = Math.min(lA, lB);
  return (lighter + 0.05) / (darker + 0.05);
}

export function pickReadableForeground(bgHex: string): string {
  const whiteRatio = contrastRatio(bgHex, '#ffffff');
  const darkRatio = contrastRatio(bgHex, '#111111');
  return darkRatio >= whiteRatio ? '#111111' : '#ffffff';
}

function lightenHex(hex: string, amount = 0.14): string {
  const rgb = parseRgb(hex);
  if (!rgb) return DEFAULT_PRIMARY_HOVER_HEX;
  const mix = (c: number) => Math.max(0, Math.min(255, Math.round(c + (255 - c) * amount)));
  const toHex = (c: number) => c.toString(16).padStart(2, '0');
  return `#${toHex(mix(rgb[0]))}${toHex(mix(rgb[1]))}${toHex(mix(rgb[2]))}`;
}

function mixHex(baseHex: string, targetHex: string, ratio: number): string {
  const a = parseRgb(baseHex) ?? [10, 6, 18];
  const b = parseRgb(targetHex) ?? [147, 51, 234];
  const t = Math.max(0, Math.min(1, ratio));
  const blend = (ca: number, cb: number) => Math.max(0, Math.min(255, Math.round(ca + (cb - ca) * t)));
  const toHex = (c: number) => c.toString(16).padStart(2, '0');
  return `#${toHex(blend(a[0], b[0]))}${toHex(blend(a[1], b[1]))}${toHex(blend(a[2], b[2]))}`;
}

export function applyAccentColorsToDocument(
  primaryHex?: string | null,
  secondaryHex?: string | null
): void {
  if (typeof document === 'undefined' || !document.documentElement) return;
  const root = document.documentElement;

  const p = primaryHex ? normalizeHex(primaryHex) : null;
  if (p) {
    const pHover = p === DEFAULT_PRIMARY_HEX ? DEFAULT_PRIMARY_HOVER_HEX : lightenHex(p, 0.14);
    const pOn = p === DEFAULT_PRIMARY_HEX ? DEFAULT_ON_PRIMARY_HEX : pickReadableForeground(p);
    const pRgb = hexToRgbTuple(p);
    root.style.setProperty('--user-primary', p);
    root.style.setProperty('--user-primary-rgb', pRgb);
    root.style.setProperty('--user-primary-hover', pHover);
    root.style.setProperty('--user-on-primary', pOn);
    root.style.setProperty('--primary', p);
    root.style.setProperty('--primary-rgb', pRgb);
    root.style.setProperty('--primary-hover', pHover);
    root.style.setProperty('--on-primary', pOn);
    root.dataset.customPrimary = 'true';
  } else {
    root.style.removeProperty('--user-primary');
    root.style.removeProperty('--user-primary-rgb');
    root.style.removeProperty('--user-primary-hover');
    root.style.removeProperty('--user-on-primary');
    root.style.setProperty('--primary', DEFAULT_PRIMARY_HEX);
    root.style.setProperty('--primary-rgb', hexToRgbTuple(DEFAULT_PRIMARY_HEX));
    root.style.setProperty('--primary-hover', DEFAULT_PRIMARY_HOVER_HEX);
    root.style.setProperty('--on-primary', DEFAULT_ON_PRIMARY_HEX);
    delete root.dataset.customPrimary;
  }

  const s = secondaryHex ? normalizeHex(secondaryHex) : null;
  if (s) {
    const sRgb = hexToRgbTuple(s);
    const sOn = s === DEFAULT_SECONDARY_HEX ? DEFAULT_ON_ACCENT_HEX : pickReadableForeground(s);
    root.style.setProperty('--user-accent', s);
    root.style.setProperty('--user-accent-rgb', sRgb);
    root.style.setProperty('--user-accent-soft', `rgba(${sRgb}, 0.16)`);
    root.style.setProperty('--user-on-accent', sOn);
    root.style.setProperty('--accent', s);
    root.style.setProperty('--accent-rgb', sRgb);
    root.style.setProperty('--accent-soft', `rgba(${sRgb}, 0.16)`);
    root.style.setProperty('--on-accent', sOn);
    root.dataset.customAccent = 'true';
  } else {
    const defRgb = hexToRgbTuple(DEFAULT_SECONDARY_HEX);
    root.style.removeProperty('--user-accent');
    root.style.removeProperty('--user-accent-rgb');
    root.style.removeProperty('--user-accent-soft');
    root.style.removeProperty('--user-on-accent');
    root.style.setProperty('--accent', DEFAULT_SECONDARY_HEX);
    root.style.setProperty('--accent-rgb', defRgb);
    root.style.setProperty('--accent-soft', `rgba(${defRgb}, 0.16)`);
    root.style.setProperty('--on-accent', DEFAULT_ON_ACCENT_HEX);
    delete root.dataset.customAccent;
  }

  // Unified active action button tokens (library + tracker) respecting custom primary/secondary accents.
  const activePrimary = p ?? DEFAULT_PRIMARY_HEX;
  const activeSecondary = s ?? DEFAULT_SECONDARY_HEX;
  const isDefaultPrimary = activePrimary === DEFAULT_PRIMARY_HEX;
  const rawActionBg = isDefaultPrimary ? '#4c1d95' : mixHex('#0a0612', activePrimary, 0.44);
  const actionBgSolid = contrastRatio(rawActionBg, activeSecondary) < 3.0
    ? mixHex('#090610', activePrimary, 0.22)
    : rawActionBg;
  const actionBgRgb = hexToRgbTuple(actionBgSolid);
  const actionFg = contrastRatio(actionBgSolid, activeSecondary) >= 3.0
    ? activeSecondary
    : pickReadableForeground(actionBgSolid);
  const actionFgRgb = hexToRgbTuple(actionFg);
  root.style.setProperty('--primary-action-bg', `rgba(${actionBgRgb}, ${isDefaultPrimary ? '0.86' : '0.88'})`);
  root.style.setProperty('--primary-action-bg-solid', actionBgSolid);
  root.style.setProperty('--primary-action-fg', actionFg);
  root.style.setProperty('--primary-action-border', `rgba(${actionFgRgb}, 0.68)`);
}
