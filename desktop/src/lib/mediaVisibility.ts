import type { MediaTab } from './types';

export interface MediaVisibilityFlags {
  hideMangas: boolean;
  hideAnimes: boolean;
  hideNovels: boolean;
  hideStreaming: boolean;
}

export const ALL_MEDIA_TABS: readonly MediaTab[] = ['manga', 'anime', 'novel', 'streaming'];

export function enforceAtLeastOneVisible(flags: MediaVisibilityFlags): MediaVisibilityFlags {
  if (flags.hideMangas && flags.hideAnimes && flags.hideNovels && flags.hideStreaming) {
    return { hideMangas: false, hideAnimes: true, hideNovels: true, hideStreaming: true };
  }
  return flags;
}

export function getVisibleMediaTabs(flags: MediaVisibilityFlags): MediaTab[] {
  const safe = enforceAtLeastOneVisible(flags);
  const out: MediaTab[] = [];
  if (!safe.hideMangas) out.push('manga');
  if (!safe.hideAnimes) out.push('anime');
  if (!safe.hideNovels) out.push('novel');
  if (!safe.hideStreaming) out.push('streaming');
  return out.length > 0 ? out : ['manga'];
}

export function normalizeContentType(raw: string | null | undefined): MediaTab {
  const v = (raw ?? '').trim().toLowerCase();
  if (v === 'anime' || v === 'animes') return 'anime';
  if (v === 'novel' || v === 'novels' || v === 'light novel' || v === 'light novels' || v === 'light_novel') return 'novel';
  if (v === 'streaming' || v === 'stream' || v === 'movies' || v === 'series') return 'streaming';
  return 'manga';
}

export function isMediaVisible(media: MediaTab | string | null | undefined, flags: MediaVisibilityFlags): boolean {
  const safe = enforceAtLeastOneVisible(flags);
  const norm = normalizeContentType(media);
  if (norm === 'manga') return !safe.hideMangas;
  if (norm === 'anime') return !safe.hideAnimes;
  if (norm === 'novel') return !safe.hideNovels;
  if (norm === 'streaming') return !safe.hideStreaming;
  return !safe.hideMangas;
}

export function isLastVisibleMedia(media: MediaTab, flags: MediaVisibilityFlags): boolean {
  const visible = getVisibleMediaTabs(flags);
  return visible.length <= 1 && visible[0] === media;
}

export function coerceMediaTab(current: MediaTab, flags: MediaVisibilityFlags): MediaTab {
  const visible = getVisibleMediaTabs(flags);
  return visible.includes(current) ? current : visible[0];
}

export function coerceMediaFilter(current: MediaTab | 'all', flags: MediaVisibilityFlags): MediaTab | 'all' {
  const visible = getVisibleMediaTabs(flags);
  if (visible.length <= 1) return visible[0];
  if (current === 'all') return 'all';
  return visible.includes(current) ? current : 'all';
}

export function toAndroidMediaKey(media: MediaTab): 'Manga' | 'Anime' | 'Novel' | 'Streaming' {
  switch (media) {
    case 'anime': return 'Anime';
    case 'novel': return 'Novel';
    case 'streaming': return 'Streaming';
    default: return 'Manga';
  }
}

export function fromAndroidMediaKey(raw: string | null | undefined): MediaTab {
  return normalizeContentType(raw);
}
