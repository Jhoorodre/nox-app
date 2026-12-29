import { invoke } from '@tauri-apps/api/core';
import { SvelteMap } from 'svelte/reactivity';

const resolved = new SvelteMap<string, string>();
const failed = new SvelteMap<string, boolean>();
const inFlight = new Set<string>();

function originFromUrl(raw?: string | null): string {
  if (!raw) return '';
  try {
    const u = new URL(raw);
    if (u.protocol === 'http:' || u.protocol === 'https:') {
      return `${u.protocol}//${u.host}/`;
    }
  } catch {}
  return '';
}

export function inferReferer(primary?: string | null, fallback?: string | null): string {
  return originFromUrl(primary) || originFromUrl(fallback);
}

function cacheKey(url: string, referer: string, thumb: boolean): string {
  return `${thumb ? 't' : 'f'}|${referer}|${url}`;
}

export function getStreamingImg(url?: string | null, referer = '', thumb = true): string {
  const clean = (url || '').trim();
  if (!clean) return '';
  if (clean.startsWith('data:image/') || clean.startsWith('noxcover://') || clean.startsWith('noxthumb://') || clean.includes('noxcover.localhost') || clean.includes('noxthumb.localhost')) {
    return clean;
  }
  const key = cacheKey(clean, referer, thumb);
  if (failed.get(key)) return '';
  return resolved.get(key) || '';
}

export function isStreamingImgFailed(url?: string | null, referer = '', thumb = true): boolean {
  const clean = (url || '').trim();
  if (!clean) return true;
  return Boolean(failed.get(cacheKey(clean, referer, thumb)));
}

export function markStreamingImgFailed(url?: string | null, referer = '', thumb = true) {
  const clean = (url || '').trim();
  if (!clean) return;
  failed.set(cacheKey(clean, referer, thumb), true);
}

export function ensureStreamingImg(url?: string | null, referer = '', thumb = true) {
  const clean = (url || '').trim();
  if (!clean) return;
  if (clean.startsWith('data:image/') || clean.startsWith('noxcover://') || clean.startsWith('noxthumb://') || clean.includes('noxcover.localhost') || clean.includes('noxthumb.localhost')) {
    return;
  }
  const ref = referer || originFromUrl(clean);
  const key = cacheKey(clean, referer, thumb);
  if (resolved.has(key) || failed.get(key) || inFlight.has(key)) return;
  inFlight.add(key);
  invoke<string>('resolve_cover_url', {
    pkgName: '',
    sourceId: 'streaming',
    url: clean,
    thumb,
    upgradeIfBetter: false,
    referer: ref || null,
  })
    .then((proto) => {
      if (proto) {
        resolved.set(key, proto);
      } else {
        failed.set(key, true);
      }
    })
    .catch(() => {
      failed.set(key, true);
    })
    .finally(() => {
      inFlight.delete(key);
    });
}
