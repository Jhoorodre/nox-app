<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { SvelteMap } from 'svelte/reactivity';
  import type { ReaderFitMode, ReaderMode } from '../lib/types';
  import { toFriendlyError, type FriendlyError } from '../lib/errors';
  import Icon from './Icon.svelte';
  import StatusState from './StatusState.svelte';
  import NoxSelect from './ui/NoxSelect.svelte';

  interface PageItem {
    index: number;
    url: string;
    imageUrl?: string;
    dataUrl?: string;
  }

  interface Props {
    title: string;
    chapterName: string;
    pkgName: string;
    sourceId: string;
    pages: PageItem[];
    initialIndex?: number;
    initialMode?: ReaderMode;
    initialFit?: ReaderFitMode;
    initialWidthPct?: number;
    preloadPages?: number;
    onClose: () => void;
    onPageChange?: (pageIndex: number) => void;
    onModeChange?: (mode: ReaderMode, fit: ReaderFitMode, widthPct: number) => void;
    onOpenWebView?: () => void;
  }

  let {
    title,
    chapterName,
    pkgName,
    sourceId,
    pages,
    initialIndex = 0,
    initialMode = 'webtoon',
    initialFit = 'auto',
    initialWidthPct = 78,
    preloadPages = 4,
    onClose,
    onPageChange,
    onModeChange,
    onOpenWebView,
  }: Props = $props();

  let mode = $state<ReaderMode>(initialMode);
  let fit = $state<ReaderFitMode>(initialFit);
  let widthPct = $state(initialWidthPct);
  let currentIndex = $state(Math.max(0, Math.min(initialIndex, Math.max(0, pages.length - 1))));
  let zoom = $state(1);
  let panX = $state(0);
  let panY = $state(0);
  let brightness = $state(100);
  let contrast = $state(100);
  let saturate = $state(100);
  let grayscale = $state(false);
  let invertedColors = $state(false);
  let readerBgTheme = $state('black');
  let webtoonSidePad = $state(0);
  let showPageNumberPref = $state(true);
  let mouseWheelStep = $state(120);
  let showTranslationsPref = $state(true);
  let hudVisible = $state(true);
  let settingsOpen = $state(false);
  const TARGET_LANGUAGES = [
    { value: 'pt-BR', label: 'Português (BR)' },
    { value: 'pt', label: 'Português (PT)' },
    { value: 'en', label: 'Inglês' },
    { value: 'es', label: 'Espanhol' },
    { value: 'fr', label: 'Francês' },
    { value: 'de', label: 'Alemão' },
    { value: 'it', label: 'Italiano' },
    { value: 'ja', label: 'Japonês' },
    { value: 'ko', label: 'Coreano' },
    { value: 'zh', label: 'Chinês' },
    { value: 'ru', label: 'Russo' },
    { value: 'ar', label: 'Árabe (RTL)' },
    { value: 'id', label: 'Indonésio' },
    { value: 'tr', label: 'Turco' },
    { value: 'vi', label: 'Vietnamita' },
    { value: 'pl', label: 'Polonês' },
  ];

  function mapEngineOrdinalToProvider(engine: number): string {
    switch (engine) {
      case 0: return 'offline';
      case 3: return 'groq';
      case 6: return 'deepseek';
      case 8: return 'custom';
      case 9: return 'mymemory';
      case 11: return 'grok';
      case 12: return 'openrouter';
      case 13: return 'openai';
      default: return 'google_free';
    }
  }

  function parseGlossaryJson(raw: string): Record<string, string> {
    if (!raw || !raw.trim()) return {};
    try {
      const parsed = JSON.parse(raw);
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {};
      const out: Record<string, string> = {};
      for (const [k, v] of Object.entries(parsed)) {
        if (k.trim() && v !== undefined && v !== null) out[k] = String(v);
      }
      return out;
    } catch {
      return {};
    }
  }

  let ocrOpen = $state(false);
  let ocrBusy = $state(false);
  let ocrMsg = $state('');
  let ocrTargetLang = $state('pt-BR');
  let ocrSourceLang = $state('auto');
  let ocrProvider = $state('google_free');
  let ocrForceTranslate = $state(false);
  let ocrGlossaryJson = $state('{}');
  let ocrTranslationEngine = $state(10);
  let ocrFallbackEngine = $state(1);
  let ocrTemperature = $state('0.3');
  let ocrMaxOutputTokens = $state('8192');
  let ocrStrictOfflineMode = $state(false);
  let ocrAllowPaidKeyFallback = $state(false);
  let ocrKeepStylizedOriginal = $state(true);
  let ocrFontPerBalloonType = $state(true);
  let ocrBlendLetteringIntoArt = $state(false);
  let ocrBalloonContourFitting = $state(true);
  let ocrHybridInpainting = $state(true);
  let ocrTranslationFont = $state(3);
  let ocrSaveInCbz = $state(false);
  let ocrLiveWholeChapter = $state(false);
  let ocrSkippedSameLang = $state(false);
  let ocrRegions = $state<Array<{ x: number; y: number; w: number; h: number; sourceText: string; translatedText: string; confidence?: number; isVertical?: boolean }>>([]);
  let translatedPages = $state<Record<number, string>>({});
  let fullscreen = $state(false);

  async function runOcrAndTranslateCurrent(forceOverride = false) {
    const src = imgCache.get(currentIndex);
    if (!src) {
      ocrMsg = 'Aguarde o carregamento da página atual.';
      return;
    }
    const useForce = forceOverride || ocrForceTranslate;
    ocrSkippedSameLang = false;
    ocrBusy = true;
    ocrMsg = 'Executando PP-OCRv6 local...';
    try {
      const b64 = src.split(',')[1] || '';
      const regions = await invoke<typeof ocrRegions>('ocr_recognize_page', {
        imageBase64: b64,
        isRtl: mode === 'rtl',
      });
      ocrRegions = regions;
      if (regions.length === 0) {
        ocrMsg = 'Nenhum balão de texto detectado nesta página.';
        return;
      }
      const joined = regions.map((r) => r.sourceText).join(' ');
      const verdict = await invoke<{ decision: string; detectedLang: string }>('ocr_detect_language', {
        sampleText: joined,
        targetLang: ocrTargetLang,
        hintLang: ocrSourceLang !== 'auto' ? ocrSourceLang : null,
        forceTranslate: useForce,
      });
      if (verdict.decision === 'SKIPPED_SAME_LANGUAGE' && !useForce) {
        ocrSkippedSameLang = true;
        ocrMsg = `Conteúdo já está em ${verdict.detectedLang}. Tradução dispensada.`;
        return;
      }
      if (ocrStrictOfflineMode || ocrProvider === 'offline') {
        ocrRegions = regions.map((r) => ({ ...r, translatedText: r.sourceText }));
        ocrMsg = `${ocrRegions.length} balão(ões) detectados localmente. Tradução online bloqueada (modo offline).`;
        return;
      }
      ocrMsg = `Traduzindo ${regions.length} trecho(s)...`;
      const tr = await invoke<{ providerUsed: string; translations: string[] }>('ocr_translate_batch', {
        request: {
          texts: regions.map((r) => r.sourceText),
          sourceLang: ocrSourceLang !== 'auto' ? ocrSourceLang : (verdict.detectedLang || 'auto'),
          targetLang: ocrTargetLang,
          providerId: ocrProvider,
          glossary: parseGlossaryJson(ocrGlossaryJson),
        },
      });
      ocrRegions = regions.map((r, i) => ({
        ...r,
        translatedText: tr.translations[i] ?? r.sourceText,
      }));
      ocrMsg = `${ocrRegions.length} trecho(s) traduzidos (${tr.providerUsed}). Revise ou aplique na página.`;
    } catch (e) {
      ocrMsg = typeof e === 'string' ? e : 'Erro no OCR/tradução local.';
    } finally {
      ocrBusy = false;
    }
  }

  async function applyRenderedPage() {
    const src = imgCache.get(currentIndex);
    if (!src || ocrRegions.length === 0) return;
    ocrBusy = true;
    try {
      const b64 = src.split(',')[1] || '';
      const renderedB64 = await invoke<string>('ocr_render_page', {
        imageBase64: b64,
        regions: ocrRegions,
        useArabicFont: ocrTargetLang.startsWith('ar'),
      });
      translatedPages = { ...translatedPages, [currentIndex]: `data:image/png;base64,${renderedB64}` };
      ocrMsg = 'Página traduzida aplicada! Você pode reverter a qualquer momento.';
    } catch (e) {
      ocrMsg = typeof e === 'string' ? e : 'Falha ao renderizar balões.';
    } finally {
      ocrBusy = false;
    }
  }

  async function exportCurrentCbz() {
    const entries: Array<[string, string]> = [];
    for (let i = 0; i < pages.length; i++) {
      const dataUrl = translatedPages[i] || imgCache.get(i);
      if (!dataUrl) continue;
      entries.push([`page_${String(i + 1).padStart(3, '0')}.png`, dataUrl]);
    }
    if (entries.length === 0) {
      ocrMsg = 'Carregue ou traduza ao menos uma página antes de exportar.';
      return;
    }
    const safeTitle = title.replace(/[^a-zA-Z0-9_-]+/g, '_').slice(0, 48) || 'nox_chapter';
    const fileName = `${safeTitle}_traduzido.cbz`;
    ocrBusy = true;
    try {
      const res = await invoke<{ bytes: number; path: string }>('ocr_export_cbz_managed', { pages: entries, fileName });
      ocrMsg = `CBZ exportado (${Math.round(res.bytes / 1024)} KB) em ${res.path}`;
    } catch (e) {
      ocrMsg = typeof e === 'string' ? e : 'Falha ao exportar CBZ.';
    } finally {
      ocrBusy = false;
    }
  }

  // Fine-grained reactive SvelteMap caches so loading 1 page never re-renders all sibling pages!
  let imgCache = new SvelteMap<number, string>();
  let imgErrors = new SvelteMap<number, FriendlyError>();
  let loadingSet = new SvelteMap<number, boolean>();
  let naturalRatios = new SvelteMap<number, number>();
  let inFlight = new Set<number>();
  let scrollEl: HTMLElement | undefined = $state();
  let dragging = false;
  let dragStartX = 0;
  let dragStartY = 0;
  let clickStartX = 0;
  let clickStartY = 0;
  let clickStartTime = 0;
  let hideTimer: ReturnType<typeof setTimeout> | null = null;

  const isContinuous = $derived(mode === 'webtoon' || mode === 'vertical_paged');
  const activeFilter = $derived(
    brightness === 100 && contrast === 100 && saturate === 100 && !grayscale && !invertedColors
      ? ''
      : `brightness(${brightness}%) contrast(${contrast}%) saturate(${saturate}%)`
          + (grayscale ? ' grayscale(100%)' : '')
          + (invertedColors ? ' invert(100%)' : '')
  );

  function applyTranslationPref(key: string, value: any) {
    if (key === 'tr.translateToLanguage') ocrTargetLang = String(value);
    else if (key === 'tr.translateFromLanguage') ocrSourceLang = String(value);
    else if (key === 'tr.forceTranslate') ocrForceTranslate = Boolean(value);
    else if (key === 'tr.glossaryJson') ocrGlossaryJson = String(value ?? '{}');
    else if (key === 'tr.translationEngine') {
      ocrTranslationEngine = Number(value);
      ocrProvider = ocrStrictOfflineMode ? 'offline' : mapEngineOrdinalToProvider(ocrTranslationEngine);
    } else if (key === 'tr.translationFallbackEngine') ocrFallbackEngine = Number(value);
    else if (key === 'tr.translationEngineTemperature') ocrTemperature = String(value);
    else if (key === 'tr.translationEngineMaxOutputTokens') ocrMaxOutputTokens = String(value);
    else if (key === 'tr.strictOfflineMode') {
      ocrStrictOfflineMode = Boolean(value);
      ocrProvider = ocrStrictOfflineMode ? 'offline' : mapEngineOrdinalToProvider(ocrTranslationEngine);
    } else if (key === 'tr.allowPaidKeyFallback') ocrAllowPaidKeyFallback = Boolean(value);
    else if (key === 'tr.keepStylizedOriginal') ocrKeepStylizedOriginal = Boolean(value);
    else if (key === 'tr.fontPerBalloonType') ocrFontPerBalloonType = Boolean(value);
    else if (key === 'tr.blendLetteringIntoArt') ocrBlendLetteringIntoArt = Boolean(value);
    else if (key === 'tr.balloonContourFitting') ocrBalloonContourFitting = Boolean(value);
    else if (key === 'tr.hybridInpainting') ocrHybridInpainting = Boolean(value);
    else if (key === 'tr.translationFont') ocrTranslationFont = Number(value);
    else if (key === 'tr.saveTranslationDirectlyInCbz') ocrSaveInCbz = Boolean(value);
    else if (key === 'tr.liveTranslateWholeChapter') ocrLiveWholeChapter = Boolean(value);
  }

  $effect(() => {
    invoke<Record<string, string>>('get_all_app_settings')
      .then((all) => {
        try { if (all['reader.brightness'] !== undefined) brightness = Number(JSON.parse(all['reader.brightness'])); } catch {}
        try { if (all['reader.contrast'] !== undefined) contrast = Number(JSON.parse(all['reader.contrast'])); } catch {}
        try { if (all['reader.grayscale'] !== undefined) grayscale = Boolean(JSON.parse(all['reader.grayscale'])); } catch {}
        try { if (all['reader.invertedColors'] !== undefined) invertedColors = Boolean(JSON.parse(all['reader.invertedColors'])); } catch {}
        try { if (all['reader.theme'] !== undefined) readerBgTheme = String(JSON.parse(all['reader.theme'])); } catch {}
        try { if (all['reader.webtoonSidePadding'] !== undefined) webtoonSidePad = Number(JSON.parse(all['reader.webtoonSidePadding'])); } catch {}
        try { if (all['reader.showPageNumber'] !== undefined) showPageNumberPref = Boolean(JSON.parse(all['reader.showPageNumber'])); } catch {}
        try { if (all['reader.mouseWheelStep'] !== undefined) mouseWheelStep = Math.max(40, Number(JSON.parse(all['reader.mouseWheelStep'])) || 120); } catch {}
        try { if (all['reader.showTranslations'] !== undefined) showTranslationsPref = Boolean(JSON.parse(all['reader.showTranslations'])); } catch {}
        try {
          if (all['reader.imageScaleType'] !== undefined) {
            const st = String(JSON.parse(all['reader.imageScaleType']));
            if (st === 'fit_width') fit = 'width';
            else if (st === 'fit_height') fit = 'height';
            else if (st === 'fit_screen') fit = 'page';
            else if (st === 'original') fit = 'original';
          }
        } catch {}
        const trKeys = [
          'tr.translateToLanguage',
          'tr.translateFromLanguage',
          'tr.forceTranslate',
          'tr.glossaryJson',
          'tr.translationEngine',
          'tr.translationFallbackEngine',
          'tr.translationEngineTemperature',
          'tr.translationEngineMaxOutputTokens',
          'tr.strictOfflineMode',
          'tr.allowPaidKeyFallback',
          'tr.keepStylizedOriginal',
          'tr.fontPerBalloonType',
          'tr.blendLetteringIntoArt',
          'tr.balloonContourFitting',
          'tr.hybridInpainting',
          'tr.translationFont',
          'tr.saveTranslationDirectlyInCbz',
          'tr.liveTranslateWholeChapter',
        ];
        for (const k of trKeys) {
          if (all[k] !== undefined) {
            try { applyTranslationPref(k, JSON.parse(all[k])); } catch {}
          }
        }
      })
      .catch(() => {});
    const onReaderPref = (e: Event) => {
      const { key, value } = (e as CustomEvent).detail || {};
      if (key === 'reader.brightness') brightness = Number(value);
      else if (key === 'reader.contrast') contrast = Number(value);
      else if (key === 'reader.grayscale') grayscale = Boolean(value);
      else if (key === 'reader.invertedColors') invertedColors = Boolean(value);
      else if (key === 'reader.theme') readerBgTheme = String(value);
      else if (key === 'reader.webtoonSidePadding') webtoonSidePad = Number(value);
      else if (key === 'reader.showPageNumber') showPageNumberPref = Boolean(value);
      else if (key === 'reader.mouseWheelStep') mouseWheelStep = Math.max(40, Number(value) || 120);
      else if (key === 'reader.showTranslations') showTranslationsPref = Boolean(value);
    };
    const onTrPref = (e: Event) => {
      const { key, value } = (e as CustomEvent).detail || {};
      if (typeof key === 'string') applyTranslationPref(key, value);
    };
    window.addEventListener('nox-reader-pref-changed', onReaderPref);
    window.addEventListener('nox-translation-pref-changed', onTrPref);
    return () => {
      window.removeEventListener('nox-reader-pref-changed', onReaderPref);
      window.removeEventListener('nox-translation-pref-changed', onTrPref);
    };
  });

  function effectiveFitFor(idx: number): ReaderFitMode {
    if (fit !== 'auto') return fit;
    if (mode === 'webtoon') return 'width';
    const ratio = naturalRatios.get(idx);
    if (ratio && ratio > 2.0) return 'width';
    return 'page';
  }

  function scheduleHudHide() {
    if (hideTimer) clearTimeout(hideTimer);
    if (settingsOpen) return;
    hideTimer = setTimeout(() => {
      hudVisible = false;
    }, 3200);
  }

  function showHud() {
    hudVisible = true;
    scheduleHudHide();
  }

  async function loadPage(idx: number) {
    if (idx < 0 || idx >= pages.length) return;
    if (imgCache.has(idx) || inFlight.has(idx)) return;
    inFlight.add(idx);
    loadingSet.set(idx, true);
    imgErrors.delete(idx);
    try {
      const p = pages[idx];
      let src = p.dataUrl || '';
      if (!src) {
        src = await invoke<string>('resolve_page_url', {
          pkgName,
          sourceId,
          page: { index: idx, url: p.url, imageUrl: p.imageUrl || '' },
        });
      }
      imgCache.set(idx, src);
      // Bound cache to ~40 decoded URLs around current index without cloning the whole map
      if (imgCache.size > 42) {
        const keys = Array.from(imgCache.keys()).sort((a, b) => Math.abs(b - currentIndex) - Math.abs(a - currentIndex));
        for (const k of keys.slice(0, keys.length - 36)) {
          imgCache.delete(k);
        }
      }
    } catch (e) {
      imgErrors.set(idx, toFriendlyError(e));
    } finally {
      inFlight.delete(idx);
      loadingSet.delete(idx);
    }
  }

  // Prefetch window around currentIndex honoring `perf.preloadPages`
  $effect(() => {
    const idx = currentIndex;
    const ahead = Math.max(2, Math.min(12, Number(preloadPages) || (isContinuous ? 4 : 3)));
    loadPage(idx);
    for (let i = 1; i <= ahead; i++) loadPage(idx + i);
    if (mode === 'double_page') loadPage(idx + 1);
    if (idx > 0) loadPage(idx - 1);
    onPageChange?.(idx);
  });

  // Notify mode/fit changes so parent persists per work/category
  function updateMode(next: ReaderMode) {
    mode = next;
    zoom = 1;
    panX = 0;
    panY = 0;
    onModeChange?.(mode, fit, widthPct);
  }
  function updateFit(next: ReaderFitMode) {
    fit = next;
    zoom = 1;
    panX = 0;
    panY = 0;
    onModeChange?.(mode, fit, widthPct);
  }
  function updateWidth(val: number) {
    widthPct = Math.max(35, Math.min(100, val));
    onModeChange?.(mode, fit, widthPct);
  }

  function stepPage(delta: number) {
    const step = mode === 'double_page' ? 2 : 1;
    const next = Math.max(0, Math.min(pages.length - 1, currentIndex + delta * step));
    currentIndex = next;
    panX = 0;
    panY = 0;
    if (isContinuous && scrollEl) {
      const target = scrollEl.querySelector(`[data-page-idx="${next}"]`) as HTMLElement | null;
      target?.scrollIntoView({ behavior: 'smooth', block: 'start' });
    }
  }

  function onWheel(e: WheelEvent) {
    if (e.ctrlKey || e.metaKey) {
      e.preventDefault();
      const factor = e.deltaY < 0 ? 1.12 : 0.89;
      zoom = Math.max(0.5, Math.min(4.0, +(zoom * factor).toFixed(2)));
      if (zoom === 1) { panX = 0; panY = 0; }
      showHud();
    }
  }

  function onPointerDown(e: PointerEvent) {
    clickStartX = e.clientX;
    clickStartY = e.clientY;
    clickStartTime = Date.now();
    if (zoom <= 1 && e.button !== 1) return;
    dragging = true;
    dragStartX = e.clientX - panX;
    dragStartY = e.clientY - panY;
  }
  function onPointerMove(e: PointerEvent) {
    if (!dragging) return;
    panX = e.clientX - dragStartX;
    panY = e.clientY - dragStartY;
  }
  function onPointerUp() { dragging = false; }

  function onStageClick(e: MouseEvent) {
    if (e.button !== 0) return;
    const target = e.target as HTMLElement | null;
    if (target?.closest('button, input, select, textarea, .reader-hud, .reader-panel, .page-placeholder')) {
      return;
    }
    const dx = Math.abs(e.clientX - clickStartX);
    const dy = Math.abs(e.clientY - clickStartY);
    const dt = Date.now() - clickStartTime;
    if (dx > 8 || dy > 8 || dt > 450) return;

    const stage = scrollEl;
    if (!stage) {
      if (hideTimer) clearTimeout(hideTimer);
      hudVisible = !hudVisible;
      return;
    }
    const rect = stage.getBoundingClientRect();
    const relX = (e.clientX - rect.left) / Math.max(1, rect.width);
    if (!isContinuous && relX < 0.28) {
      stepPage(mode === 'rtl' ? 1 : -1);
      return;
    }
    if (!isContinuous && relX > 0.72) {
      stepPage(mode === 'rtl' ? -1 : 1);
      return;
    }
    // Center tap toggles immersive HUD cleanly without auto-locking on mousemove
    if (hideTimer) clearTimeout(hideTimer);
    if (settingsOpen || ocrOpen) {
      settingsOpen = false;
      ocrOpen = false;
      hudVisible = true;
    } else {
      hudVisible = !hudVisible;
    }
  }

  function onKeydown(e: KeyboardEvent) {
    if (e.key === 'Escape') {
      if (settingsOpen) { settingsOpen = false; return; }
      onClose();
    } else if (e.key === 'ArrowRight') {
      stepPage(mode === 'rtl' ? -1 : 1);
    } else if (e.key === 'ArrowLeft') {
      stepPage(mode === 'rtl' ? 1 : -1);
    } else if (e.key === '+' || e.key === '=') {
      zoom = Math.min(4, +(zoom + 0.15).toFixed(2));
    } else if (e.key === '-') {
      zoom = Math.max(0.5, +(zoom - 0.15).toFixed(2));
    } else if (e.key === '0') {
      zoom = 1; panX = 0; panY = 0;
    } else if (e.key.toLowerCase() === 'f') {
      toggleFullscreen();
    } else if (e.key === ' ') {
      e.preventDefault();
      if (hideTimer) clearTimeout(hideTimer);
      hudVisible = !hudVisible;
      return;
    }
    showHud();
  }

  function toggleFullscreen() {
    if (!document.fullscreenElement) {
      document.documentElement.requestFullscreen?.().then(() => (fullscreen = true)).catch(() => {});
    } else {
      document.exitFullscreen?.().then(() => (fullscreen = false)).catch(() => {});
    }
  }

  function onWebtoonScroll() {
    if (!scrollEl || !isContinuous) return;
    const rect = scrollEl.getBoundingClientRect();
    const mid = rect.top + rect.height * 0.35;
    const nodes = scrollEl.querySelectorAll('[data-page-idx]');
    let best = currentIndex;
    for (const el of nodes) {
      const r = el.getBoundingClientRect();
      if (r.top <= mid && r.bottom >= mid) {
        best = Number((el as HTMLElement).dataset.pageIdx || 0);
        break;
      }
    }
    if (best !== currentIndex) currentIndex = best;
  }

  function recordImgLoad(idx: number, e: Event) {
    const img = e.currentTarget as HTMLImageElement;
    if (img.naturalWidth > 0 && img.naturalHeight > 0) {
      const ratio = img.naturalHeight / img.naturalWidth;
      if (naturalRatios.get(idx) !== ratio) {
        naturalRatios.set(idx, ratio);
      }
    }
  }

  const hasTransform = $derived(zoom !== 1 || panX !== 0 || panY !== 0);
  const stackStyle = $derived(
    `width: ${widthPct}%; max-width: ${mode === 'webtoon' ? '1120px' : '100%'};`
      + (hasTransform ? ` transform: scale(${zoom}) translate(${panX / zoom}px, ${panY / zoom}px); transform-origin: top center;` : '')
      + (activeFilter ? ` filter: ${activeFilter};` : '')
  );
  const pagedStyle = $derived(
    (hasTransform ? `transform: scale(${zoom}) translate(${panX / zoom}px, ${panY / zoom}px);` : '')
      + (activeFilter ? ` filter: ${activeFilter};` : '')
  );
  const winStart = $derived(Math.max(0, currentIndex - 6));
  const winEnd = $derived(Math.min(pages.length - 1, currentIndex + 8));
</script>

<svelte:window onkeydown={onKeydown} />

<div
  class="reader-root"
  class:hud-hidden={!hudVisible && !settingsOpen && !ocrOpen}
  onwheel={onWheel}
  role="region"
  aria-label={`Leitor: ${title} - ${chapterName}`}
>
  <!-- Top HUD -->
  <header class="reader-hud top">
    <div class="hud-left">
      <button type="button" class="icon-btn" onclick={onClose} aria-label="Fechar leitor">
        <Icon name="back" size={22} />
      </button>
      <div class="hud-titles">
        <div class="hud-title">{title}</div>
        <div class="hud-sub">{chapterName} · {currentIndex + 1}/{pages.length}</div>
      </div>
    </div>
    <div class="hud-right">
      <button type="button" class="btn btn-tonal btn-sm" onclick={() => { ocrOpen = !ocrOpen; if (ocrOpen) settingsOpen = false; }}>
        <Icon name="translate" size={16} /> OCR &amp; Tradução
      </button>
      <button type="button" class="btn btn-tonal btn-sm" onclick={() => { settingsOpen = !settingsOpen; if (settingsOpen) ocrOpen = false; }}>
        <Icon name="settings" size={16} /> Opções
      </button>
      <button type="button" class="icon-btn" onclick={toggleFullscreen} aria-label="Tela cheia">
        <Icon name="fullscreen" size={20} />
      </button>
    </div>
  </header>

  {#if ocrOpen}
    <aside class="reader-settings" style="width:min(380px,92vw);max-height:76vh;overflow:auto;">
      <div class="rs-section">
        <span class="rs-label">Ultra OCR &amp; Tradução (Local)</span>
        <div style="display:flex;gap:8px;flex-wrap:wrap">
          <NoxSelect
            minWidth="150px"
            ariaLabel="Idioma de destino"
            value={ocrTargetLang}
            options={TARGET_LANGUAGES}
            onchange={(v) => (ocrTargetLang = String(v))}
          />
          <NoxSelect
            minWidth="10.5rem"
            ariaLabel="Provedor de tradução"
            value={ocrProvider}
            options={[
              { value: 'google_free', label: 'Google Free (Ultra)' },
              { value: 'mymemory', label: 'MyMemory' },
              { value: 'openai', label: 'OpenAI' },
              { value: 'openrouter', label: 'OpenRouter' },
              { value: 'groq', label: 'Groq' },
              { value: 'deepseek', label: 'DeepSeek' },
              { value: 'grok', label: 'Grok (xAI)' },
              { value: 'custom', label: 'Custom OpenAI' },
              { value: 'offline', label: 'Apenas OCR local' },
            ]}
            onchange={(v) => (ocrProvider = String(v))}
          />
        </div>
        {#if !showTranslationsPref && Object.keys(translatedPages).length > 0}
          <div style="font-size:11.5px;color:#fbbf24;margin-top:2px">
            Sobreposição de traduções oculta nas configurações do leitor (<code>reader.showTranslations</code>).
          </div>
        {/if}
        {#if ocrStrictOfflineMode}
          <div style="font-size:11.5px;color:#fbbf24;margin-top:2px">
            Modo estritamente offline ativo (tradução externa bloqueada).
          </div>
        {/if}
        <div style="font-size:11px;color:var(--text-dim);margin-top:2px">
          Fonte #{ocrTranslationFont} · Origem: {ocrSourceLang} · Fallback: #{ocrFallbackEngine} · Temp: {ocrTemperature} · Máx. tokens: {ocrMaxOutputTokens}
          {#if ocrForceTranslate} · Forçar ativo{/if}
          {#if ocrAllowPaidKeyFallback} · Fallback pago{/if}
          {#if ocrKeepStylizedOriginal} · Preservar estilizado{/if}
          {#if ocrFontPerBalloonType} · Fonte/balão{/if}
          {#if ocrBlendLetteringIntoArt} · Mesclar arte{/if}
          {#if ocrBalloonContourFitting} · Contorno{/if}
          {#if ocrHybridInpainting} · Inpaint híbrido{/if}
          {#if ocrSaveInCbz} · Salvar CBZ{/if}
          {#if ocrLiveWholeChapter} · Cap. inteiro{/if}
        </div>
        <div style="display:flex;gap:8px;flex-wrap:wrap;margin-top:6px">
          <button type="button" class="btn btn-primary btn-sm" disabled={ocrBusy} onclick={() => runOcrAndTranslateCurrent(false)}>
            {ocrBusy ? 'Processando...' : 'Traduzir página'}
          </button>
          {#if ocrSkippedSameLang}
            <button type="button" class="btn btn-accent btn-sm" disabled={ocrBusy} onclick={() => runOcrAndTranslateCurrent(true)}>
              Forçar tradução
            </button>
          {/if}
          <button type="button" class="btn btn-accent btn-sm" disabled={ocrBusy || ocrRegions.length === 0} onclick={applyRenderedPage}>
            Aplicar balões
          </button>
          <button type="button" class="btn btn-tonal btn-sm" disabled={ocrBusy} onclick={exportCurrentCbz}>
            Exportar CBZ
          </button>
          {#if translatedPages[currentIndex]}
            <button type="button" class="btn btn-ghost btn-sm" onclick={() => {
              const next = { ...translatedPages };
              delete next[currentIndex];
              translatedPages = next;
            }}>
              Ver original
            </button>
          {/if}
        </div>
        {#if ocrMsg}
          <div style="font-size:12px;color:var(--text-muted);margin-top:4px">{ocrMsg}</div>
        {/if}
      </div>
      {#if ocrRegions.length > 0}
        <div class="rs-section">
          <span class="rs-label">Editor manual ({ocrRegions.length} balões)</span>
          <div style="display:flex;flex-direction:column;gap:8px">
            {#each ocrRegions as reg, ri}
              <div style="background:rgba(255,255,255,0.04);border-radius:8px;padding:6px">
                <div style="font-size:11px;color:var(--text-dim);margin-bottom:4px">#{ri + 1} · {reg.sourceText}</div>
                <input class="nox-input" style="padding:5px 8px;font-size:12px;width:100%" bind:value={reg.translatedText} />
              </div>
            {/each}
          </div>
        </div>
      {/if}
    </aside>
  {/if}

  <!-- Settings Popover -->
  {#if settingsOpen}
    <aside class="reader-settings">
      <div class="rs-section">
        <span class="rs-label">Modo de leitura</span>
        <div class="rs-chips">
          {#each [
            ['webtoon', 'Webtoon'],
            ['rtl', 'DIR → ESQ'],
            ['ltr', 'ESQ → DIR'],
            ['vertical_paged', 'Vertical'],
            ['double_page', 'Página dupla'],
          ] as [m, lbl]}
            <button type="button" class="chip" class:active={mode === m} onclick={() => updateMode(m as ReaderMode)}>{lbl}</button>
          {/each}
        </div>
      </div>

      <div class="rs-section">
        <span class="rs-label">Ajuste da imagem</span>
        <div class="rs-chips">
          {#each [
            ['auto', 'Automático'],
            ['width', 'Largura'],
            ['height', 'Altura'],
            ['page', 'Página'],
            ['original', 'Original'],
          ] as [f, lbl]}
            <button type="button" class="chip" class:active={fit === f} onclick={() => updateFit(f as ReaderFitMode)}>{lbl}</button>
          {/each}
        </div>
      </div>

      <div class="rs-section">
        <label class="rs-slider-row">
          <span>Largura de leitura</span>
          <span class="rs-val">{widthPct}%</span>
          <input type="range" min="35" max="100" step="1" value={widthPct} oninput={(e) => updateWidth(Number((e.currentTarget as HTMLInputElement).value))} />
        </label>
        <label class="rs-slider-row">
          <span>Zoom (Ctrl+Scroll)</span>
          <span class="rs-val">{Math.round(zoom * 100)}%</span>
          <input type="range" min="50" max="300" step="5" value={Math.round(zoom * 100)} oninput={(e) => (zoom = Number((e.currentTarget as HTMLInputElement).value) / 100)} />
        </label>
      </div>

      <div class="rs-section">
        <span class="rs-label">Cor e imagem</span>
        <label class="rs-slider-row">
          <span>Brilho</span>
          <span class="rs-val">{brightness}%</span>
          <input type="range" min="40" max="180" step="5" bind:value={brightness} />
        </label>
        <label class="rs-slider-row">
          <span>Contraste</span>
          <span class="rs-val">{contrast}%</span>
          <input type="range" min="50" max="200" step="5" bind:value={contrast} />
        </label>
        <label class="rs-slider-row">
          <span>Saturação</span>
          <span class="rs-val">{saturate}%</span>
          <input type="range" min="0" max="200" step="5" bind:value={saturate} />
        </label>
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => { brightness = 100; contrast = 100; saturate = 100; zoom = 1; panX = 0; panY = 0; }}>
          Restaurar padrões
        </button>
      </div>
    </aside>
  {/if}

  <!-- Stage -->
  <div
    class="reader-stage"
    class:continuous={isContinuous}
    class:double={mode === 'double_page'}
    bind:this={scrollEl}
    onscroll={onWebtoonScroll}
    onpointerdown={onPointerDown}
    onpointermove={onPointerMove}
    onpointerup={onPointerUp}
    onpointercancel={onPointerUp}
    onclick={onStageClick}
    role="presentation"
  >
    {#if isContinuous}
      <div class="webtoon-stack" style={stackStyle}>
        {#each pages as p, idx (idx)}
          {@const pageSrc = showTranslationsPref ? (translatedPages[idx] || imgCache.get(idx)) : imgCache.get(idx)}
          <div class="webtoon-slot" data-page-idx={idx}>
            {#if idx < winStart || idx > winEnd}
              <div style="min-height:900px;width:100%" aria-hidden="true"></div>
            {:else if pageSrc}
              <img
                src={pageSrc}
                alt={`Página ${idx + 1}`}
                class="webtoon-img"
                class:gapless={mode === 'webtoon'}
                decoding="async"
                onload={(e) => recordImgLoad(idx, e)}
              />
            {:else if imgErrors.get(idx)}
              <StatusState mode="error" error={imgErrors.get(idx)!} onRetry={() => loadPage(idx)} onOpenWebView={onOpenWebView} />
            {:else}
              <div class="page-placeholder" onclick={() => loadPage(idx)} role="button" tabindex="0" onkeydown={() => loadPage(idx)}>
                <div class="nox-spinner-sm"></div>
                <span>Carregando página {idx + 1}...</span>
              </div>
            {/if}
          </div>
        {/each}
      </div>
    {:else}
      {@const shown = mode === 'double_page' && currentIndex + 1 < pages.length ? [currentIndex, currentIndex + 1] : [currentIndex]}
      {@const ef = effectiveFitFor(currentIndex)}
      <div class="paged-wrap fit-{ef}" style={pagedStyle}>
        {#each shown as idx (idx)}
          {@const pageSrc = showTranslationsPref ? (translatedPages[idx] || imgCache.get(idx)) : imgCache.get(idx)}
          {#if pageSrc}
            <img
              src={pageSrc}
              alt={`Página ${idx + 1}`}
              class="paged-img fit-{ef}"
              style={ef === 'width' ? `width: ${widthPct}%; max-width: 100%; height: auto;` : ''}
              onload={(e) => recordImgLoad(idx, e)}
              ondblclick={() => { zoom = zoom > 1 ? 1 : 1.75; panX = 0; panY = 0; }}
            />
          {:else if imgErrors.get(idx)}
            <StatusState mode="error" error={imgErrors.get(idx)!} onRetry={() => loadPage(idx)} onOpenWebView={onOpenWebView} />
          {:else}
            <StatusState mode="loading" title={`Carregando página ${idx + 1}...`} />
          {/if}
        {/each}
      </div>
    {/if}
  </div>

  <!-- Bottom HUD -->
  <footer class="reader-hud bottom">
    <button type="button" class="btn btn-tonal btn-sm" disabled={currentIndex === 0} onclick={() => stepPage(-1)}>
      ← Anterior
    </button>
    <input
      type="range"
      class="page-scrubber"
      min="0"
      max={Math.max(0, pages.length - 1)}
      value={currentIndex}
      oninput={(e) => {
        const target = Number((e.currentTarget as HTMLInputElement).value);
        currentIndex = target;
        if (isContinuous && scrollEl) {
          (scrollEl.querySelector(`[data-page-idx="${target}"]`) as HTMLElement | null)?.scrollIntoView({ behavior: 'auto', block: 'start' });
        }
      }}
    />
    <span class="hud-page-counter">{currentIndex + 1} / {pages.length}</span>
    <button type="button" class="btn btn-primary btn-sm" disabled={currentIndex >= pages.length - 1} onclick={() => stepPage(1)}>
      Próxima →
    </button>
  </footer>
</div>

<style>
  .reader-root {
    position: fixed;
    inset: 0;
    z-index: 80;
    background: #000000;
    color: #f5f2ff;
    display: flex;
    flex-direction: column;
  }
  .reader-hud {
    position: fixed;
    left: 0;
    right: 0;
    z-index: 90;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 14px;
    padding: 12px 20px;
    background: rgba(10, 6, 18, 0.96);
    transition: transform 200ms ease, opacity 200ms ease;
  }
  .reader-hud.top { top: 0; border-bottom: 1px solid rgba(139, 116, 184, 0.25); }
  .reader-hud.bottom { bottom: 0; border-top: 1px solid rgba(139, 116, 184, 0.25); }
  .reader-root.hud-hidden .reader-hud.top { transform: translateY(-100%); opacity: 0; pointer-events: none; }
  .reader-root.hud-hidden .reader-hud.bottom { transform: translateY(100%); opacity: 0; pointer-events: none; }

  .hud-left, .hud-right { display: flex; align-items: center; gap: 12px; min-width: 0; }
  .hud-titles { min-width: 0; }
  .hud-title { font-size: 1rem; font-weight: 700; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .hud-sub { font-size: 0.82rem; color: var(--text-dim); }
  .page-scrubber { flex: 1; accent-color: var(--accent); max-width: 640px; }
  .hud-page-counter { font-size: 0.88rem; font-weight: 700; min-width: 62px; text-align: center; }

  .reader-settings {
    position: fixed;
    top: 66px;
    right: 18px;
    z-index: 95;
    width: min(360px, 92vw);
    max-height: calc(100vh - 140px);
    overflow-y: auto;
    background: rgba(18, 11, 32, 0.96);
    border: 1px solid rgba(147, 51, 234, 0.38);
    border-radius: 18px;
    padding: 16px;
    display: flex;
    flex-direction: column;
    gap: 16px;
    box-shadow: 0 20px 50px rgba(0, 0, 0, 0.78);
  }
  .rs-section { display: flex; flex-direction: column; gap: 8px; }
  .rs-label { font-size: 0.82rem; font-weight: 700; color: var(--secondary); text-transform: uppercase; letter-spacing: 0.04em; }
  .rs-chips { display: flex; flex-wrap: wrap; gap: 6px; }
  .rs-slider-row { display: grid; grid-template-columns: 1fr auto; gap: 4px 10px; font-size: 0.86rem; color: var(--text-muted); }
  .rs-slider-row input { grid-column: 1 / -1; width: 100%; accent-color: var(--accent); }
  .rs-val { font-weight: 700; color: var(--accent); }

  .reader-stage {
    flex: 1;
    overflow: auto;
    display: flex;
    align-items: center;
    justify-content: center;
    background: #000000;
  }
  .reader-stage.continuous {
    align-items: flex-start;
    padding: 62px 0 76px;
  }
  .webtoon-stack {
    display: flex;
    flex-direction: column;
    align-items: stretch;
    gap: 0;
    margin: 0 auto;
    min-width: 320px;
  }
  .webtoon-slot {
    width: 100%;
    margin: 0;
    padding: 0;
    line-height: 0;
  }
  .webtoon-img {
    width: 100%;
    height: auto;
    max-height: none !important;
    display: block;
    user-select: none;
    margin: 0 auto;
  }
  .webtoon-img:not(.gapless) {
    margin-bottom: 18px;
  }
  .page-placeholder {
    min-height: 360px;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 10px;
    color: var(--text-dim);
    background: #090610;
    line-height: 1.4;
    font-size: 0.9rem;
  }
  .nox-spinner-sm {
    width: 28px;
    height: 28px;
    border-radius: 50%;
    border: 3px solid rgba(147, 51, 234, 0.25);
    border-top-color: var(--accent);
    animation: rspin 0.8s linear infinite;
  }
  @keyframes rspin { to { transform: rotate(360deg); } }

  .paged-wrap {
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 8px;
    width: 100%;
    min-height: 100%;
    padding: 64px 16px 76px;
  }
  .paged-wrap.fit-width {
    align-items: flex-start;
  }
  .paged-img {
    display: block;
    user-select: none;
    transition: transform 120ms ease;
  }
  .paged-img.fit-page {
    max-width: 100%;
    max-height: calc(100vh - 144px);
    width: auto;
    height: auto;
    object-fit: contain;
  }
  .paged-img.fit-height {
    height: calc(100vh - 144px);
    width: auto;
    max-width: none;
    object-fit: contain;
  }
  .paged-img.fit-width {
    width: 100%;
    height: auto;
    max-height: none;
  }
  .paged-img.fit-original {
    width: auto;
    height: auto;
    max-width: none;
    max-height: none;
  }
</style>
