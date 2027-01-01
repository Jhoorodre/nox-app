<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type { FriendlyError } from '../lib/errors';
  import { downloadStore } from '../lib/downloadStore.svelte';
  import {
    applyAmbientCssVars,
    DEFAULT_NOX_PALETTE,
    normalizeAmbientIntensity,
    normalizeWorkDetailStyle,
    resolveAmbientPalette,
    type CoverPalette,
    type NoxAmbientIntensity,
    type WorkDetailStyle,
  } from '../lib/noxAmbient';
  import { detectDuplicateChapters } from '../lib/smartLibrary';
  import ChapterDownloadButton from './ChapterDownloadButton.svelte';
  import Icon from './Icon.svelte';
  import StatusState from './StatusState.svelte';

  interface Props {
    work: any;
    mediaTab: 'manga' | 'anime' | 'novel';
    sourceId: string;
    sourcePkg: string;
    sourceName: string;
    sourceBaseUrl: string;
    sourceLang?: string;
    coverSrc: string;
    inLibrary: boolean;
    trackerCount?: number;
    hideMissingChapters?: boolean;
    chapters: any[];
    detailsLoading: boolean;
    chaptersError: FriendlyError | null;
    chapterFilter: string;
    chapterSortAsc: boolean;
    lastReadChapterUrl?: string;
    recommendations?: any[];
    relatedWorks?: any[];
    detailStyle?: WorkDetailStyle;
    noxAmbientEnabled?: boolean;
    noxAmbientIntensity?: NoxAmbientIntensity;
    onBack: () => void;
    onToggleLibrary: () => void;
    onEditMetadata?: (patch: { title: string; author: string; category: string }) => Promise<void>;
    onOpenTracker: () => void;
    onOpenWebView: () => void;
    onOpenWebViewExternal: () => void;
    onOpenChapter: (ch: any) => void;
    onDownloadChapter: (ch: any) => void;
    onBatchTranslateChapters?: (chs: any[]) => void;
    onDeleteDownloadsBatch?: (chs: any[]) => Promise<void>;
    batchTranslateStatus?: { running: boolean; done: number; total: number; current: string } | null;
    onCancelBatchTranslate?: () => void;
    onUploadTelegramCloud?: (ch: any) => void;
    onRefresh: () => void;
    onFilterChange: (v: string) => void;
    onToggleSort: () => void;
    onSelectRecommendation?: (item: any) => void;
    onNotify: (msg: string, kind?: 'ok' | 'err' | 'info') => void;
  }

  let {
    work,
    mediaTab,
    sourceId,
    sourcePkg,
    sourceName,
    sourceBaseUrl,
    sourceLang = '',
    coverSrc,
    inLibrary,
    trackerCount = 0,
    hideMissingChapters = false,
    chapters,
    detailsLoading,
    chaptersError,
    chapterFilter,
    chapterSortAsc,
    lastReadChapterUrl = '',
    recommendations = [],
    relatedWorks = [],
    detailStyle = 'cinematic',
    noxAmbientEnabled = true,
    noxAmbientIntensity = 'medium',
    onBack,
    onToggleLibrary,
    onEditMetadata,
    onOpenTracker,
    onOpenWebView,
    onOpenWebViewExternal,
    onOpenChapter,
    onDownloadChapter,
    onBatchTranslateChapters,
    onDeleteDownloadsBatch,
    batchTranslateStatus = null,
    onCancelBatchTranslate,
    onUploadTelegramCloud,
    onRefresh,
    onFilterChange,
    onToggleSort,
    onSelectRecommendation,
    onNotify,
  }: Props = $props();

  let synopsisExpanded = $state(false);
  let coverLightboxOpen = $state(false);
  let customIntervalDays = $state<number | null>(null);
  let showIntervalDialog = $state(false);
  let showEditMetaDialog = $state(false);
  let editMetaTitle = $state('');
  let editMetaAuthor = $state('');
  let editMetaCategory = $state('Default');
  let editMetaBusy = $state(false);
  function openEditMetaDialog() {
    editMetaTitle = String(work?.title || '');
    editMetaAuthor = String(work?.author || '');
    editMetaCategory = String(work?.category || 'Default');
    showEditMetaDialog = true;
  }
  async function saveEditMeta() {
    if (!onEditMetadata || !editMetaTitle.trim()) return;
    editMetaBusy = true;
    try {
      await onEditMetadata({
        title: editMetaTitle.trim(),
        author: editMetaAuthor.trim(),
        category: editMetaCategory.trim() || 'Default',
      });
      showEditMetaDialog = false;
    } finally {
      editMetaBusy = false;
    }
  }
  let visibleChCount = $state(80);
  let coverBroken = $state(false);
  let coverFallbackFull = $state('');
  let localDetailStyle = $state<WorkDetailStyle | null>(null);
  let hideDuplicateChapters = $state(false);
  let heroEl = $state<HTMLDivElement | null>(null);
  const activeDetailStyle = $derived<WorkDetailStyle>(localDetailStyle ?? normalizeWorkDetailStyle(detailStyle));
  const bannerUrl = $derived(String(work?.bannerUrl || work?.backdropUrl || '').trim());
  const readCountDisplay = $derived(chapters.reduce((acc, c) => acc + (isChapterRead(c) ? 1 : 0), 0));
  const progressPct = $derived(chapters.length > 0 ? Math.min(100, Math.round((readCountDisplay / chapters.length) * 100)) : 0);
  const duplicateChapterKeys = $derived(detectDuplicateChapters(chapters));
  const hasDuplicateChapters = $derived(duplicateChapterKeys.size > 0);
  function cycleDetailStyle() {
    const order: WorkDetailStyle[] = ['nox', 'cinematic', 'centered', 'compact'];
    const next = order[(order.indexOf(activeDetailStyle) + 1) % order.length];
    localDetailStyle = next;
    invoke('set_app_setting', { key: 'ui.workDetailStyle', valueJson: JSON.stringify(next) }).catch(() => {});
    window.dispatchEvent(new CustomEvent('nox-appearance-pref-changed', { detail: { key: 'ui.workDetailStyle', value: next } }));
  }
  const styleLabel = $derived(
    activeDetailStyle === 'nox' ? 'Nox Original' : activeDetailStyle === 'cinematic' ? 'Cinematográfico' : activeDetailStyle === 'centered' ? 'Centralizado' : 'Compacto'
  );
  $effect(() => {
    const el = heroEl;
    const url = effectiveCoverSrc;
    const enabled = noxAmbientEnabled;
    const intensity = normalizeAmbientIntensity(noxAmbientIntensity);
    if (!el) return;
    let cancelled = false;
    if (!enabled) {
      applyAmbientCssVars(el, DEFAULT_NOX_PALETTE, false, intensity);
      return;
    }
    const lite = typeof document !== 'undefined' && document.documentElement.dataset.noxPerfLite === 'true';
    applyAmbientCssVars(el, DEFAULT_NOX_PALETTE, true, intensity, lite);
    resolveAmbientPalette(url).then((pal) => {
      if (cancelled) return;
      const isLite = typeof document !== 'undefined' && document.documentElement.dataset.noxPerfLite === 'true';
      applyAmbientCssVars(el, pal, true, intensity, isLite);
    });
    return () => { cancelled = true; };
  });
  let selectMode = $state(false);
  let selectedUrls = $state<Record<string, boolean>>({});
  let translatedInfo = $state<Record<string, { bytes: number; filesCount: number }>>({});
  let confirmDeleteTrOpen = $state(false);
  let deleteTrBusy = $state(false);
  let confirmDeleteDlOpen = $state(false);
  let deleteDlBusy = $state(false);
  const selectedChapters = $derived(chapters.filter((c) => selectedUrls[c.url]));
  const selectedTranslatedChapters = $derived(selectedChapters.filter((c) => Boolean(translatedInfo[c.name])));
  const selectedDownloadedChapters = $derived(
    selectedChapters.filter((c) => downloadStore.getForItem(mediaTab, sourceId, work?.title || '', c.name || '', c.url)?.status === 'done')
  );
  const selectedTranslatedBytes = $derived(
    selectedTranslatedChapters.reduce((acc, c) => acc + (translatedInfo[c.name]?.bytes || 0), 0)
  );
  async function confirmDeleteDownloads() {
    const targets = selectedDownloadedChapters;
    if (targets.length === 0) return;
    deleteDlBusy = true;
    try {
      if (onDeleteDownloadsBatch) {
        await onDeleteDownloadsBatch(targets);
      } else {
        await invoke('delete_chapter_downloads_batch', {
          mediaType: mediaTab,
          sourceName,
          workTitle: work?.title || '',
          chapters: targets.map((c) => String(c.name || '')).filter(Boolean),
        });
        downloadStore.markDeletedFromDisk(
          mediaTab,
          work?.title || '',
          targets.map((c) => String(c.name || '')),
          targets.map((c) => String(c.url || ''))
        );
      }
      confirmDeleteDlOpen = false;
      clearSelection();
      onNotify(`${targets.length} download(s) excluído(s).`, 'ok');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro excluindo downloads.', 'err');
    } finally {
      deleteDlBusy = false;
    }
  }
  function refreshTranslatedList() {
    if (!work?.title || mediaTab === 'anime' || chapters.length === 0) {
      translatedInfo = {};
      return;
    }
    invoke<Array<{ chapter: string; bytes: number; filesCount: number }>>('list_work_translated_chapters', {
      workTitle: work.title,
      chapters: chapters.map((c) => String(c.name || '')).filter(Boolean),
    })
      .then((rows) => {
        const next: Record<string, { bytes: number; filesCount: number }> = {};
        for (const r of rows || []) {
          next[r.chapter] = { bytes: Number(r.bytes || 0), filesCount: Number(r.filesCount || 0) };
        }
        translatedInfo = next;
      })
      .catch(() => {});
  }
  $effect(() => {
    void work?.title;
    void chapters.length;
    refreshTranslatedList();
  });
  function toggleSelectedUrl(url: string) {
    selectedUrls = { ...selectedUrls, [url]: !selectedUrls[url] };
  }
  function selectAllVisible() {
    const next: Record<string, boolean> = {};
    for (const c of filteredChapters) next[c.url] = true;
    selectedUrls = next;
  }
  function selectOnlyTranslated() {
    const next: Record<string, boolean> = {};
    for (const c of chapters) {
      if (translatedInfo[c.name]) next[c.url] = true;
    }
    selectedUrls = next;
  }
  function clearSelection() {
    selectedUrls = {};
    selectMode = false;
  }
  async function confirmDeleteTranslationsBatch() {
    const targets = selectedTranslatedChapters.map((c) => String(c.name || '')).filter(Boolean);
    if (targets.length === 0 || !work?.title) return;
    deleteTrBusy = true;
    try {
      const res = await invoke<{ deletedCount: number; freedBytes: number; failedItems: string[] }>('delete_translations_batch', {
        workTitle: work.title,
        chapters: targets,
        clearTranslationCache: false,
      });
      const mb = (Number(res.freedBytes || 0) / (1024 * 1024)).toFixed(2);
      if (Array.isArray(res.failedItems) && res.failedItems.length > 0) {
        onNotify(`${res.deletedCount} removida(s), ${res.failedItems.length} falha(s): ${res.failedItems.slice(0, 2).join(', ')}`, 'err');
      } else {
        onNotify(`${res.deletedCount} tradução(ões) removida(s) (~${mb} MB liberados). Originais preservados.`, 'ok');
      }
      confirmDeleteTrOpen = false;
      clearSelection();
      refreshTranslatedList();
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro excluindo traduções.', 'err');
    } finally {
      deleteTrBusy = false;
    }
  }
  let shellEl: HTMLDivElement | undefined = $state();
  let pullPx = $state(0);
  let pullActive = false;
  let pullStartY = 0;
  let wheelUpAccum = 0;
  let wheelResetTimer: number | undefined;

  // Library chapter preferences (global defaults + per-work quick overrides)
  type ChReadFilter = 'all' | 'unread' | 'read';
  type ChDlFilter = 'all' | 'downloaded' | 'not_downloaded';
  type ChBmFilter = 'all' | 'bookmarked' | 'not_bookmarked';
  type ChSortMode = 'source' | 'number' | 'upload_date' | 'alphabetical';
  type ChDisplayMode = 'name' | 'number';
  type ChQuickAction = 'toggle_read' | 'toggle_bookmark' | 'download' | 'disabled';

  function normQuickAction(raw: unknown, fallback: ChQuickAction): ChQuickAction {
    const s = String(raw ?? '').trim().toLowerCase();
    if (s === 'toggle_read' || s === 'toggleread') return 'toggle_read';
    if (s === 'toggle_bookmark' || s === 'togglebookmark') return 'toggle_bookmark';
    if (s === 'download') return 'download';
    if (s === 'disabled' || s === 'none') return 'disabled';
    return fallback;
  }

  let prefFilterRead = $state<ChReadFilter>('all');
  let prefFilterDl = $state<ChDlFilter>('all');
  let prefFilterBm = $state<ChBmFilter>('all');
  let prefFilterTr = $state<'all' | 'translated' | 'not_translated'>('all');
  let prefFilterScanlator = $state<string>('all');
  let prefSortMode = $state<ChSortMode>('source');
  let prefDisplayMode = $state<ChDisplayMode>('name');
  let prefSortAscLoaded = $state(false);
  let prefSortAsc = $state(false);
  let localSortOverride = $state<boolean | null>(null);
  let chapterFilterModalOpen = $state(false);
  let chapterFilterTab = $state<'filter' | 'sort' | 'display'>('filter');
  let swipeStartAction = $state<ChQuickAction>('toggle_read');
  let swipeEndAction = $state<ChQuickAction>('toggle_bookmark');

  const availableScanlators = $derived(
    Array.from(
      new Set(
        chapters
          .map((c) => String(c?.scanlator || '').trim())
          .filter(Boolean)
      )
    ).sort((a, b) => a.localeCompare(b))
  );

  const activeChapterFilterCount = $derived(
    (prefFilterRead !== 'all' ? 1 : 0) +
    (prefFilterDl !== 'all' ? 1 : 0) +
    (prefFilterBm !== 'all' ? 1 : 0) +
    (prefFilterTr !== 'all' ? 1 : 0) +
    (prefFilterScanlator !== 'all' ? 1 : 0) +
    (prefSortMode !== 'source' ? 1 : 0) +
    (prefDisplayMode !== 'name' ? 1 : 0)
  );

  function saveChapterSetting(key: string, val: any) {
    invoke('set_app_setting', { key, valueJson: JSON.stringify(val) }).catch(() => {});
  }

  function resetChapterFilters() {
    prefFilterRead = 'all';
    prefFilterDl = 'all';
    prefFilterBm = 'all';
    prefFilterTr = 'all';
    prefFilterScanlator = 'all';
    prefSortMode = 'source';
    prefDisplayMode = 'name';
    prefSortAsc = false;
    localSortOverride = null;
    saveChapterSetting('library.defaultChapterFilterRead', 'all');
    saveChapterSetting('library.defaultChapterFilterDownloaded', 'all');
    saveChapterSetting('library.defaultChapterFilterBookmarked', 'all');
    saveChapterSetting('library.defaultChapterSortMode', 'source');
    saveChapterSetting('library.defaultChapterDisplayMode', 'name');
    saveChapterSetting('library.defaultChapterSortAsc', false);
  }

  let readMap = $state<Record<string, boolean>>({});
  let progressMeta = $state<Record<string, any>>({});
  let bookmarkSet = $state<string[]>([]);

  const bookmarkSettingKey = $derived(
    sourcePkg && work?.url ? `chapter.bookmarks.${sourcePkg}|${work.url}` : ''
  );

  function applyLibPrefKey(key: string, val: any) {
    if (key === 'library.defaultChapterFilterRead' && (val === 'all' || val === 'unread' || val === 'read')) {
      prefFilterRead = val;
    } else if (key === 'library.defaultChapterFilterDownloaded' && (val === 'all' || val === 'downloaded' || val === 'not_downloaded')) {
      prefFilterDl = val;
    } else if (key === 'library.defaultChapterFilterBookmarked' && (val === 'all' || val === 'bookmarked' || val === 'not_bookmarked')) {
      prefFilterBm = val;
    } else if (key === 'library.defaultChapterSortMode' && (val === 'source' || val === 'number' || val === 'upload_date' || val === 'alphabetical')) {
      prefSortMode = val;
    } else if (key === 'library.defaultChapterDisplayMode' && (val === 'name' || val === 'number')) {
      prefDisplayMode = val;
    } else if (key === 'library.defaultChapterSortAsc' && typeof val === 'boolean') {
      prefSortAsc = val;
      prefSortAscLoaded = true;
      localSortOverride = null;
    } else if (key === 'library.swipeStartAction') {
      swipeStartAction = normQuickAction(val, 'toggle_read');
    } else if (key === 'library.swipeEndAction') {
      swipeEndAction = normQuickAction(val, 'toggle_bookmark');
    }
  }

  $effect(() => {
    invoke<Record<string, string>>('get_all_app_settings')
      .then((all) => {
        for (const k of [
          'library.defaultChapterFilterRead',
          'library.defaultChapterFilterDownloaded',
          'library.defaultChapterFilterBookmarked',
          'library.defaultChapterSortMode',
          'library.defaultChapterDisplayMode',
          'library.defaultChapterSortAsc',
          'library.swipeStartAction',
          'library.swipeEndAction',
        ]) {
          if (all[k] !== undefined) {
            try { applyLibPrefKey(k, JSON.parse(all[k])); } catch {}
          }
        }
      })
      .catch(() => {});

    const onLibPref = (e: Event) => {
      const { key, value } = (e as CustomEvent).detail || {};
      if (key) applyLibPrefKey(key, value);
    };
    window.addEventListener('nox-library-pref-changed', onLibPref);
    return () => window.removeEventListener('nox-library-pref-changed', onLibPref);
  });

  $effect(() => {
    const pkg = sourcePkg;
    const mUrl = work?.url || '';
    const ct = mediaTab;
    if (!pkg || !mUrl) {
      readMap = {};
      progressMeta = {};
      bookmarkSet = [];
      return;
    }
    invoke<any[]>('list_chapter_progress', { contentType: ct, sourcePkg: pkg, mangaUrl: mUrl })
      .then((rows) => {
        const nextRead: Record<string, boolean> = {};
        const nextMeta: Record<string, any> = {};
        for (const r of rows || []) {
          if (r?.chapterUrl) {
            nextRead[r.chapterUrl] = Boolean(r.completed);
            nextMeta[r.chapterUrl] = r;
          }
        }
        readMap = nextRead;
        progressMeta = nextMeta;
      })
      .catch(() => {});

    invoke<string | null>('get_app_setting', { key: `chapter.bookmarks.${pkg}|${mUrl}` })
      .then((raw) => {
        if (!raw) { bookmarkSet = []; return; }
        try {
          const parsed = JSON.parse(raw);
          bookmarkSet = Array.isArray(parsed) ? parsed.map(String) : [];
        } catch {
          bookmarkSet = [];
        }
      })
      .catch(() => { bookmarkSet = []; });
  });

  const effectiveSortAsc = $derived(localSortOverride ?? (prefSortAscLoaded ? prefSortAsc : chapterSortAsc));

  const quickActions = $derived.by(() => {
    const raw = [swipeStartAction, swipeEndAction].filter((a) => a !== 'disabled');
    return Array.from(new Set(raw));
  });

  function isChapterDownloaded(ch: any): boolean {
    return Boolean(ch?.downloaded || ch?.isDownloaded || ch?.localPath);
  }

  function isChapterRead(ch: any): boolean {
    return Boolean(readMap[ch?.url] ?? ch?.read);
  }

  function isChapterBookmarked(ch: any): boolean {
    return bookmarkSet.includes(String(ch?.url || '')) || Boolean(ch?.bookmark);
  }

  function formatChapterTitle(ch: any): string {
    if (prefDisplayMode === 'number') {
      const num = Number(ch?.chapterNumber);
      if (Number.isFinite(num) && num >= 0) {
        return `${mediaTab === 'anime' ? 'Episódio' : 'Capítulo'} ${num}`;
      }
    }
    return ch?.name || 'Sem título';
  }

  async function toggleChapterRead(ch: any) {
    const url = String(ch?.url || '');
    if (!url || !sourcePkg || !work?.url) return;
    const nextVal = !isChapterRead(ch);
    readMap = { ...readMap, [url]: nextVal };
    const existing = progressMeta[url];
    const progress = {
      contentType: mediaTab,
      sourcePkg,
      mangaUrl: work.url,
      chapterUrl: url,
      chapterName: String(ch?.name || ''),
      pageIndex: Number(existing?.pageIndex ?? 0),
      positionSec: Number(existing?.positionSec ?? 0),
      durationSec: Number(existing?.durationSec ?? 0),
      completed: nextVal,
      readAt: new Date().toISOString(),
    };
    try {
      await invoke('upsert_chapter_progress', { progress });
      progressMeta = { ...progressMeta, [url]: progress };
      onNotify(nextVal ? 'Marcado como lido.' : 'Marcado como não lido.', 'ok');
    } catch (e) {
      readMap = { ...readMap, [url]: !nextVal };
      onNotify(typeof e === 'string' ? e : 'Erro ao atualizar leitura.', 'err');
    }
  }

  async function toggleChapterBookmark(ch: any) {
    const url = String(ch?.url || '');
    if (!url || !bookmarkSettingKey) return;
    const prev = bookmarkSet;
    const next = prev.includes(url) ? prev.filter((x) => x !== url) : [...prev, url];
    bookmarkSet = next;
    try {
      await invoke('set_app_setting', { key: bookmarkSettingKey, valueJson: JSON.stringify(next) });
      onNotify(next.includes(url) ? 'Capítulo favoritado.' : 'Favorito removido.', 'ok');
    } catch (e) {
      bookmarkSet = prev;
      onNotify(typeof e === 'string' ? e : 'Erro ao atualizar favorito.', 'err');
    }
  }

  function toFullCoverUrl(url: string): string {
    if (!url) return '';
    return url
      .replace('noxthumb://localhost/', 'noxcover://localhost/')
      .replace('noxthumb.localhost/', 'noxcover.localhost/')
      .replace(/^noxthumb:\/\//i, 'noxcover://');
  }

  $effect(() => {
    void coverSrc;
    coverBroken = false;
    coverFallbackFull = '';
  });
  const effectiveCoverSrc = $derived(coverFallbackFull || toFullCoverUrl(coverSrc));

  function triggerPullRefresh() {
    if (detailsLoading) return;
    pullPx = 0;
    wheelUpAccum = 0;
    onRefresh();
  }

  $effect(() => {
    const el = shellEl;
    if (!el) return;
    const scroller = el.closest('.content-scroll') as HTMLElement | null;
    if (!scroller) return;
    const PULL_THRESHOLD = 72;
    const WHEEL_THRESHOLD = 220;

    const isInteractive = (target: EventTarget | null) =>
      Boolean((target as HTMLElement | null)?.closest('button, input, select, textarea, a'));

    const onPointerDown = (e: PointerEvent) => {
      if (e.button !== 0 || isInteractive(e.target) || scroller.scrollTop > 0) return;
      pullActive = true;
      pullStartY = e.clientY;
    };
    const onPointerMove = (e: PointerEvent) => {
      if (!pullActive) return;
      if (scroller.scrollTop > 0) { pullActive = false; pullPx = 0; return; }
      const dy = e.clientY - pullStartY;
      if (dy > 0) pullPx = Math.min(96, dy * 0.65);
      else pullPx = 0;
    };
    const onPointerEnd = () => {
      if (!pullActive) return;
      pullActive = false;
      if (pullPx >= PULL_THRESHOLD) triggerPullRefresh();
      else pullPx = 0;
    };
    const onTouchStart = (e: TouchEvent) => {
      if (e.touches.length !== 1 || isInteractive(e.target) || scroller.scrollTop > 0) return;
      pullActive = true;
      pullStartY = e.touches[0].clientY;
    };
    const onTouchMove = (e: TouchEvent) => {
      if (!pullActive || e.touches.length !== 1) return;
      if (scroller.scrollTop > 0) { pullActive = false; pullPx = 0; return; }
      const dy = e.touches[0].clientY - pullStartY;
      if (dy > 0) pullPx = Math.min(96, dy * 0.65);
      else pullPx = 0;
    };
    const onWheel = (e: WheelEvent) => {
      if (scroller.scrollTop > 0 || e.deltaY >= 0) {
        wheelUpAccum = 0;
        if (pullPx > 0 && !pullActive) pullPx = 0;
        return;
      }
      wheelUpAccum += -e.deltaY;
      pullPx = Math.min(96, wheelUpAccum * 0.35);
      if (wheelResetTimer) clearTimeout(wheelResetTimer);
      if (wheelUpAccum >= WHEEL_THRESHOLD) {
        triggerPullRefresh();
        return;
      }
      wheelResetTimer = window.setTimeout(() => {
        wheelUpAccum = 0;
        if (!pullActive) pullPx = 0;
      }, 280);
    };

    el.addEventListener('pointerdown', onPointerDown, { passive: true });
    window.addEventListener('pointermove', onPointerMove, { passive: true });
    window.addEventListener('pointerup', onPointerEnd, { passive: true });
    window.addEventListener('pointercancel', onPointerEnd, { passive: true });
    el.addEventListener('touchstart', onTouchStart, { passive: true });
    el.addEventListener('touchmove', onTouchMove, { passive: true });
    el.addEventListener('touchend', onPointerEnd, { passive: true });
    el.addEventListener('wheel', onWheel, { passive: true });
    return () => {
      if (wheelResetTimer) clearTimeout(wheelResetTimer);
      el.removeEventListener('pointerdown', onPointerDown);
      window.removeEventListener('pointermove', onPointerMove);
      window.removeEventListener('pointerup', onPointerEnd);
      window.removeEventListener('pointercancel', onPointerEnd);
      el.removeEventListener('touchstart', onTouchStart);
      el.removeEventListener('touchmove', onTouchMove);
      el.removeEventListener('touchend', onPointerEnd);
      el.removeEventListener('wheel', onWheel);
    };
  });

  const statusLabel = $derived(
    work?.status === 1 ? 'Em andamento'
      : work?.status === 2 ? 'Concluído'
      : work?.status === 3 ? 'Licenciado'
      : work?.status === 4 ? 'Encerrado'
      : work?.status === 5 ? 'Cancelado'
      : work?.status === 6 ? 'Hiato'
      : 'Desconhecido'
  );

  // Exact Android FetchInterval.kt median calculation!
  const fetchIntervalLabel = $derived.by(() => {
    if (customIntervalDays !== null && customIntervalDays > 0) {
      return `${customIntervalDays} dias`;
    }
    const dated = chapters
      .map((c) => Number(c.dateUpload || 0))
      .filter((d) => d > 0)
      .map((d) => Math.floor(d / 86_400_000));
    const uniqueDays = Array.from(new Set(dated)).sort((a, b) => b - a);
    const windowSize = chapters.length <= 8 ? 3 : 10;
    const sample = uniqueDays.slice(0, windowSize);
    if (sample.length < 3) return 'N/A';
    const gaps: number[] = [];
    for (let i = 0; i < sample.length - 1; i++) {
      gaps.push(Math.max(1, sample[i] - sample[i + 1]));
    }
    gaps.sort((a, b) => a - b);
    const median = Math.min(28, Math.max(1, gaps[Math.floor((gaps.length - 1) / 2)]));
    return median === 1 ? '1 dia' : `${median} dias`;
  });

  const filteredChapters = $derived.by(() => {
    const q = chapterFilter.trim().toLowerCase();
    const list = chapters.filter((c) => {
      if (q && !String(c.name || '').toLowerCase().includes(q)) return false;
      if (prefFilterRead === 'read' && !isChapterRead(c)) return false;
      if (prefFilterRead === 'unread' && isChapterRead(c)) return false;
      if (prefFilterDl === 'downloaded' && !isChapterDownloaded(c)) return false;
      if (prefFilterDl === 'not_downloaded' && isChapterDownloaded(c)) return false;
      if (prefFilterBm === 'bookmarked' && !isChapterBookmarked(c)) return false;
      if (prefFilterBm === 'not_bookmarked' && isChapterBookmarked(c)) return false;
      if (prefFilterTr === 'translated' && !translatedInfo[String(c?.name || '')]) return false;
      if (prefFilterTr === 'not_translated' && translatedInfo[String(c?.name || '')]) return false;
      if (prefFilterScanlator !== 'all' && String(c?.scanlator || '').trim() !== prefFilterScanlator) return false;
      if (hideDuplicateChapters && duplicateChapterKeys.has(String(c?.url || c?.name))) return false;
      return true;
    });

    if (prefSortMode === 'number') {
      const sorted = [...list].sort((a, b) => {
        const na = Number(a?.chapterNumber ?? -1);
        const nb = Number(b?.chapterNumber ?? -1);
        return nb - na;
      });
      return effectiveSortAsc ? sorted.reverse() : sorted;
    }
    if (prefSortMode === 'upload_date') {
      const sorted = [...list].sort((a, b) => Number(b?.dateUpload ?? 0) - Number(a?.dateUpload ?? 0));
      return effectiveSortAsc ? sorted.reverse() : sorted;
    }
    if (prefSortMode === 'alphabetical') {
      const sorted = [...list].sort((a, b) =>
        String(a?.name || '').localeCompare(String(b?.name || ''), undefined, { numeric: true, sensitivity: 'base' })
      );
      return effectiveSortAsc ? sorted : sorted.reverse();
    }
    return effectiveSortAsc ? [...list].reverse() : list;
  });

  // MissingChapters.kt gap computation
  function missingGapAfter(idx: number): number {
    if (hideMissingChapters || effectiveSortAsc || prefSortMode === 'upload_date' || idx >= filteredChapters.length - 1) return 0;
    const cur = Number(filteredChapters[idx]?.chapterNumber ?? -1);
    const nxt = Number(filteredChapters[idx + 1]?.chapterNumber ?? -1);
    if (cur < 0 || nxt < 0) return 0;
    const diff = Math.floor(cur) - Math.floor(nxt) - 1;
    return diff > 0 && diff < 500 ? diff : 0;
  }

  const displaySourceName = $derived.by(() => {
    const sn = (sourceName || '').trim();
    if (!sn) return '';
    return /^Fonte\s*-?\d+$/.test(sn) || /^-?\d{6,}$/.test(sn) ? 'Fonte externa' : sourceName;
  });
  const missingTotal = $derived.by(() => {
    if (hideMissingChapters || chapters.length < 2) return 0;
    const nums = chapters.map((c) => Number(c.chapterNumber ?? -1)).filter((n) => n >= 0).sort((a, b) => b - a);
    let m = 0;
    for (let i = 0; i < nums.length - 1; i++) {
      const d = Math.floor(nums[i]) - Math.floor(nums[i + 1]) - 1;
      if (d > 0 && d < 500) m += d;
    }
    return m;
  });

  const nextToRead = $derived.by(() => {
    if (chapters.length === 0) return null;
    if (lastReadChapterUrl) {
      const found = chapters.find((c) => c.url === lastReadChapterUrl);
      if (found) return found;
    }
    return chapters[chapters.length - 1];
  });
</script>

<div class="wd-shell" bind:this={shellEl}>
  {#if pullPx > 12}
    <div class="ptr-pill" style={`opacity:${Math.min(1, pullPx / 64)}`}>
      <span class="ptr-spin" class:ready={pullPx >= 72}></span>
      <span>{pullPx >= 72 ? 'Solte para atualizar' : 'Puxe para atualizar'}</span>
    </div>
  {/if}
  <div class="wd-topbar">
    <div style="display:flex;gap:6px;align-items:center">
      <button class="btn btn-ghost btn-sm" onclick={onRefresh} disabled={detailsLoading} aria-label="Atualizar obra">
        <Icon name="refresh" size={16} /> <span>Atualizar</span>
      </button>
    </div>
  </div>

  <!-- Selectable Work Detail Hero: Nox Original (default) / Cinematográfico / Centralizado / Compacto + Nox Ambient -->
  <div
    class="wd-hero"
    class:style-nox={activeDetailStyle === 'nox'}
    class:style-cinematic={activeDetailStyle === 'cinematic'}
    class:style-centered={activeDetailStyle === 'centered'}
    class:style-compact={activeDetailStyle === 'compact'}
    data-testid="wd-hero"
    data-detail-style={activeDetailStyle}
    bind:this={heroEl}
  >
    {#if activeDetailStyle === 'cinematic'}
      <div class="wd-cine-banner" class:has-img={Boolean(bannerUrl)}>
        {#if bannerUrl}
          <img src={bannerUrl} alt="" class="wd-cine-banner-img" decoding="async" />
        {/if}
        <div class="wd-cine-gradient"></div>
      </div>
    {:else if noxAmbientEnabled}
      <div class="wd-ambient-glow"></div>
    {/if}
    <div class="wd-hero-inner">
      <button type="button" class="wd-cover-frame wd-cover-zoom-btn" onclick={() => { if (effectiveCoverSrc && !coverBroken) coverLightboxOpen = true; }} title="Ampliar capa" aria-label="Ampliar capa">
        {#if effectiveCoverSrc && !coverBroken}
          <img
            src={effectiveCoverSrc}
            alt={work.title}
            decoding="async"
            onerror={() => {
              if (!coverFallbackFull && effectiveCoverSrc.includes('noxthumb')) {
                coverFallbackFull = effectiveCoverSrc.replace('noxthumb', 'noxcover');
              } else {
                coverBroken = true;
              }
            }}
          />
        {:else}
          <div class="wd-cover-fallback">{(work.title || '?').slice(0, 1)}</div>
        {/if}
      </button>
      <div class="wd-info">
        <h1 class="wd-title">{work.title}</h1>
        <div class="wd-byline">
          {#if work.author}<span>{work.author}</span>{/if}
          {#if work.artist && work.artist !== work.author}<span>• {work.artist}</span>{/if}
        </div>
        <div class="wd-pills">
          <span class="wd-pill status">{statusLabel}</span>
          {#if sourceName}
            <span class="wd-pill source">{displaySourceName}</span>
          {/if}
          {#if sourceLang}<span class="wd-pill lang">{sourceLang.toUpperCase()}</span>{/if}
          {#if missingTotal > 0}
            <span class="wd-pill warn">{missingTotal} ausente(s)</span>
          {/if}
        </div>

        {#if nextToRead || chapters.length > 0}
          <div class="wd-primary-cta-row">
            {#if nextToRead}
              <button type="button" class="btn btn-accent" data-testid="wd-primary-start-btn" onclick={() => onOpenChapter(nextToRead)}>
                <Icon name="play" size={16} /> <span>{lastReadChapterUrl ? 'Continuar' : 'Iniciar'}</span>
              </button>
            {/if}
            {#if chapters.length > 0}
              <div class="wd-progress-wrap" aria-label={`Progresso ${progressPct}%`}>
                <div class="wd-progress-track">
                  <div class="wd-progress-fill" style={`width:${progressPct}%`}></div>
                </div>
                <span class="wd-progress-text">{readCountDisplay}/{chapters.length} ({progressPct}%)</span>
              </div>
            {/if}
          </div>
        {/if}

        <!-- ADENDO 02: Nox Action Pill Dock (preserving exact 4 actions & test IDs) -->
        <div class="wd-action-row" role="group" aria-label="Ações da obra">
          <button
            class="wd-action-btn"
            class:active={inLibrary}
            data-testid="wd-library-btn"
            aria-pressed={inLibrary}
            onclick={onToggleLibrary}
          >
            <span class="wd-act-icon"><Icon name={inLibrary ? 'heart' : 'heartOutline'} size={17} /></span>
            <span>{inLibrary ? 'Na biblioteca' : 'Adicionar'}</span>
          </button>
          <button
            class="wd-action-btn"
            class:active={customIntervalDays !== null}
            data-testid="wd-interval-btn"
            aria-pressed={customIntervalDays !== null}
            onclick={() => (showIntervalDialog = true)}
            title="Intervalo médio de atualização"
          >
            <span class="wd-act-icon"><Icon name="clock" size={17} /></span>
            <span>{fetchIntervalLabel}</span>
          </button>
          <button
            class="wd-action-btn"
            class:active={trackerCount > 0}
            data-testid="wd-tracker-btn"
            aria-pressed={trackerCount > 0}
            onclick={onOpenTracker}
          >
            <span class="wd-act-icon"><Icon name={trackerCount > 0 ? 'trackActive' : 'trackChanges'} size={17} /></span>
            <span>{trackerCount === 0 ? 'Monitorar' : trackerCount === 1 ? '1 monitorador' : `${trackerCount} monitoradores`}</span>
          </button>
          <button
            class="wd-action-btn"
            data-testid="wd-webview-btn"
            onclick={onOpenWebView}
            oncontextmenu={(e) => { e.preventDefault(); onOpenWebViewExternal(); }}
            title="Clique para abrir WebView interna; clique direito para navegador externo"
          >
            <span class="wd-act-icon"><Icon name="globe" size={17} /></span>
            <span>WebView</span>
          </button>
          {#if inLibrary && onEditMetadata}
            <button
              class="wd-action-btn"
              data-testid="wd-edit-meta-btn"
              onclick={openEditMetaDialog}
              title="Editar título, autor e categoria manualmente"
            >
              <span class="wd-act-icon"><Icon name="edit" size={17} /></span>
              <span>Editar</span>
            </button>
          {/if}
        </div>

        {#if work.description}
          <p class="wd-synopsis">
            {synopsisExpanded ? work.description : work.description.slice(0, 320) + (work.description.length > 320 ? '…' : '')}
          </p>
          {#if work.description.length > 320}
            <button class="btn btn-ghost btn-sm" style="align-self:flex-start" onclick={() => (synopsisExpanded = !synopsisExpanded)}>
              {synopsisExpanded ? 'Mostrar menos' : 'Mostrar mais'}
            </button>
          {/if}
        {/if}
        {#if work.genre}
          <div class="wd-tags">
            {#each String(work.genre).split(',').map((g) => g.trim()).filter(Boolean).slice(0, 14) as tag}
              <span class="chip">{tag}</span>
            {/each}
          </div>
        {/if}
      </div>
    </div>
  </div>

  <!-- Related Franchise Works already in Library -->
  {#if relatedWorks.length > 0}
    <div class="wd-recs" data-testid="wd-related-franchise">
      <div class="section-heading" style="margin-top:8px">
        <span>Mesma franquia na biblioteca</span>
      </div>
      <div class="wd-recs-row">
        {#each relatedWorks.slice(0, 8) as rw (rw.stableId || rw.url)}
          <button type="button" class="wd-rec-card" onclick={() => onSelectRecommendation?.(rw)}>
            <div class="wd-rec-cover">{(rw.title || '?').slice(0, 1)}</div>
            <div class="wd-rec-title">{rw.title}</div>
          </button>
        {/each}
      </div>
    </div>
  {/if}

  <!-- Recommendations Shelf -->
  {#if recommendations.length > 0}
    <div class="wd-recs">
      <div class="section-heading" style="margin-top:8px">
        <span>Recomendações</span>
      </div>
      <div class="wd-recs-row">
        {#each recommendations.slice(0, 12) as rec (rec.url)}
          <button class="wd-rec-card" onclick={() => onSelectRecommendation?.(rec)}>
            <div class="wd-rec-cover">{(rec.title || '?').slice(0, 1)}</div>
            <div class="wd-rec-title">{rec.title}</div>
          </button>
        {/each}
      </div>
    </div>
  {/if}

  <!-- Chapter / Episode List -->
  <div class="section-heading" style="justify-content:flex-start;gap:14px;flex-wrap:wrap">
    <span>{mediaTab === 'anime' ? 'Episódios' : 'Capítulos'} {!detailsLoading && !chaptersError ? `(${chapters.length})` : ''}</span>
    <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-left:auto">
      {#if nextToRead}
        <button class="btn btn-accent btn-sm" onclick={() => onOpenChapter(nextToRead)}>
          <Icon name="play" size={14} /> <span>{lastReadChapterUrl ? 'Continuar' : 'Iniciar'}</span>
        </button>
      {/if}
      <input class="nox-input" style="max-width:190px;height:34px;font-size:0.86rem" placeholder="Filtrar..." value={chapterFilter} oninput={(e) => onFilterChange((e.currentTarget as HTMLInputElement).value)} />
      <button
        type="button"
        class="btn btn-sm"
        class:btn-accent={activeChapterFilterCount > 0}
        class:btn-ghost={activeChapterFilterCount === 0}
        aria-label="Filtros de capítulos"
        data-testid="wd-chapter-filter-btn"
        onclick={() => { chapterFilterTab = 'filter'; chapterFilterModalOpen = true; }}
      >
        <Icon name="filterList" size={16} />
        {#if activeChapterFilterCount > 0}
          <span>{activeChapterFilterCount}</span>
        {/if}
      </button>
      {#if hasDuplicateChapters}
        <button
          type="button"
          class="btn btn-sm"
          class:btn-accent={hideDuplicateChapters}
          class:btn-ghost={!hideDuplicateChapters}
          data-testid="wd-toggle-dup-chapters"
          onclick={() => (hideDuplicateChapters = !hideDuplicateChapters)}
        >
          {hideDuplicateChapters ? `Duplicados ocultos (${duplicateChapterKeys.size})` : `Ocultar duplicados (${duplicateChapterKeys.size})`}
        </button>
      {/if}
      {#if chapters.length > 0}
        <button class="btn btn-ghost btn-sm" class:btn-tonal={selectMode} onclick={() => (selectMode ? clearSelection() : (selectMode = true))}>
          {selectMode ? 'Cancelar seleção' : 'Selecionar'}
        </button>
      {/if}
    </div>
  </div>
  {#if selectMode}
    <div class="wd-ch-controls" style="gap:8px;padding:8px 12px;border-radius:12px;background:rgba(var(--primary-rgb, 147, 51, 234),0.12);border:1px solid rgba(var(--primary-rgb, 147, 51, 234),0.32)">
      <strong style="font-size:0.84rem">{selectedChapters.length} selecionado(s)</strong>
      <button type="button" class="chip" onclick={selectAllVisible}>Selecionar todos</button>
      {#if mediaTab !== 'anime' && Object.keys(translatedInfo).length > 0}
        <button type="button" class="chip" onclick={selectOnlyTranslated}>Selecionar traduzidos ({Object.keys(translatedInfo).length})</button>
      {/if}
      <button type="button" class="chip" onclick={() => { selectedChapters.forEach((c) => { if (!isChapterRead(c)) toggleChapterRead(c); }); clearSelection(); }}>Marcar lido</button>
      <button type="button" class="chip" onclick={() => { selectedChapters.forEach((c) => { if (isChapterRead(c)) toggleChapterRead(c); }); clearSelection(); }}>Marcar não lido</button>
      <button type="button" class="chip" onclick={() => { selectedChapters.forEach((c) => onDownloadChapter(c)); clearSelection(); }}>Baixar capítulos</button>
      {#if mediaTab !== 'anime' && onBatchTranslateChapters && selectedChapters.length > 0}
        <button type="button" class="chip" onclick={() => { onBatchTranslateChapters(selectedChapters); clearSelection(); }}>
          Baixar traduções ({selectedChapters.length})
        </button>
      {/if}
      {#if selectedDownloadedChapters.length > 0}
        <button type="button" class="btn btn-sm" style="background:rgba(245,158,11,0.18);color:#fde68a;border:1px solid rgba(245,158,11,0.4)" onclick={() => (confirmDeleteDlOpen = true)}>
          Excluir downloads ({selectedDownloadedChapters.length})
        </button>
      {/if}
      {#if mediaTab !== 'anime' && selectedTranslatedChapters.length > 0}
        <button type="button" class="btn btn-sm" style="background:rgba(239,68,68,0.2);color:#fca5a5;border:1px solid rgba(239,68,68,0.45)" onclick={() => (confirmDeleteTrOpen = true)}>
          Excluir traduções ({selectedTranslatedChapters.length})
        </button>
      {/if}
    </div>
  {/if}
  {#if batchTranslateStatus?.running}
    <div class="surface-card" style="padding:10px 14px;display:flex;align-items:center;gap:12px;margin-bottom:8px;border-color:rgba(var(--primary-rgb, 147, 51, 234),0.4)">
      <div style="flex:1;min-width:0">
        <div style="font-size:0.84rem;font-weight:600">
          Baixando traduções: {batchTranslateStatus.done}/{batchTranslateStatus.total} {batchTranslateStatus.current ? `• ${batchTranslateStatus.current}` : ''}
        </div>
        <div style="height:4px;background:rgba(255,255,255,0.12);border-radius:99px;margin-top:6px;overflow:hidden">
          <div style="height:100%;background:var(--accent-secondary, var(--accent, #fbbf24));width:{batchTranslateStatus.total > 0 ? Math.round((batchTranslateStatus.done / batchTranslateStatus.total) * 100) : 0}%;transition:width 200ms ease"></div>
        </div>
      </div>
      {#if onCancelBatchTranslate}
        <button type="button" class="btn btn-ghost btn-sm" onclick={onCancelBatchTranslate}>Cancelar</button>
      {/if}
    </div>
  {/if}

  {#if chapterFilterModalOpen}
    <div class="modal-backdrop" role="dialog" aria-modal="true" aria-label={mediaTab === 'anime' ? 'Filtros de episódios' : 'Filtros de capítulos'} tabindex="-1" onclick={(e) => { if (e.target === e.currentTarget) chapterFilterModalOpen = false; }}>
      <div class="modal-card" style="max-width:440px;gap:14px" data-testid="wd-chapter-filter-modal">
        <div class="modal-head">
          <h2 style="margin:0;font-size:1.08rem">{mediaTab === 'anime' ? 'Configurações de episódios' : 'Configurações de capítulos'}</h2>
          <button type="button" class="icon-btn" aria-label="Fechar" onclick={() => (chapterFilterModalOpen = false)}><Icon name="close" size={18} /></button>
        </div>
        <div style="display:flex;gap:6px;border-bottom:1px solid var(--outline-variant);padding-bottom:8px">
          <button type="button" class="chip" class:active={chapterFilterTab === 'filter'} onclick={() => (chapterFilterTab = 'filter')}>Filtros</button>
          <button type="button" class="chip" class:active={chapterFilterTab === 'sort'} onclick={() => (chapterFilterTab = 'sort')}>Ordenação</button>
          <button type="button" class="chip" class:active={chapterFilterTab === 'display'} onclick={() => (chapterFilterTab = 'display')}>Exibição</button>
        </div>
        {#if chapterFilterTab === 'filter'}
          <div style="display:flex;flex-direction:column;gap:12px">
            <div>
              <div style="font-size:0.8rem;font-weight:600;color:var(--text-dim);margin-bottom:6px">Baixados</div>
              <div style="display:flex;gap:6px;flex-wrap:wrap">
                {#each [['all', 'Todos'], ['downloaded', 'Baixados'], ['not_downloaded', 'Não baixados']] as [val, lbl]}
                  <button type="button" class="chip" class:active={prefFilterDl === val} onclick={() => { prefFilterDl = val as ChDlFilter; saveChapterSetting('library.defaultChapterFilterDownloaded', val); }}>{lbl}</button>
                {/each}
              </div>
            </div>
            <div>
              <div style="font-size:0.8rem;font-weight:600;color:var(--text-dim);margin-bottom:6px">{mediaTab === 'anime' ? 'Assistidos' : 'Leitura'}</div>
              <div style="display:flex;gap:6px;flex-wrap:wrap">
                {#each [['all', 'Todos'], ['unread', mediaTab === 'anime' ? 'Não assistidos' : 'Não lidos'], ['read', mediaTab === 'anime' ? 'Assistidos' : 'Lidos']] as [val, lbl]}
                  <button type="button" class="chip" class:active={prefFilterRead === val} onclick={() => { prefFilterRead = val as ChReadFilter; saveChapterSetting('library.defaultChapterFilterRead', val); }}>{lbl}</button>
                {/each}
              </div>
            </div>
            <div>
              <div style="font-size:0.8rem;font-weight:600;color:var(--text-dim);margin-bottom:6px">Favoritos</div>
              <div style="display:flex;gap:6px;flex-wrap:wrap">
                {#each [['all', 'Todos'], ['bookmarked', 'Favoritos'], ['not_bookmarked', 'Não favoritos']] as [val, lbl]}
                  <button type="button" class="chip" class:active={prefFilterBm === val} onclick={() => { prefFilterBm = val as ChBmFilter; saveChapterSetting('library.defaultChapterFilterBookmarked', val); }}>{lbl}</button>
                {/each}
              </div>
            </div>
            {#if mediaType !== 'anime'}
              <div style="margin-top:8px">
                <div style="font-size:0.8rem;font-weight:600;color:var(--text-dim);margin-bottom:6px">Tradução offline</div>
                <div style="display:flex;gap:6px;flex-wrap:wrap">
                  {#each [['all', 'Todos'], ['translated', 'Traduzidos'], ['not_translated', 'Não traduzidos']] as [val, lbl]}
                    <button type="button" class="chip" class:active={prefFilterTr === val} onclick={() => { prefFilterTr = val as 'all' | 'translated' | 'not_translated'; }}>{lbl}</button>
                  {/each}
                </div>
              </div>
            {/if}
            {#if availableScanlators.length > 0}
              <div>
                <div style="font-size:0.8rem;font-weight:600;color:var(--text-dim);margin-bottom:6px">Scanlator</div>
                <div style="display:flex;gap:6px;flex-wrap:wrap;max-height:110px;overflow-y:auto">
                  <button type="button" class="chip" class:active={prefFilterScanlator === 'all'} onclick={() => (prefFilterScanlator = 'all')}>Todos</button>
                  {#each availableScanlators as sc}
                    <button type="button" class="chip" class:active={prefFilterScanlator === sc} onclick={() => (prefFilterScanlator = sc)}>{sc}</button>
                  {/each}
                </div>
              </div>
            {/if}
          </div>
        {:else if chapterFilterTab === 'sort'}
          <div style="display:flex;flex-direction:column;gap:8px">
            {#each [['source', 'Por fonte'], ['number', 'Por número'], ['upload_date', 'Por data de envio'], ['alphabetical', 'Alfabética (A–Z)']] as [val, lbl]}
              <button
                type="button"
                class="chip"
                class:active={prefSortMode === val}
                style="justify-content:space-between"
                onclick={() => {
                  if (prefSortMode === val) {
                    const nextAsc = !effectiveSortAsc;
                    localSortOverride = nextAsc;
                    prefSortAsc = nextAsc;
                    saveChapterSetting('library.defaultChapterSortAsc', nextAsc);
                    onToggleSort();
                  } else {
                    prefSortMode = val as ChSortMode;
                    saveChapterSetting('library.defaultChapterSortMode', val);
                  }
                }}
              >
                <span>{lbl}</span>
                {#if prefSortMode === val}
                  <span>{effectiveSortAsc ? '↑ Crescente' : '↓ Decrescente'}</span>
                {/if}
              </button>
            {/each}
          </div>
        {:else}
          <div style="display:flex;flex-direction:column;gap:8px">
            {#each [['name', 'Mostrar título'], ['number', mediaTab === 'anime' ? 'Mostrar número do episódio' : 'Mostrar número do capítulo']] as [val, lbl]}
              <button type="button" class="chip" class:active={prefDisplayMode === val} style="justify-content:flex-start" onclick={() => { prefDisplayMode = val as ChDisplayMode; saveChapterSetting('library.defaultChapterDisplayMode', val); }}>
                {lbl}
              </button>
            {/each}
          </div>
        {/if}
        <div style="display:flex;justify-content:space-between;gap:8px;border-top:1px solid var(--outline-variant);padding-top:10px">
          <button type="button" class="btn btn-ghost btn-sm" onclick={resetChapterFilters}>Limpar filtros</button>
          <button type="button" class="btn btn-primary btn-sm" onclick={() => (chapterFilterModalOpen = false)}>Fechar</button>
        </div>
      </div>
    </div>
  {/if}

  {#if detailsLoading}
    <StatusState mode="loading" title="Carregando obra e capítulos..." message="Aguardando resposta da fonte..." />
  {:else if chaptersError}
    <StatusState
      mode="error"
      error={chaptersError}
      onRetry={onRefresh}
      onOpenWebView={onOpenWebView}
    />
  {:else if filteredChapters.length === 0}
    <StatusState mode="empty" icon="inbox" title={mediaTab === 'anime' ? 'Nenhum episódio encontrado nesta fonte' : 'Nenhum capítulo encontrado nesta fonte'} message="Tente atualizar a obra ou remover filtros ativos." onRetry={onRefresh} />
  {:else}
    <div class="chapter-list">
      {#each filteredChapters.slice(0, visibleChCount) as ch, idx (ch.url)}
        {@const gap = missingGapAfter(idx)}
        {@const read = isChapterRead(ch)}
        {@const bookmarked = isChapterBookmarked(ch)}
        {@const dlState = downloadStore.getForItem(mediaTab, sourceId, work?.title || '', ch.name || '', ch.url)}
        <div class="chapter-row" class:is-read={read}>
          {#if selectMode}
            <input type="checkbox" aria-label="Selecionar capítulo" checked={Boolean(selectedUrls[ch.url])} onchange={() => toggleSelectedUrl(ch.url)} />
          {/if}
          <button class="ch-main" onclick={() => (selectMode ? toggleSelectedUrl(ch.url) : onOpenChapter(ch))}>
            <span class="ch-name">
              {#if bookmarked}<span class="ch-bm-dot" aria-label="Favorito">★</span>{/if}
              {formatChapterTitle(ch)}
              {#if translatedInfo[ch.name]}<span class="chip" style="margin-left:6px;padding:1px 6px;font-size:10px">Traduzido</span>{/if}
            </span>
            <span class="ch-sub">
              {[
                prefDisplayMode === 'number' && ch.name ? ch.name : '',
                ch.scanlator,
                ch.dateUpload > 0 ? new Date(ch.dateUpload).toLocaleDateString() : '',
                read ? 'Lido' : '',
              ].filter(Boolean).join(' • ') || 'Disponível'}
            </span>
          </button>
          {#if quickActions.includes('toggle_read')}
            <button class="icon-btn" class:act-on={read} title={read ? 'Marcar como não lido' : 'Marcar como lido'} aria-label={read ? 'Marcar como não lido' : 'Marcar como lido'} onclick={(e) => { e.stopPropagation(); toggleChapterRead(ch); }}>
              <Icon name={read ? 'eyeOff' : 'check'} size={17} />
            </button>
          {/if}
          {#if quickActions.includes('toggle_bookmark')}
            <button class="icon-btn" class:act-on={bookmarked} title={bookmarked ? 'Remover favorito' : 'Favoritar capítulo'} aria-label={bookmarked ? 'Remover favorito' : 'Favoritar capítulo'} onclick={(e) => { e.stopPropagation(); toggleChapterBookmark(ch); }}>
              <Icon name={bookmarked ? 'heart' : 'heartOutline'} size={17} />
            </button>
          {/if}
          <ChapterDownloadButton
            state={dlState}
            label={mediaTab === 'anime' ? 'Baixar episódio' : 'Baixar capítulo'}
            onStart={() => onDownloadChapter(ch)}
            onPause={() => dlState && void downloadStore.pause(dlState.id)}
            onResume={() => dlState && void downloadStore.resume(dlState.id)}
            onCancel={() => dlState && void downloadStore.cancel(dlState.id)}
            onRetry={() => (dlState ? void downloadStore.retry(dlState.id) : onDownloadChapter(ch))}
            onDelete={async () => {
              await invoke('delete_chapter_downloads_batch', {
                mediaType: mediaTab,
                sourceName,
                workTitle: work?.title || '',
                chapters: [String(ch.name || '')],
              });
              downloadStore.markDeletedFromDisk(mediaTab, work?.title || '', [String(ch.name || '')], [String(ch.url || '')]);
              onNotify('Download excluído.', 'ok');
            }}
          />
          {#if onUploadTelegramCloud && isChapterDownloaded(ch)}
            <button class="icon-btn" title="Enviar para Telegram Cloud" aria-label="Enviar para Telegram Cloud" onclick={(e) => { e.stopPropagation(); onUploadTelegramCloud(ch); }}>
              <Icon name="cloud" size={17} />
            </button>
          {/if}
          <button class="icon-btn" aria-label="Abrir" onclick={() => onOpenChapter(ch)}>
            <Icon name="forward" size={18} />
          </button>
        </div>
        {#if gap > 0}
          <div class="missing-sep">— {gap} capítulo(s) ausente(s) —</div>
        {/if}
      {/each}
    </div>
    {#if visibleChCount < filteredChapters.length}
      <div style="text-align:center;margin:14px 0">
        <button class="btn btn-tonal btn-sm" onclick={() => (visibleChCount += 120)}>
          Mostrar mais {mediaTab === 'anime' ? 'episódios' : 'capítulos'} ({filteredChapters.length - visibleChCount} restantes)
        </button>
      </div>
    {/if}
  {/if}
</div>

{#if confirmDeleteDlOpen}
  <div class="modal-backdrop" role="dialog" aria-modal="true" aria-label="Excluir downloads?">
    <div class="modal-card" style="width:min(440px,92vw);display:flex;flex-direction:column;gap:12px">
      <h3 style="margin:0">Excluir downloads?</h3>
      <p style="margin:0;color:var(--text-dim);font-size:0.9rem">
        Os arquivos baixados de <strong>{selectedDownloadedChapters.length}</strong> {mediaTab === 'anime' ? 'episódio(s)' : 'capítulo(s)'} serão removidos.
        A obra permanece na Biblioteca e eventuais traduções salvas serão preservadas.
      </p>
      <div style="display:flex;gap:8px;justify-content:flex-end">
        <button type="button" class="btn btn-ghost" disabled={deleteDlBusy} onclick={() => (confirmDeleteDlOpen = false)}>Cancelar</button>
        <button type="button" class="btn" style="background:rgba(245,158,11,0.9);color:#0f0a18" disabled={deleteDlBusy} onclick={confirmDeleteDownloads}>
          {deleteDlBusy ? 'Removendo...' : 'Excluir downloads'}
        </button>
      </div>
    </div>
  </div>
{/if}

{#if confirmDeleteTrOpen}
  <div class="modal-backdrop" role="dialog" aria-modal="true" aria-label="Excluir traduções?">
    <div class="modal-card" style="width:min(440px,92vw);display:flex;flex-direction:column;gap:12px">
      <h3 style="margin:0">Excluir traduções?</h3>
      <p style="margin:0;color:var(--text-dim);font-size:0.9rem">
        As traduções de <strong>{selectedTranslatedChapters.length}</strong> capítulo(s) serão removidas
        (~{(selectedTranslatedBytes / (1024 * 1024)).toFixed(2)} MB liberados). Os capítulos originais baixados serão mantidos.
      </p>
      <div style="display:flex;gap:8px;justify-content:flex-end">
        <button type="button" class="btn btn-ghost" disabled={deleteTrBusy} onclick={() => (confirmDeleteTrOpen = false)}>Cancelar</button>
        <button type="button" class="btn" style="background:rgba(239,68,68,0.85);color:#fff" disabled={deleteTrBusy} onclick={confirmDeleteTranslationsBatch}>
          {deleteTrBusy ? 'Removendo...' : 'Excluir traduções'}
        </button>
      </div>
    </div>
  </div>
{/if}

{#if showEditMetaDialog}
  <div class="modal-backdrop" role="dialog" aria-modal="true" aria-label="Editar metadados">
    <div class="modal-card" style="width:min(440px,92vw);display:flex;flex-direction:column;gap:12px">
      <h3 style="margin:0">Editar metadados da obra</h3>
      <label style="display:flex;flex-direction:column;gap:4px;font-size:0.86rem">
        <span>Título</span>
        <input class="input" type="text" bind:value={editMetaTitle} placeholder="Título da obra" />
      </label>
      <label style="display:flex;flex-direction:column;gap:4px;font-size:0.86rem">
        <span>Autor</span>
        <input class="input" type="text" bind:value={editMetaAuthor} placeholder="Autor (opcional)" />
      </label>
      <label style="display:flex;flex-direction:column;gap:4px;font-size:0.86rem">
        <span>Categoria</span>
        <input class="input" type="text" bind:value={editMetaCategory} placeholder="Default" />
      </label>
      <div style="display:flex;gap:8px;justify-content:flex-end">
        <button type="button" class="btn btn-ghost" disabled={editMetaBusy} onclick={() => (showEditMetaDialog = false)}>Cancelar</button>
        <button type="button" class="btn btn-primary" disabled={editMetaBusy || !editMetaTitle.trim()} onclick={() => void saveEditMeta()}>
          {editMetaBusy ? 'Salvando...' : 'Salvar'}
        </button>
      </div>
    </div>
  </div>
{/if}

{#if showIntervalDialog}
  <div class="modal-backdrop" role="dialog" aria-modal="true">
    <div class="modal-card" style="width:min(420px,92vw);display:flex;flex-direction:column;gap:12px">
      <h3 style="margin:0">Intervalo de atualização</h3>
      <p style="margin:0;color:var(--text-dim);font-size:0.88rem">Estimativa atual: <strong>{fetchIntervalLabel}</strong>. Defina um intervalo manual ou deixe automático.</p>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        {#each [null, 1, 3, 7, 14, 28] as d}
          <button class="chip" class:active={customIntervalDays === d} onclick={() => { customIntervalDays = d; showIntervalDialog = false; onNotify(d ? `Intervalo definido para ${d} dia(s).` : 'Intervalo voltou ao cálculo automático.', 'ok'); }}>
            {d === null ? 'Automático' : `${d}d`}
          </button>
        {/each}
      </div>
      <button class="btn btn-ghost" onclick={() => (showIntervalDialog = false)}>Fechar</button>
    </div>
  </div>
{/if}

{#if coverLightboxOpen && effectiveCoverSrc}
  <div
    class="wd-cover-lightbox"
    role="dialog"
    aria-modal="true"
    aria-label="Capa ampliada"
    tabindex="-1"
    onclick={() => (coverLightboxOpen = false)}
    onkeydown={(e) => { if (e.key === 'Escape') coverLightboxOpen = false; }}
  >
    <button type="button" class="icon-btn wd-lightbox-close" aria-label="Fechar capa ampliada" onclick={(e) => { e.stopPropagation(); coverLightboxOpen = false; }}>
      <Icon name="close" size={22} />
    </button>
    <img
      src={effectiveCoverSrc}
      alt={work.title}
      class="wd-lightbox-img"
      onclick={(e) => e.stopPropagation()}
    />
  </div>
{/if}

<style>
  .wd-shell { max-width: var(--page-reading-max-w); width: 100%; margin: 0 auto; display: flex; flex-direction: column; gap: 12px; padding-bottom: 248px; }
  .wd-cover-zoom-btn { all: unset; cursor: zoom-in; display: block; width: 176px; aspect-ratio: 2/3; border-radius: 16px; overflow: hidden; flex-shrink: 0; border: 1px solid rgba(255, 255, 255, 0.14); box-shadow: 0 18px 34px -8px rgba(0,0,0,0.68); background: #160c26; transition: transform 180ms cubic-bezier(0.2, 0, 0, 1); }
  .wd-cover-zoom-btn:hover { transform: translateY(-2px) scale(1.015); }
  .wd-cover-zoom-btn img { width: 100%; height: 100%; object-fit: cover; image-rendering: auto; display: block; }
  .wd-cover-lightbox { position: fixed; inset: 0; z-index: 950; background: rgba(4, 2, 10, 0.92); backdrop-filter: blur(12px); display: flex; align-items: center; justify-content: center; padding: 48px 32px; cursor: zoom-out; }
  .wd-lightbox-img { max-width: 88vw; max-height: calc(100vh - 96px); width: auto; height: auto; object-fit: contain; border-radius: 14px; box-shadow: 0 24px 64px rgba(0, 0, 0, 0.8); cursor: default; }
  .wd-lightbox-close { position: fixed; top: 18px; right: 20px; width: 40px; height: 40px; border-radius: 999px; background: rgba(30, 18, 48, 0.85); color: #fff; border: 1px solid rgba(255,255,255,0.18); }
  .wd-topbar { display: flex; justify-content: flex-end; align-items: center; }
  .wd-hero { position: relative; border-radius: 22px; overflow: hidden; border: 1px solid var(--glass-border, rgba(255, 255, 255, 0.1)); background: linear-gradient(165deg, rgba(var(--nox-ambient-rgb, 147, 51, 234), calc(var(--nox-ambient-alpha, 0.23) * 0.55)) 0%, rgba(13, 8, 22, 0.96) 52%, rgba(var(--nox-ambient-sec-rgb, 251, 191, 36), calc(var(--nox-ambient-alpha, 0.23) * 0.22)) 100%); background-image: var(--glass-sheen, none); backdrop-filter: blur(var(--glass-blur, 16px)); -webkit-backdrop-filter: blur(var(--glass-blur, 16px)); }
  .wd-cine-banner { position: absolute; inset: 0 0 auto 0; height: 240px; pointer-events: none; overflow: hidden; background: radial-gradient(ellipse 75% 90% at 18% 12%, rgba(var(--nox-ambient-rgb, 147, 51, 234), calc(var(--nox-ambient-alpha, 0.23) * 1.5)), transparent 68%), radial-gradient(ellipse 65% 85% at 88% 8%, rgba(var(--nox-ambient-sec-rgb, 251, 191, 36), calc(var(--nox-ambient-alpha, 0.23) * 0.72)), transparent 62%), linear-gradient(180deg, rgba(20, 11, 34, 0.92), rgba(var(--surface-rgb, 10, 6, 18), 0.98)); }
  .wd-cine-banner-img { width: 100%; height: 100%; object-fit: cover; opacity: 0.34; display: block; mask-image: linear-gradient(180deg, rgba(0,0,0,1) 25%, rgba(0,0,0,0) 100%); -webkit-mask-image: linear-gradient(180deg, rgba(0,0,0,1) 25%, rgba(0,0,0,0) 100%); }
  .wd-cine-gradient { position: absolute; inset: 0; background: linear-gradient(180deg, rgba(var(--surface-rgb, 10, 6, 18), 0.14) 0%, rgba(13, 8, 22, 0.94) 94%); }
  .wd-ambient-glow { position: absolute; inset: 0; pointer-events: none; background: radial-gradient(ellipse 68% 65% at 48% 18%, rgba(var(--nox-ambient-rgb, 147, 51, 234), calc(var(--nox-ambient-alpha, 0.23) * 1.2)), transparent 64%), radial-gradient(ellipse 52% 58% at 82% 76%, rgba(var(--nox-ambient-sec-rgb, 251, 191, 36), calc(var(--nox-ambient-alpha, 0.23) * 0.45)), transparent 60%); }
  .wd-hero-inner { position: relative; z-index: 1; display: flex; gap: 22px; padding: 22px 24px; align-items: flex-start; flex-wrap: wrap; }
  .wd-hero.style-nox { border: none; border-radius: 24px; background: radial-gradient(ellipse 80% 90% at 14% 12%, rgba(var(--nox-ambient-rgb, 147, 51, 234), calc(var(--nox-ambient-alpha, 0.23) * 1.15)), transparent 66%), radial-gradient(ellipse 65% 75% at 88% 22%, rgba(var(--nox-ambient-sec-rgb, 251, 191, 36), calc(var(--nox-ambient-alpha, 0.23) * 0.42)), transparent 62%), linear-gradient(180deg, rgba(16, 10, 28, 0.55) 0%, transparent 100%); backdrop-filter: none; -webkit-backdrop-filter: none; }
  .wd-hero.style-nox .wd-hero-inner { padding: 26px 22px 24px; gap: 24px; align-items: flex-start; }
  .wd-hero.style-nox .wd-action-row { background: transparent; border: none; padding: 0; backdrop-filter: none; -webkit-backdrop-filter: none; gap: 4px; }
  .wd-hero.style-nox .wd-act-icon { background: rgba(255, 255, 255, 0.06); }
  :global(.app.theme-light) .wd-hero.style-nox { border: none; background: radial-gradient(ellipse 80% 90% at 14% 12%, rgba(var(--nox-ambient-rgb, 147, 51, 234), 0.16), transparent 66%), radial-gradient(ellipse 65% 75% at 88% 22%, rgba(var(--nox-ambient-sec-rgb, 251, 191, 36), 0.12), transparent 62%), linear-gradient(180deg, rgba(244, 240, 255, 0.72) 0%, transparent 100%); }
  :global(.app.theme-light) .wd-hero.style-nox .wd-act-icon { background: rgba(22, 13, 38, 0.06); }
  .wd-hero.style-cinematic .wd-hero-inner { padding-top: 72px; }
  .wd-hero.style-centered .wd-hero-inner { flex-direction: column; align-items: center; text-align: center; padding: 18px 22px; gap: 12px; }
  .wd-hero.style-centered .wd-cover-zoom-btn { width: 132px; border-radius: 14px; }
  .wd-hero.style-centered .wd-title { font-size: 1.55rem; }
  .wd-hero.style-centered .wd-info { align-items: center; gap: 8px; }
  .wd-hero.style-centered .wd-byline, .wd-hero.style-centered .wd-pills, .wd-hero.style-centered .wd-tags, .wd-hero.style-centered .wd-primary-cta-row, .wd-hero.style-centered .wd-action-row { justify-content: center; }
  .wd-hero.style-compact .wd-hero-inner { padding: 14px 18px; gap: 14px; }
  .wd-hero.style-compact .wd-cover-zoom-btn { width: 96px; border-radius: 12px; }
  .wd-hero.style-compact .wd-title { font-size: 1.35rem; }
  .wd-primary-cta-row { display: flex; align-items: center; gap: 14px; flex-wrap: wrap; width: 100%; max-width: 760px; }
  .wd-progress-wrap { display: flex; align-items: center; gap: 10px; flex: 1; min-width: 150px; }
  .wd-progress-track { flex: 1; height: 7px; border-radius: 999px; background: rgba(255,255,255,0.12); overflow: hidden; }
  .wd-progress-fill { height: 100%; border-radius: 999px; background: linear-gradient(90deg, var(--primary, #9333ea), var(--accent, #fbbf24)); transition: width 220ms ease; }
  .wd-progress-text { font-size: 0.78rem; font-weight: 700; color: var(--text-dim); font-variant-numeric: tabular-nums; white-space: nowrap; }
  .wd-cover-frame { width: 176px; aspect-ratio: 2/3; border-radius: 16px; overflow: hidden; flex-shrink: 0; border: 1px solid rgba(255, 255, 255, 0.14); box-shadow: 0 18px 34px -8px rgba(0,0,0,0.68); background: #160c26; }
  .wd-cover-frame img { width: 100%; height: 100%; object-fit: cover; image-rendering: auto; display: block; }
  .ptr-pill { display: inline-flex; align-items: center; gap: 8px; align-self: center; padding: 6px 14px; border-radius: 999px; font-size: 0.8rem; font-weight: 600; color: var(--accent); background: rgba(var(--primary-rgb, 147, 51, 234), 0.16); border: 1px solid rgba(var(--primary-rgb, 147, 51, 234), 0.35); pointer-events: none; }
  .ptr-spin { width: 14px; height: 14px; border-radius: 50%; border: 2px solid rgba(var(--primary-rgb, 147, 51, 234), 0.35); border-top-color: var(--accent); animation: wd-spin 0.7s linear infinite; }
  .ptr-spin.ready { border-top-color: #4ade80; }
  @keyframes wd-spin { to { transform: rotate(360deg); } }
  .wd-cover-fallback { width: 100%; height: 100%; display: flex; align-items: center; justify-content: center; font-size: 3rem; font-weight: 800; color: var(--accent); }
  .wd-info { flex: 1; min-width: min(100%, 240px); display: flex; flex-direction: column; gap: 12px; }
  .wd-title { margin: 0; font-size: 1.85rem; font-weight: 800; line-height: 1.2; letter-spacing: -0.02em; }
  .wd-byline { font-size: 0.94rem; color: var(--text-dim); display: flex; gap: 8px; flex-wrap: wrap; }
  .wd-pills { display: flex; gap: 8px; flex-wrap: wrap; }
  .wd-pill { padding: 4px 11px; border-radius: 999px; font-size: 0.78rem; font-weight: 700; background: rgba(var(--primary-rgb, 147, 51, 234), 0.2); border: 1px solid rgba(var(--primary-rgb, 147, 51, 234), 0.38); color: var(--text); }
  .wd-pill.warn { background: rgba(245,158,11,0.18); border-color: rgba(245,158,11,0.48); color: #fcd34d; }
  .wd-action-row { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 6px; padding: 5px; max-width: 100%; width: fit-content; border-radius: 999px; background: rgba(255, 255, 255, 0.045); border: 1px solid rgba(255, 255, 255, 0.09); backdrop-filter: blur(12px); -webkit-backdrop-filter: blur(12px); }
  .wd-action-btn { position: relative; display: inline-flex; align-items: center; justify-content: center; gap: 8px; height: 40px; padding: 0 15px 0 6px; border-radius: 999px; border: 1px solid transparent; background: transparent; color: var(--text); font-size: 0.82rem; font-weight: 600; line-height: 1; white-space: nowrap; cursor: pointer; transition: transform 120ms cubic-bezier(0.2, 0, 0, 1), border-color 180ms ease, background-color 180ms ease, color 180ms ease, box-shadow 180ms ease; }
  .wd-act-icon { width: 28px; height: 28px; border-radius: 999px; display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0; background: rgba(255, 255, 255, 0.08); color: var(--text); transition: background-color 180ms ease, color 180ms ease; }
  .wd-action-btn span:not(.wd-act-icon) { overflow: hidden; text-overflow: ellipsis; max-width: 180px; }
  .wd-action-btn:hover { background: rgba(var(--primary-rgb, 147, 51, 234), 0.16); border-color: rgba(var(--primary-rgb, 147, 51, 234), 0.34); }
  .wd-action-btn:hover .wd-act-icon { background: rgba(var(--primary-rgb, 147, 51, 234), 0.28); color: var(--text); }
  .wd-action-btn:active { transform: scale(0.96); }
  .wd-action-btn:focus-visible { outline: 2px solid var(--accent, #fbbf24); outline-offset: 2px; }
  .wd-action-btn.active { background: var(--primary-action-bg, #4c1d95); border-color: var(--primary-action-border, rgba(var(--accent-rgb, 251, 191, 36), 0.65)); color: var(--primary-action-fg, var(--accent)); box-shadow: 0 4px 12px -2px rgba(0, 0, 0, 0.36); animation: wd-fav-pulse 240ms cubic-bezier(0.2, 0, 0, 1); }
  .wd-action-btn.active .wd-act-icon { background: rgba(var(--accent-rgb, 251, 191, 36), 0.18); color: var(--primary-action-fg, var(--accent)); }
  :global(.app.theme-light) .wd-hero { background: linear-gradient(165deg, rgba(var(--nox-ambient-rgb, 147, 51, 234), 0.14) 0%, #f8f5ff 58%, rgba(var(--nox-ambient-sec-rgb, 251, 191, 36), 0.12) 100%); border-color: rgba(22, 13, 38, 0.1); }
  :global(.app.theme-light) .wd-cine-banner { background: radial-gradient(ellipse 75% 90% at 18% 12%, rgba(var(--nox-ambient-rgb, 147, 51, 234), 0.24), transparent 68%), radial-gradient(ellipse 65% 85% at 88% 8%, rgba(var(--nox-ambient-sec-rgb, 251, 191, 36), 0.18), transparent 62%), linear-gradient(180deg, rgba(244, 240, 255, 0.92), rgba(248, 245, 255, 0.98)); }
  :global(.app.theme-light) .wd-cine-gradient { background: linear-gradient(180deg, rgba(248, 245, 255, 0.16) 0%, rgba(248, 245, 255, 0.96) 94%); }
  :global(.app.theme-light) .wd-ambient-glow { background: radial-gradient(ellipse 68% 65% at 48% 18%, rgba(var(--nox-ambient-rgb, 147, 51, 234), 0.18), transparent 64%), radial-gradient(ellipse 52% 58% at 82% 76%, rgba(var(--nox-ambient-sec-rgb, 251, 191, 36), 0.12), transparent 60%); }
  :global(.app.theme-light) .wd-cover-zoom-btn, :global(.app.theme-light) .wd-cover-frame { border-color: rgba(22, 13, 38, 0.16); box-shadow: 0 14px 28px -8px rgba(22, 13, 38, 0.24); background: #ede8fa; }
  :global(.app.theme-light) .wd-progress-track { background: rgba(22, 13, 38, 0.12); }
  :global(.app.theme-light) .wd-pill { color: #1c1230; }
  :global(.app.theme-light) .wd-action-row { background: rgba(22, 13, 38, 0.045); border-color: rgba(22, 13, 38, 0.1); }
  :global(.app.theme-light) .wd-act-icon { background: rgba(22, 13, 38, 0.08); }
  :global(.app.theme-light) .wd-action-btn.active { background: var(--primary); border-color: rgba(var(--accent-rgb, 251, 191, 36), 0.78); color: var(--on-primary); }
  :global(.app.theme-light) .wd-action-btn.active .wd-act-icon { background: rgba(var(--accent-rgb, 251, 191, 36), 0.22); color: var(--on-primary); }
  :global(.app.theme-light) .wd-rec-cover { background: linear-gradient(145deg, var(--primary-container), var(--surface)); color: var(--primary); border-color: rgba(var(--primary-rgb), 0.22); }
  :global(.app.theme-light) .wd-synopsis { color: #241936; }
  @media (max-width: 680px) { .wd-action-row { border-radius: 20px; width: 100%; justify-content: flex-start; } .wd-action-btn { height: 38px; padding: 0 12px 0 6px; font-size: 0.78rem; } }
  @keyframes wd-fav-pulse { 0% { transform: scale(1); } 45% { transform: scale(1.04); } 100% { transform: scale(1); } }
  .wd-synopsis { margin: 0; font-size: 0.95rem; line-height: 1.58; color: rgba(245,243,255,0.92); max-width: 75ch; transition: max-height 240ms cubic-bezier(0.2, 0, 0, 1); }
  .wd-tags { display: flex; gap: 6px; flex-wrap: wrap; }
  .wd-tags :global(.chip) { backdrop-filter: blur(8px); -webkit-backdrop-filter: blur(8px); border-color: var(--glass-border, var(--outline-variant)); }
  :global(.app[data-glass-enabled="false"]) .wd-hero,
  :global(.app[data-glass-enabled="false"]) .wd-action-row { backdrop-filter: none; -webkit-backdrop-filter: none; background: var(--surface-high); }
  :global(.app[data-glass-enabled="false"]) .wd-action-btn.active { background: var(--primary-action-bg-solid, #4c1d95); }
  .wd-recs-row { display: flex; gap: 12px; overflow-x: auto; padding-bottom: 6px; }
  .wd-rec-card { all: unset; cursor: pointer; width: 112px; flex-shrink: 0; display: flex; flex-direction: column; gap: 6px; }
  .wd-rec-cover { width: 112px; height: 158px; border-radius: 12px; background: linear-gradient(145deg,#2e1065,#120720); display: flex; align-items: center; justify-content: center; font-size: 1.6rem; font-weight: 800; color: var(--accent); border: 1px solid var(--outline-variant); }
  .wd-rec-title { font-size: 0.8rem; color: var(--text); line-height: 1.25; }
  .wd-ch-controls { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; }
  .chapter-row { display: flex; align-items: center; gap: 8px; }
  .chapter-row.is-read .ch-name { opacity: 0.62; }
  .ch-bm-dot { color: var(--accent); margin-right: 5px; font-size: 0.9em; }
  .icon-btn.act-on { color: var(--accent); }
  .ch-main { all: unset; cursor: pointer; flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 3px; }
  .ch-name { font-weight: 600; font-size: 0.96rem; }
  .ch-sub { font-size: 0.8rem; color: var(--text-dim); }
  .missing-sep { text-align: center; font-size: 0.78rem; color: var(--accent); opacity: 0.85; padding: 6px 0; }
</style>
