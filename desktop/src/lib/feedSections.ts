export type FeedMediaType = 'manga' | 'anime' | 'novel';
export type FeedSectionKind = 'latest' | 'popular' | 'search' | 'saved_search';

export const ALLOWED_FEED_TIMEOUT_SECONDS = [15, 30, 45, 60, 90, 120] as const;
export const DEFAULT_FEED_TIMEOUT_SECONDS = 45;

export interface FeedSectionItem {
  id: string;
  mediaType: FeedMediaType;
  pkgName: string;
  sourceId: string;
  sourceName: string;
  kind: FeedSectionKind;
  name?: string;
  query?: string;
  savedSearchId?: string;
  filters?: unknown[] | null;
}

export interface LegacySavedSearchLike {
  id: string;
  name?: string;
  query?: string;
  sourceId?: string;
  sourceName?: string;
  pkgName?: string;
  mediaType?: string;
  kind?: string;
  filters?: unknown[] | null;
}

export interface FeedSourceLookup {
  key: string;
  pkgName: string;
  sourceId: string;
  name: string;
}

export function normalizeFeedTimeoutSeconds(raw: unknown): number {
  const num = Number(raw);
  if (!Number.isFinite(num)) return DEFAULT_FEED_TIMEOUT_SECONDS;
  const rounded = Math.round(num);
  if ((ALLOWED_FEED_TIMEOUT_SECONDS as readonly number[]).includes(rounded)) {
    return rounded;
  }
  return Math.min(120, Math.max(15, rounded));
}

export function normalizeFeedMedia(raw: unknown): FeedMediaType {
  const v = String(raw || '').trim().toLowerCase();
  if (v === 'anime' || v === 'animes') return 'anime';
  if (v === 'novel' || v === 'novels' || v === 'light novel' || v === 'lightnovel') return 'novel';
  return 'manga';
}

export function makeStableFeedSectionId(prefix = 'sec'): string {
  const rand =
    typeof globalThis.crypto?.randomUUID === 'function'
      ? globalThis.crypto.randomUUID()
      : `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
  return `${prefix}::${rand}`;
}

export function sanitizeFeedSections(raw: unknown): FeedSectionItem[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const out: FeedSectionItem[] = [];
  for (let i = 0; i < raw.length; i++) {
    const it = raw[i];
    if (!it || typeof it !== 'object') continue;
    const obj = it as Record<string, unknown>;
    const rawId = typeof obj.id === 'string' && obj.id.trim() ? obj.id.trim() : `mig-idx::${i}`;
    if (seen.has(rawId)) continue;
    seen.add(rawId);
    const kindRaw = String(obj.kind || 'latest').trim().toLowerCase();
    const kind: FeedSectionKind =
      kindRaw === 'popular' || kindRaw === 'search' || kindRaw === 'saved_search'
        ? kindRaw
        : 'latest';
    const mediaType = normalizeFeedMedia(obj.mediaType);
    out.push({
      id: rawId,
      mediaType,
      pkgName: String(obj.pkgName || ''),
      sourceId: String(obj.sourceId || ''),
      sourceName: String(obj.sourceName || 'Fonte'),
      kind,
      name: typeof obj.name === 'string' ? obj.name : undefined,
      query: typeof obj.query === 'string' ? obj.query : '',
      savedSearchId: typeof obj.savedSearchId === 'string' ? obj.savedSearchId : undefined,
      filters: Array.isArray(obj.filters) ? obj.filters : null,
    });
  }
  return out;
}

/**
 * Non-destructive migration from legacy `feed.savedSearches` + `feed.enabledSources`
 * into the unified `feed.sections` array where every row owns a unique, stable `id`
 * independent of `sourceId` (allowing multiple rows from the same extension).
 */
export function migrateLegacyFeedConfig(
  savedSearches: LegacySavedSearchLike[],
  enabledByMedia: Partial<Record<FeedMediaType, string[]>>,
  sourcesLookup: Map<string, FeedSourceLookup>,
): FeedSectionItem[] {
  const out: FeedSectionItem[] = [];
  const seenIds = new Set<string>();

  for (const ss of savedSearches) {
    if (!ss || !ss.id) continue;
    const id = `mig-ss::${ss.id}`;
    if (seenIds.has(id)) continue;
    seenIds.add(id);
    const mediaType = normalizeFeedMedia(ss.mediaType);
    const rawKind = String(ss.kind || '').toLowerCase();
    const hasFilters = Array.isArray(ss.filters) && ss.filters.length > 0;
    const kind: FeedSectionKind =
      rawKind === 'popular' || rawKind === 'latest' || rawKind === 'search' || rawKind === 'saved_search'
        ? (rawKind as FeedSectionKind)
        : hasFilters || ss.query?.trim()
          ? 'saved_search'
          : mediaType === 'novel'
            ? 'popular'
            : 'latest';
    out.push({
      id,
      mediaType,
      pkgName: String(ss.pkgName || ''),
      sourceId: String(ss.sourceId || ''),
      sourceName: String(ss.sourceName || 'Fonte'),
      kind,
      name: ss.name,
      query: ss.query || '',
      savedSearchId: ss.id,
      filters: hasFilters ? ss.filters! : null,
    });
  }

  for (const media of ['manga', 'anime', 'novel'] as FeedMediaType[]) {
    const keys = enabledByMedia[media];
    if (!Array.isArray(keys)) continue;
    for (const key of keys) {
      if (typeof key !== 'string' || !key) continue;
      const id = `mig-src::${media}::${key}`;
      if (seenIds.has(id)) continue;
      seenIds.add(id);
      const src = sourcesLookup.get(key);
      const [fallbackPkg, fallbackId] = key.includes('::') ? key.split('::') : [key, key];
      out.push({
        id,
        mediaType: media,
        pkgName: src?.pkgName || fallbackPkg || '',
        sourceId: src?.sourceId || fallbackId || '',
        sourceName: src?.name || fallbackId || fallbackPkg || 'Fonte',
        kind: media === 'novel' ? 'popular' : 'latest',
        query: '',
        filters: null,
      });
    }
  }

  return out;
}

/**
 * Reorders a single Feed section by `delta` within the active media type without
 * disturbing rows belonging to other media types.
 */
export function moveSectionInMedia(
  sections: FeedSectionItem[],
  sectionId: string,
  delta: -1 | 1,
  media: FeedMediaType,
): FeedSectionItem[] {
  const mediaIndices: number[] = [];
  for (let i = 0; i < sections.length; i++) {
    if (sections[i].mediaType === media) mediaIndices.push(i);
  }
  const subPos = mediaIndices.findIndex((gi) => sections[gi].id === sectionId);
  if (subPos < 0) return sections;
  const subTarget = subPos + delta;
  if (subTarget < 0 || subTarget >= mediaIndices.length) return sections;
  const next = [...sections];
  const fromIdx = mediaIndices[subPos];
  const toIdx = mediaIndices[subTarget];
  const tmp = next[fromIdx];
  next[fromIdx] = next[toIdx];
  next[toIdx] = tmp;
  return next;
}

export function describeFeedSectionKind(item: Pick<FeedSectionItem, 'kind' | 'filters' | 'name' | 'query'>): string {
  const hasFilters = Array.isArray(item.filters) && item.filters.length > 0;
  if (item.kind === 'popular') return 'Populares';
  if (item.kind === 'latest') return 'Recentes';
  if (item.kind === 'saved_search') {
    const label = (item.name || item.query || '').trim();
    if (hasFilters) return label ? `Filtro salvo — ${label}` : 'Filtro salvo';
    return label ? `Busca salva — ${label}` : 'Busca salva';
  }
  const q = (item.name || item.query || '').trim();
  return q ? `Busca — ${q}` : 'Busca';
}
