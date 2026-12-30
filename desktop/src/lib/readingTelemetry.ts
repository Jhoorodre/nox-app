// Reading pace telemetry (EMA seconds/page for manga, WPM for light novels)
// and adaptive prefetch window sizing inspired by KOReader / Moon+ Reader.

export interface ReadingTelemetry {
  mangaSecPerPage: number;
  mangaSamples: number;
  novelWpm: number;
  novelSamples: number;
  updatedAt: number;
}

export const DEFAULT_TELEMETRY: ReadingTelemetry = {
  mangaSecPerPage: 14,
  mangaSamples: 0,
  novelWpm: 220,
  novelSamples: 0,
  updatedAt: 0,
};

export function parseTelemetry(raw: string | undefined | null): ReadingTelemetry {
  if (!raw) return { ...DEFAULT_TELEMETRY };
  try {
    const obj = JSON.parse(raw);
    return {
      mangaSecPerPage: Math.max(2, Math.min(120, Number(obj.mangaSecPerPage) || 14)),
      mangaSamples: Math.max(0, Number(obj.mangaSamples) || 0),
      novelWpm: Math.max(60, Math.min(700, Number(obj.novelWpm) || 220)),
      novelSamples: Math.max(0, Number(obj.novelSamples) || 0),
      updatedAt: Number(obj.updatedAt) || 0,
    };
  } catch {
    return { ...DEFAULT_TELEMETRY };
  }
}

export function recordMangaPageDuration(prev: ReadingTelemetry, sec: number): ReadingTelemetry {
  if (!Number.isFinite(sec) || sec < 1.2 || sec > 180) return prev;
  const alpha = prev.mangaSamples < 5 ? 0.35 : 0.2;
  const nextPace = prev.mangaSecPerPage * (1 - alpha) + sec * alpha;
  return {
    ...prev,
    mangaSecPerPage: Number(nextPace.toFixed(2)),
    mangaSamples: prev.mangaSamples + 1,
    updatedAt: Date.now(),
  };
}

export function recordNovelReadingRate(prev: ReadingTelemetry, wordsRead: number, minutesElapsed: number): ReadingTelemetry {
  if (!Number.isFinite(wordsRead) || !Number.isFinite(minutesElapsed) || wordsRead < 40 || minutesElapsed < 0.2) {
    return prev;
  }
  const wpm = Math.max(70, Math.min(650, wordsRead / minutesElapsed));
  const alpha = prev.novelSamples < 4 ? 0.35 : 0.2;
  return {
    ...prev,
    novelWpm: Math.round(prev.novelWpm * (1 - alpha) + wpm * alpha),
    novelSamples: prev.novelSamples + 1,
    updatedAt: Date.now(),
  };
}

export function estimateMangaRemainingMin(pagesLeft: number, secPerPage: number): number {
  if (pagesLeft <= 0) return 0;
  return Math.max(1, Math.round((pagesLeft * Math.max(2, secPerPage)) / 60));
}

export function estimateNovelRemainingMin(wordsLeft: number, wpm: number): number {
  if (wordsLeft <= 0) return 0;
  return Math.max(1, Math.round(wordsLeft / Math.max(60, wpm)));
}

export function computeAdaptivePrefetchCount(secPerPage: number, smartCacheMaxPages = 4): number {
  const cap = Math.max(1, Math.min(8, Math.round(smartCacheMaxPages)));
  if (secPerPage <= 6) return cap;
  if (secPerPage <= 15) return Math.max(2, Math.min(cap, Math.ceil(cap * 0.75)));
  return Math.max(1, Math.min(cap, 2));
}
