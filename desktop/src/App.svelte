<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { LOCALES, LOCALE_LIST } from './lib/i18n';
  import {
    canonicalizeLang,
    defaultEnabledExtLangs,
    extMatchesEnabledLangs,
    langBadge,
    langDisplayName,
  } from './lib/lang';
  import type {
    BrowseSubTab,
    DownloadTask,
    ExtensionRepoMeta,
    ExternalRepo,
    HistoryEntry,
    IndexedDownloadDto,
    InstalledExt,
    LayoutStyle,
    LibraryItem,
    LocalItem,
    LocaleCode,
    MediaTab,
    MoreSection,
    NavPosition,
    NavTab,
    ReaderFitMode,
    ReaderMode,
    RepoCatalog,
    RepoExtension,
    StorageStatusDto,
    SyncOverview,
    ThemeMode,
    UiScaleMode,
  } from './lib/types';
  import { toFriendlyError, type FriendlyError } from './lib/errors';
  import Icon from './components/Icon.svelte';
  import CosmicBackground from './components/CosmicBackground.svelte';
  import ExtensionCard from './components/ExtensionCard.svelte';
  import VideoPlayer from './components/VideoPlayer.svelte';
  import NavigationBar from './components/NavigationBar.svelte';
  import StatusState from './components/StatusState.svelte';
  import SourceSettingsModal from './components/SourceSettingsModal.svelte';
  import MangaReader from './components/MangaReader.svelte';
  import StoragePanel from './components/StoragePanel.svelte';

  // Core UI state (clean-install defaults strictly match Android v0.4.0/0.4.1)
  let activeTab = $state<NavTab>('library');
  let browseTab = $state<BrowseSubTab>('sources');
  let mediaTab = $state<MediaTab>('manga');
  let moreSection = $state<MoreSection>('root');
  let layout = $state<LayoutStyle>('Nox');
  let theme = $state<ThemeMode>('amoled');
  let navPosition = $state<NavPosition>('bottom_floating');
  let navAutoHide = $state(true);
  let navHidden = $state(false);
  let uiScaleMode = $state<UiScaleMode>('auto');
  let autoScaleFactor = $state(1);
  let downloadedOnly = $state(false);
  let incognitoMode = $state(false);
  let locale = $state<LocaleCode>('pt-BR');
  let moveHistoryToMore = $state(false);
  let hideFeedTab = $state(false);
  let showSavedSearches = $state(true);
  let hideNovels = $state(false);
  let showSyncHelp = $state(false);
  let showTrackerModal = $state(false);
  let keiyoushiInfo = $state<any | null>(null);
  let navHistory: Array<{ activeTab: NavTab; browseTab: BrowseSubTab; moreSection: MoreSection; activeSourceId: string; selectedWork: any | null; scrollTop: number }> = [];
  let navForward: typeof navHistory = [];
  let showNsfw = $state(false);
  let skipDuplicates = $state(true);
  let discordShieldNsfw = $state(true);
  let enabledExtLangs = $state<string[]>(defaultEnabledExtLangs('pt-BR'));
  let motionPaused = $state(false);
  let showYokaiOverflow = $state(false);
  let scrollEl: HTMLElement | undefined = $state();
  let lastScrollTop = 0;
  let scrollDownAccum = 0;
  let scrollUpAccum = 0;

  // Source icons cache (persisted icons from installed extensions)
  let sourceIconCache = $state<Record<string, string>>({});
  let settingsModalTarget = $state<{ pkgName: string; sourceId: string; name: string; baseUrl: string } | null>(null);

  // Loading & friendly error states (never show raw [BRIDGE_ERROR] or fake "0 chapters" on error!)
  let searchLoading = $state(false);
  let searchError = $state<FriendlyError | null>(null);
  let detailsLoading = $state(false);
  let chaptersError = $state<FriendlyError | null>(null);
  let chapterOpening = $state(false);
  let chapterError = $state<FriendlyError | null>(null);
  let chapterSortAsc = $state(false);
  let chapterFilter = $state('');

  // Feedback toasts
  let toastMsg = $state('');
  let toastKind = $state<'ok' | 'err'>('ok');
  let toastTimer: number | undefined;
  let busy = $state(false);

  // Library / History / Local
  let libraryItems = $state<LibraryItem[]>([]);
  let libSearch = $state('');
  let historyItems = $state<HistoryEntry[]>([]);
  let localItems = $state<LocalItem[]>([]);

  // Extensions & Repositories
  let savedRepos = $state<ExtensionRepoMeta[]>([]);
  let cachedCatalogs = $state<RepoCatalog[]>([]);
  let installed = $state<InstalledExt[]>([]);
  let extSearch = $state('');
  let srcSearch = $state('');
  let showExtMenu = $state(false);
  let showRepoModal = $state(false);
  let showBatchModal = $state(false);
  let showLangFilterModal = $state(false);
  let newRepoUrl = $state('');
  let batchSelectedLangs = $state<Record<string, boolean>>({});
  let batchRunning = $state(false);
  let batchCancelRequested = false;
  let batchProgress = $state<{ done: number; total: number; current: string; failed: number }>({
    done: 0,
    total: 0,
    current: '',
    failed: 0,
  });

  // External audiovisual repos (strictly inside Anime -> Extensions!)
  let externalRepos = $state<ExternalRepo[]>([]);
  let externalUrl = $state('');

  // Manga Browse / Details / Reader
  let activeExtPkg = $state('');
  let activeSourceId = $state('');
  let activeSourceName = $state('');
  let browseQuery = $state('');
  let searchResults = $state<any[]>([]);
  let coverCache = $state<Record<string, string>>({});
  let selectedWork = $state<any | null>(null);
  let workSynopsisExpanded = $state(false);
  let workChapters = $state<any[]>([]);
  let activeChapter = $state<any | null>(null);
  let readerPages = $state<any[]>([]);
  let readerPageIdx = $state(0);
  let readerImgSrc = $state('');
  let readerMode = $state<ReaderMode>('webtoon');
  let readerFit = $state<ReaderFitMode>('auto');
  let readerWidthPct = $state(68);
  let readerBrightness = $state(100);
  let readerContrast = $state(100);

  // Video Player
  let playerOpenUrl = $state('');
  let playerOpenTitle = $state('');

  // Downloads queue (real session queue)
  let downloads = $state<DownloadTask[]>([]);

  // Adendo 6: Storage & Downloads Management
  let storageStatus = $state<StorageStatusDto | null>(null);
  let indexedDownloads = $state<IndexedDownloadDto[]>([]);
  let showStorageOnboarding = $state(false);
  let onboardDir = $state('');
  let onboardCbz = $state(false);
  let onboardBusy = $state(false);
  let onboardErr = $state('');

  // Nox Sync (loaded lazily when Sync opens)
  let syncInfo = $state<SyncOverview | null>(null);
  let lanPeers = $state<any[]>([]);
  let pairHost = $state('');
  let pairPort = $state('49210');
  let pairInputCode = $state('');
  let syncSnapshots = $state<Array<{ snapshotId: string; fileName: string; sizeBytes: number }>>([]);
  let syncModalOpen = $state(false);
  let syncLocalChoice = $state<'local' | 'remote' | 'merge'>('merge');
  let syncRemoteChoice = $state<'local' | 'remote' | 'merge'>('merge');
  let syncDecisionMsg = $state('');
  let updateProgressPct = $state(0);

  // OCR & Translation (loaded lazily)
  let sampleLangText = $state('Bom dia! Você está pronto para ler este capítulo agora?');
  let targetLangCode = $state('pt-BR');
  let langVerdict = $state<any | null>(null);
  let aiProviders = $state<any[]>([]);
  let ocrProbe = $state<any | null>(null);
  let trApiProvider = $state('openai');
  let trApiKeyInput = $state('');
  let trGlossaryJson = $state('{"Shadow Monarch": "Monarca das Sombras"}');

  // BitTorrent Opt-In P2P Policy (STRICTLY OFF by default)
  let p2pEnabled = $state(false);
  let p2pAck = $state(false);
  let p2pMsg = $state('');

  // Telegram / Updates / Diagnostics (lazy)
  let telegramInfo = $state<any | null>(null);
  let tgApiId = $state('');
  let tgApiHash = $state('');
  let tgPhone = $state('');
  let tgCode = $state('');
  let tgPassword = $state('');
  let tgUploadMode = $state<'original' | 'translated' | 'both' | 'translatedWhenAuto'>('both');
  let tgStatusMsg = $state('');
  let bridgeInfo = $state<any | null>(null);
  let appInfo = $state<any>({ version: '0.4.1', supportUrl: 'https://livepix.gg/projectnox' });
  let updateManifestUrl = $state('');
  let updatePubkeyB64 = $state('');
  let updateResult = $state<any | null>(null);
  let updateApplied = $state<any | null>(null);
  let settingsOpenTab = $state<'appearance' | 'library' | 'reader' | 'telegram' | 'translation' | 'data' | 'updates' | 'advanced'>('appearance');

  const t = $derived(LOCALES[locale]);
  const isRtl = $derived(t.dir === 'rtl');

  function computeAutoScale(): number {
    // Consider viewport size AND OS devicePixelRatio (never double-scale when OS DPR is already > 1!).
    const w = window.innerWidth || 1280;
    const h = window.innerHeight || 720;
    const dpr = window.devicePixelRatio || 1;
    if (dpr >= 1.4) return 1.0;
    const raw =
      w >= 3400 || h >= 1950 ? 1.65 :
      w >= 2500 || h >= 1400 ? 1.32 :
      w >= 1880 || h >= 1040 ? 1.12 :
      1.0;
    return Number((raw / Math.max(1, dpr * 0.92)).toFixed(2));
  }

  const effectiveUiScale = $derived(
    uiScaleMode === 'auto' ? autoScaleFactor : Number(uiScaleMode) / 100
  );

  $effect(() => {
    document.documentElement.style.setProperty('--ui-scale', String(effectiveUiScale));
  });

  $effect(() => {
    const upd = () => { autoScaleFactor = computeAutoScale(); };
    upd();
    window.addEventListener('resize', upd);
    return () => window.removeEventListener('resize', upd);
  });

  function handleContentScroll() {
    if (!scrollEl || !navAutoHide || (navPosition !== 'bottom_floating' && navPosition !== 'top')) {
      navHidden = false;
      return;
    }
    const st = scrollEl.scrollTop;
    const delta = st - lastScrollTop;
    lastScrollTop = st;
    if (st <= 6) {
      navHidden = false;
      scrollDownAccum = 0;
      scrollUpAccum = 0;
      return;
    }
    if (Math.abs(delta) < 0.5) return;
    if (delta > 0) {
      scrollDownAccum += delta;
      scrollUpAccum = 0;
      if (scrollDownAccum >= 24) navHidden = true;
    } else {
      scrollUpAccum += -delta;
      scrollDownAccum = 0;
      if (scrollUpAccum >= 16) navHidden = false;
    }
  }

  function notify(msg: string, kind: 'ok' | 'err' = 'ok') {
    toastMsg = msg;
    toastKind = kind;
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = window.setTimeout(() => {
      toastMsg = '';
    }, kind === 'err' ? 5000 : 3200);
  }

  // Visible tabs depend on layout style & user preference
  const visibleTabs = $derived.by(() => {
    if (layout === 'Yōkai') {
      return [
        { id: 'library' as NavTab, label: t.library, icon: 'library' as const },
        { id: 'updates' as NavTab, label: t.recents, icon: 'updates' as const },
        { id: 'browse' as NavTab, label: t.browse, icon: 'browse' as const },
      ];
    }
    const base: { id: NavTab; label: string; icon: 'library' | 'updates' | 'history' | 'browse' | 'more' }[] = [
      { id: 'library', label: t.library, icon: 'library' },
      { id: 'updates', label: t.updates, icon: 'updates' },
    ];
    if (!moveHistoryToMore) {
      base.push({ id: 'history', label: t.history, icon: 'history' });
    }
    base.push({ id: 'browse', label: t.browse, icon: 'browse' });
    base.push({ id: 'more', label: t.more, icon: 'more' });
    return base;
  });

  // Filtered library by media tab + search
  const filteredLibrary = $derived(
    libraryItems
      .filter((it) => it.contentType === mediaTab)
      .filter((it) => !downloadedOnly || (it.chaptersRead > 0 && it.category === 'Local'))
      .filter((it) => !libSearch.trim() || it.title.toLowerCase().includes(libSearch.toLowerCase()))
  );

  const hiddenNsfwCount = $derived.by(() => {
    if (showNsfw) return 0;
    return allExtensionsForMedia.filter((e) => e.isNsfw && extMatchesEnabledLangs(e.lang, enabledExtLangs)).length;
  });

  // Merge all cached catalogs for current mediaType cleanly
  const allExtensionsForMedia = $derived.by(() => {
    const out: RepoExtension[] = [];
    const seen = new Set<string>();
    for (const cat of cachedCatalogs) {
      if ((cat.mediaType || 'manga') !== mediaTab) continue;
      for (const e of cat.extensions) {
        const key = `${cat.repoUrl}::${e.pkgName}`;
        if (!seen.has(key)) {
          seen.add(key);
          out.push({ ...e, repoName: e.repoName || cat.name, repoUrl: e.repoUrl || cat.repoUrl });
        }
      }
    }
    return out;
  });

  const installedByPkg = $derived.by(() => {
    const map = new Map<string, InstalledExt>();
    for (const ex of installed) map.set(ex.pkgName, ex);
    return map;
  });

  const availableExtLangs = $derived.by(() => {
    const counts = new Map<string, number>();
    for (const e of allExtensionsForMedia) {
      if (!showNsfw && e.isNsfw) continue;
      const code = canonicalizeLang(e.lang);
      counts.set(code, (counts.get(code) ?? 0) + 1);
    }
    return Array.from(counts.entries())
      .map(([code, count]) => ({ code, count, label: langDisplayName(code) }))
      .sort((a, b) => {
        if (a.code === 'pt-BR') return -1;
        if (b.code === 'pt-BR') return 1;
        if (a.code === 'all') return -1;
        if (b.code === 'all') return 1;
        return b.count - a.count;
      });
  });

  // FIXED CRITICAL BUG: uses `e.isNsfw` (boolean) instead of nonexistent `e.nsfw === 0`!
  const filteredExtensions = $derived.by(() => {
    const q = extSearch.trim().toLowerCase();
    return allExtensionsForMedia.filter((e) => {
      if (!showNsfw && e.isNsfw) return false;
      if (!extMatchesEnabledLangs(e.lang, enabledExtLangs)) return false;
      if (q && !e.name.toLowerCase().includes(q) && !e.pkgName.toLowerCase().includes(q)) return false;
      return true;
    });
  });

  const installedExtensionsFiltered = $derived(
    filteredExtensions.filter((e) => installedByPkg.has(e.pkgName))
  );

  const updatesExtensionsFiltered = $derived(
    filteredExtensions.filter((e) => {
      const inst = installedByPkg.get(e.pkgName);
      return inst && e.versionCode > inst.versionCode;
    })
  );

  // FIXED CRITICAL BUG (Sec. 8): NEVER slice before grouping by language!
  // ALL eligible extensions are grouped with TRUE total counts and remain reachable via normal scrolling.
  const availableExtensionsGrouped = $derived.by(() => {
    const avail = filteredExtensions.filter((e) => !installedByPkg.has(e.pkgName));
    const groups = new Map<string, RepoExtension[]>();
    for (const e of avail) {
      const k = canonicalizeLang(e.lang);
      const arr = groups.get(k) ?? [];
      arr.push(e);
      groups.set(k, arr);
    }
    return Array.from(groups.entries())
      .map(([lang, items]) => ({
        lang,
        label: langDisplayName(lang),
        items,
      }))
      .sort((a, b) => {
        if (a.lang === 'pt-BR') return -1;
        if (b.lang === 'pt-BR') return 1;
        if (a.lang === 'pt' || a.lang === 'pt-PT') return -1;
        if (b.lang === 'pt' || b.lang === 'pt-PT') return 1;
        if (a.lang === 'all') return -1;
        if (b.lang === 'all') return 1;
        return b.items.length - a.items.length;
      });
  });

  const totalAvailableUninstalled = $derived(
    filteredExtensions.filter((e) => !installedByPkg.has(e.pkgName)).length
  );

  // Batch install dynamic counts (not yet installed, matching current media & NSFW setting)
  const batchLangOptions = $derived.by(() => {
    const counts = new Map<string, number>();
    for (const e of allExtensionsForMedia) {
      if (!showNsfw && e.isNsfw) continue;
      if (installedByPkg.has(e.pkgName)) continue;
      const code = canonicalizeLang(e.lang);
      counts.set(code, (counts.get(code) ?? 0) + 1);
    }
    return Array.from(counts.entries())
      .map(([code, count]) => ({ code, count, label: langDisplayName(code) }))
      .sort((a, b) => {
        if (a.code === 'pt-BR') return -1;
        if (b.code === 'pt-BR') return 1;
        return b.count - a.count;
      });
  });

  const batchSelectedCount = $derived.by(() => {
    let sum = 0;
    for (const opt of batchLangOptions) {
      if (batchSelectedLangs[opt.code]) sum += opt.count;
    }
    return sum;
  });

  const installedSourcesList = $derived.by(() => {
    const q = srcSearch.trim().toLowerCase();
    const rows: { pkgName: string; sourceId: string; name: string; lang: string; baseUrl: string; iconUrl: string }[] = [];
    for (const ex of installed) {
      for (const s of ex.sources) {
        if (q && !s.name.toLowerCase().includes(q) && !ex.name.toLowerCase().includes(q)) continue;
        rows.push({
          pkgName: ex.pkgName,
          sourceId: s.id,
          name: s.name,
          lang: s.lang,
          baseUrl: s.baseUrl,
          iconUrl: ex.iconUrl || '',
        });
      }
    }
    return rows;
  });

  // Load real persisted icons for all installed extensions so Fontes never falls back to a generic book icon!
  $effect(() => {
    for (const ex of installed) {
      if (sourceIconCache[ex.pkgName]) continue;
      invoke<string>('get_installed_extension_icon', { pkgName: ex.pkgName })
        .then((dataUrl) => {
          if (dataUrl) {
            sourceIconCache = { ...sourceIconCache, [ex.pkgName]: dataUrl };
          }
        })
        .catch(() => {});
    }
  });

  // Visibility & reduced-motion guard
  $effect(() => {
    const onVis = () => {
      motionPaused = document.hidden;
    };
    document.addEventListener('visibilitychange', onVis);
    const mq = window.matchMedia?.('(prefers-reduced-motion: reduce)');
    if (mq?.matches) motionPaused = true;
    const onMq = (ev: MediaQueryListEvent) => (motionPaused = ev.matches);
    mq?.addEventListener?.('change', onMq);
    return () => {
      document.removeEventListener('visibilitychange', onVis);
      mq?.removeEventListener?.('change', onMq);
    };
  });

  // Keyboard shortcuts + Mouse4/Mouse5 navigation history (Adendo §6)
  function snapshotNav() {
    return {
      activeTab,
      browseTab,
      moreSection,
      activeSourceId,
      selectedWork,
      scrollTop: scrollEl?.scrollTop ?? 0,
    };
  }

  function applyNavSnap(s: (typeof navHistory)[number]) {
    activeTab = s.activeTab;
    browseTab = s.browseTab;
    moreSection = s.moreSection;
    activeSourceId = s.activeSourceId;
    selectedWork = s.selectedWork;
    requestAnimationFrame(() => { if (scrollEl) scrollEl.scrollTop = s.scrollTop; });
  }

  function navigateBackContextual() {
    if (document.fullscreenElement) { document.exitFullscreen?.().catch(() => {}); return; }
    if (showSyncHelp) { showSyncHelp = false; return; }
    if (showTrackerModal) { showTrackerModal = false; return; }
    if (settingsModalTarget) { settingsModalTarget = null; return; }
    if (showExtMenu || showRepoModal || showBatchModal || showLangFilterModal || showYokaiOverflow) {
      showExtMenu = false;
      showRepoModal = false;
      showBatchModal = false;
      showLangFilterModal = false;
      showYokaiOverflow = false;
      return;
    }
    if (activeChapter) {
      activeChapter = null;
      readerPages = [];
      readerImgSrc = '';
      return;
    }
    if (playerOpenUrl) { playerOpenUrl = ''; playerOpenTitle = ''; return; }
    if (selectedWork) { navForward.push(snapshotNav()); selectedWork = null; return; }
    if (activeSourceId) { navForward.push(snapshotNav()); activeSourceId = ''; return; }
    if (activeTab === 'more' && moreSection !== 'root') { navForward.push(snapshotNav()); moreSection = 'root'; return; }
    const prev = navHistory.pop();
    if (prev) {
      navForward.push(snapshotNav());
      applyNavSnap(prev);
    }
  }

  function navigateForwardContextual() {
    const nxt = navForward.pop();
    if (nxt) {
      navHistory.push(snapshotNav());
      applyNavSnap(nxt);
    }
  }

  // Real Android FetchInterval.kt median calculation for Work Details hourglass
  const computedUpdateIntervalLabel = $derived.by(() => {
    if (!workChapters || workChapters.length < 2) return 'N/A';
    const dayMs = 86400_000;
    const days = Array.from(new Set(
      workChapters
        .map((c) => Number(c.dateUpload) || 0)
        .filter((d) => d > 0)
        .sort((a, b) => b - a)
        .map((d) => Math.floor(d / dayMs))
    )).slice(0, workChapters.length <= 8 ? 3 : 10);
    if (days.length < 3) return '7 dias';
    const diffs: number[] = [];
    for (let i = 0; i < days.length - 1; i++) diffs.push(Math.max(1, days[i] - days[i + 1]));
    diffs.sort((a, b) => a - b);
    const median = Math.min(28, Math.max(1, diffs[Math.floor((diffs.length - 1) / 2)]));
    return median === 1 ? '1 dia' : `${median} dias`;
  });

  $effect(() => {
    const onKey = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement | null)?.tagName;
      const inInput = tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT';
      if (e.key === 'Escape') {
        navigateBackContextual();
        return;
      }
      if (e.altKey && e.key === 'ArrowLeft') { e.preventDefault(); navigateBackContextual(); return; }
      if (e.altKey && e.key === 'ArrowRight') { e.preventDefault(); navigateForwardContextual(); return; }
      if (e.key === 'F11') {
        e.preventDefault();
        if (document.fullscreenElement) document.exitFullscreen?.().catch(() => {});
        else document.documentElement.requestFullscreen?.().catch(() => {});
        return;
      }
      if (e.ctrlKey && e.key.toLowerCase() === 'f') {
        const inp = document.querySelector<HTMLInputElement>('.search-box input');
        if (inp) { e.preventDefault(); inp.focus(); inp.select(); }
        return;
      }
      if ((e.ctrlKey && e.key.toLowerCase() === 'r') || e.key === 'F5') {
        if (selectedWork) { e.preventDefault(); openWorkDetails(selectedWork); }
        return;
      }
      if (e.ctrlKey && (e.key === '+' || e.key === '=')) {
        e.preventDefault();
        const order: UiScaleMode[] = ['100', '110', '125', '150', '175', '200'];
        const cur = uiScaleMode === 'auto' ? '100' : uiScaleMode;
        const idx = Math.min(order.length - 1, order.indexOf(cur) + 1);
        uiScaleMode = order[idx]; saveSetting('ui.scaleMode', uiScaleMode);
        return;
      }
      if (e.ctrlKey && e.key === '-') {
        e.preventDefault();
        const order: UiScaleMode[] = ['100', '110', '125', '150', '175', '200'];
        const cur = uiScaleMode === 'auto' ? '100' : uiScaleMode;
        const idx = Math.max(0, order.indexOf(cur) - 1);
        uiScaleMode = order[idx]; saveSetting('ui.scaleMode', uiScaleMode);
        return;
      }
      if (e.ctrlKey && e.key === '0') {
        e.preventDefault();
        uiScaleMode = 'auto'; saveSetting('ui.scaleMode', 'auto');
        return;
      }
      if (!inInput && activeChapter && readerPages.length > 0 && readerMode !== 'webtoon' && readerMode !== 'vertical_paged') {
        if (e.key === 'ArrowRight' || e.key === ' ') {
          e.preventDefault();
          nextReaderPage();
        }
        if (e.key === 'ArrowLeft') {
          e.preventDefault();
          prevReaderPage();
        }
      }
    };
    const onMouseUp = (e: MouseEvent) => {
      if (e.button === 3) { e.preventDefault(); navigateBackContextual(); }
      else if (e.button === 4) { e.preventDefault(); navigateForwardContextual(); }
    };
    window.addEventListener('keydown', onKey);
    window.addEventListener('mouseup', onMouseUp);
    return () => {
      window.removeEventListener('keydown', onKey);
      window.removeEventListener('mouseup', onMouseUp);
    };
  });

  // Minimal lazy startup (keeps idle PSS low!)
  $effect(() => {
    loadSetting('ui.theme', (v) => { if (v === 'obsidian' || v === 'amoled' || v === 'light') theme = v; });
    loadSetting('ui.layout', (v) => { if (['Nox', 'Yōkai', 'Tadami', 'Komikku', 'Mihon'].includes(v)) layout = v; });
    loadSetting('ui.navPosition', (v) => { if (['bottom_floating', 'top', 'left', 'right'].includes(v)) navPosition = v; });
    loadSetting('ui.navAutoHide', (v) => { if (typeof v === 'boolean') navAutoHide = v; });
    loadSetting('ui.scaleMode', (v) => { if (['auto', '100', '110', '125', '150', '175', '200'].includes(String(v))) uiScaleMode = String(v) as UiScaleMode; });
    loadSetting('ui.locale', (v) => { if (LOCALES[v as LocaleCode]) locale = v; });
    loadSetting('ui.moveHistoryToMore', (v) => { if (typeof v === 'boolean') moveHistoryToMore = v; });
    loadSetting('ui.hideFeedTab', (v) => { if (typeof v === 'boolean') { hideFeedTab = v; if (v && browseTab === 'feed') browseTab = 'sources'; } });
    loadSetting('feed.showSavedSearches', (v) => { if (typeof v === 'boolean') showSavedSearches = v; });
    loadSetting('ui.hideNovels', (v) => { if (typeof v === 'boolean') { hideNovels = v; if (v && mediaTab === 'novel') mediaTab = 'manga'; } });
    loadSetting('ui.downloadedOnly', (v) => { if (typeof v === 'boolean') downloadedOnly = v; });
    invoke<any>('get_keiyoushi_status').then((v) => (keiyoushiInfo = v)).catch(() => {});
    loadSetting('ui.incognitoMode', (v) => { if (typeof v === 'boolean') incognitoMode = v; });
    loadSetting('reader.mode', (v) => { if (['webtoon', 'rtl', 'ltr', 'vertical_paged', 'double_page'].includes(v)) readerMode = v; });
    loadSetting('reader.fit', (v) => { if (['auto', 'width', 'height', 'page', 'original'].includes(v)) readerFit = v; });
    loadSetting('reader.widthPct', (v) => { if (typeof v === 'number' && v >= 35 && v <= 100) readerWidthPct = v; });
    loadSetting('ext.enabledLangs', (v) => { if (Array.isArray(v) && v.length > 0) enabledExtLangs = v; });
    loadSetting('ext.showNsfw', (v) => { if (typeof v === 'boolean') showNsfw = v; });
    loadSetting('lib.skipDuplicates', (v) => { if (typeof v === 'boolean') skipDuplicates = v; });

    invoke<LibraryItem[]>('list_library', { contentType: null }).then((v) => (libraryItems = v)).catch(() => {});
    invoke<InstalledExt[]>('list_installed_extensions').then((v) => (installed = v)).catch(() => {});
    invoke<any>('get_app_info').then((v) => (appInfo = v)).catch(() => {});
    refreshStorage(true);
  });

  async function refreshStorage(checkOnboarding = false) {
    try {
      const st = await invoke<StorageStatusDto>('storage_get_status');
      storageStatus = st;
      if (checkOnboarding && !st.config.onboardingDone) {
        onboardDir = st.config.baseDir || st.recommendedDefaultDir;
        onboardCbz = st.config.saveAsCbz;
        showStorageOnboarding = true;
      }
      const idx = await invoke<IndexedDownloadDto[]>('storage_index_downloads');
      indexedDownloads = idx;
    } catch {}
  }

  async function completeStorageOnboarding() {
    onboardBusy = true;
    onboardErr = '';
    try {
      const st = await invoke<StorageStatusDto>('storage_complete_onboarding', {
        baseDir: onboardDir.trim(),
        saveAsCbz: onboardCbz,
      });
      storageStatus = st;
      showStorageOnboarding = false;
      notify('Pasta de armazenamento configurada com sucesso!');
      await refreshStorage(false);
    } catch (e) {
      onboardErr = typeof e === 'string' ? e : 'Diretório inválido ou sem permissão de escrita.';
    } finally {
      onboardBusy = false;
    }
  }

  async function openOfflineItem(item: IndexedDownloadDto) {
    chapterOpening = true;
    chapterError = null;
    activeChapter = { name: item.chapterName, url: item.path };
    selectedWork = { title: item.workTitle, url: item.path };
    readerPageIdx = 0;
    readerPages = [];
    try {
      const pages = await invoke<Array<{ index: number; name: string; mime: string; dataBase64: string }>>(
        'read_offline_chapter',
        { path: item.path }
      );
      readerPages = pages.map((p) => ({
        index: p.index,
        url: p.name,
        dataUrl: `data:${p.mime};base64,${p.dataBase64}`,
      }));
    } catch (e) {
      chapterError = toFriendlyError(e);
    } finally {
      chapterOpening = false;
    }
  }

  async function downloadChapterNow(ch: any) {
    const taskId = `${activeSourceId}:${ch.url}`;
    downloads = [
      { id: taskId, title: `${selectedWork?.title || 'Obra'} — ${ch.name}`, subtitle: activeSourceName, progress: 15, status: 'running' },
      ...downloads.filter((d) => d.id !== taskId),
    ];
    try {
      const res = await invoke<{ savedPath: string; pagesCount: number; isCbz: boolean }>('download_chapter_offline', {
        pkgName: activeExtPkg,
        sourceId: activeSourceId,
        sourceName: activeSourceName || 'Fonte',
        mediaType: mediaTab,
        workTitle: selectedWork?.title || 'Obra',
        chapterName: ch.name || 'Capítulo',
        chapterUrl: ch.url,
        saveAsCbz: null,
      });
      downloads = downloads.map((d) =>
        d.id === taskId ? { ...d, progress: 100, status: 'done', subtitle: `${res.pagesCount} pág(s) • ${res.savedPath}` } : d
      );
      notify(`Capítulo salvo (${res.pagesCount} pág(s))!`);
      await refreshStorage(false);
    } catch (e) {
      const msg = typeof e === 'string' ? e : 'Erro no download.';
      downloads = downloads.map((d) => (d.id === taskId ? { ...d, progress: 0, status: 'error', error: msg } : d));
      notify(msg, 'err');
    }
  }

  function loadSetting(key: string, apply: (val: any) => void) {
    invoke<string | null>('get_app_setting', { key })
      .then((raw) => {
        if (raw) {
          try {
            apply(JSON.parse(raw));
          } catch {}
        }
      })
      .catch(() => {});
  }

  function saveSetting(key: string, val: any) {
    invoke('set_app_setting', { key, valueJson: JSON.stringify(val) }).catch(() => {});
  }

  // Lazy load per tab/section
  $effect(() => {
    if (activeTab === 'browse') {
      invoke<ExtensionRepoMeta[]>('list_extension_repos', { mediaType: null })
        .then((v) => (savedRepos = v))
        .catch(() => {});
      invoke<RepoCatalog[]>('get_cached_repo_catalogs', { mediaType: null })
        .then((v) => (cachedCatalogs = v))
        .catch(() => {});
      if (mediaTab === 'anime') {
        invoke<ExternalRepo[]>('list_external_repos')
          .then((v) => (externalRepos = v))
          .catch(() => {});
      }
    } else if (activeTab === 'history' || (activeTab === 'updates' && layout === 'Yōkai')) {
      invoke<HistoryEntry[]>('list_reading_history', { contentType: null })
        .then((v) => (historyItems = v))
        .catch(() => {});
    }
  });

  function openMoreSection(sec: MoreSection) {
    moreSection = sec;
    if (sec === 'sync') {
      invoke<SyncOverview>('nox_sync_overview').then((v) => (syncInfo = v)).catch(() => {});
    } else if (sec === 'local') {
      invoke<LocalItem[]>('scan_local_folder', { customPath: null }).then((v) => (localItems = v)).catch(() => {});
      refreshStorage(false);
    } else if (sec === 'translation' && aiProviders.length === 0) {
      invoke<any[]>('list_ai_providers').then((v) => (aiProviders = v)).catch(() => {});
    } else if (sec === 'telegram') {
      invoke<any>('telegram_status').then((v) => (telegramInfo = v)).catch(() => {});
    } else if (sec === 'settings') {
      invoke<any>('get_bridge_status').then((v) => (bridgeInfo = v)).catch(() => {});
      refreshStorage(false);
    }
  }

  async function addRepository() {
    const url = newRepoUrl.trim();
    if (!url) return;
    busy = true;
    try {
      const cat = await invoke<RepoCatalog>('add_or_fetch_repo', { url, mediaType: mediaTab });
      savedRepos = await invoke<ExtensionRepoMeta[]>('list_extension_repos', { mediaType: null });
      cachedCatalogs = await invoke<RepoCatalog[]>('get_cached_repo_catalogs', { mediaType: null });
      newRepoUrl = '';
      showRepoModal = false;
      browseTab = 'extensions';
      notify(`${cat.name} (${cat.extensionCount} ${t.extensionsCount})`);
    } catch (e) {
      notify(typeof e === 'string' ? e : 'Erro ao adicionar repositório.', 'err');
    } finally {
      busy = false;
    }
  }

  async function removeRepository(url: string) {
    await invoke('remove_extension_repo', { url });
    savedRepos = await invoke<ExtensionRepoMeta[]>('list_extension_repos', { mediaType: null });
    cachedCatalogs = await invoke<RepoCatalog[]>('get_cached_repo_catalogs', { mediaType: null });
    notify('Repositório removido.');
  }

  async function refreshAllRepos() {
    if (savedRepos.length === 0) return;
    busy = true;
    try {
      for (const r of savedRepos) {
        await invoke('add_or_fetch_repo', { url: r.url, mediaType: r.mediaType || 'manga' });
      }
      cachedCatalogs = await invoke<RepoCatalog[]>('get_cached_repo_catalogs', { mediaType: null });
      savedRepos = await invoke<ExtensionRepoMeta[]>('list_extension_repos', { mediaType: null });
      notify('Repositórios atualizados.');
    } catch (e) {
      notify(typeof e === 'string' ? e : 'Falha ao atualizar.', 'err');
    } finally {
      busy = false;
    }
  }

  async function installSingleExtension(ext: RepoExtension) {
    busy = true;
    const taskId = `ext:${ext.pkgName}`;
    downloads = [
      { id: taskId, title: ext.name, subtitle: `v${ext.versionName}`, progress: 30, status: 'running' },
      ...downloads.filter((d) => d.id !== taskId),
    ];
    try {
      await invoke<InstalledExt>('install_extension', {
        repoUrl: ext.repoUrl || cachedCatalogs[0]?.repoUrl || '',
        entry: ext,
      });
      installed = await invoke<InstalledExt[]>('list_installed_extensions');
      downloads = downloads.map((d) => (d.id === taskId ? { ...d, progress: 100, status: 'done' } : d));
      notify(`${ext.name} instalada.`);
    } catch (e) {
      const msg = typeof e === 'string' ? e : 'Falha ao instalar extensão.';
      downloads = downloads.map((d) => (d.id === taskId ? { ...d, status: 'error', error: msg } : d));
      notify(msg, 'err');
    } finally {
      busy = false;
    }
  }

  async function removeSingleExtension(pkgName: string) {
    try {
      await invoke('remove_extension', { pkgName });
      installed = await invoke<InstalledExt[]>('list_installed_extensions');
      notify('Extensão removida.');
    } catch (e) {
      notify(typeof e === 'string' ? e : 'Falha ao remover.', 'err');
    }
  }

  async function runBatchInstall() {
    const queue = allExtensionsForMedia.filter((e) => {
      if (!showNsfw && e.isNsfw) return false;
      if (installedByPkg.has(e.pkgName)) return false;
      return !!batchSelectedLangs[canonicalizeLang(e.lang)];
    });
    if (queue.length === 0) return;
    batchRunning = true;
    batchCancelRequested = false;
    batchProgress = { done: 0, total: queue.length, current: '', failed: 0 };
    for (const ext of queue) {
      if (batchCancelRequested) break;
      batchProgress = { ...batchProgress, current: ext.name };
      try {
        await invoke<InstalledExt>('install_extension', {
          repoUrl: ext.repoUrl || cachedCatalogs[0]?.repoUrl || '',
          entry: ext,
        });
      } catch {
        batchProgress = { ...batchProgress, failed: batchProgress.failed + 1 };
      }
      batchProgress = { ...batchProgress, done: batchProgress.done + 1 };
    }
    installed = await invoke<InstalledExt[]>('list_installed_extensions');
    batchRunning = false;
    showBatchModal = false;
    notify(`Instalação em massa concluída (${batchProgress.done - batchProgress.failed}/${batchProgress.total}).`);
  }

  async function addExternalRepo() {
    if (!externalUrl.trim()) return;
    busy = true;
    try {
      const added = await invoke<ExternalRepo>('add_external_repo', {
        url: externalUrl.trim(),
        forcedFormat: null,
      });
      externalRepos = await invoke<ExternalRepo[]>('list_external_repos');
      externalUrl = '';
      notify(`${added.format}: ${added.name}`);
    } catch (e) {
      notify(typeof e === 'string' ? e : 'URL de repositório inválida.', 'err');
    } finally {
      busy = false;
    }
  }

  function toggleEnabledLang(code: string) {
    if (enabledExtLangs.includes(code)) {
      if (enabledExtLangs.length === 1) return;
      enabledExtLangs = enabledExtLangs.filter((l) => l !== code);
    } else {
      enabledExtLangs = [...enabledExtLangs, code];
    }
    saveSetting('ext.enabledLangs', enabledExtLangs);
  }

  async function openSource(pkgName: string, sourceId: string, name: string) {
    activeExtPkg = pkgName;
    activeSourceId = sourceId;
    activeSourceName = name;
    selectedWork = null;
    workChapters = [];
    searchResults = [];
    browseQuery = '';
    await runSourceSearch();
  }

  async function fetchCoverLazy(url: string | undefined) {
    if (!url || !activeExtPkg || !activeSourceId || coverCache[url]) return;
    try {
      const img = await invoke<any>('fetch_cover_image', {
        pkgName: activeExtPkg,
        sourceId: activeSourceId,
        url,
      });
      if (img?.dataBase64) {
        coverCache = {
          ...coverCache,
          [url]: `data:${img.mime};base64,${img.dataBase64}`,
        };
      }
    } catch {}
  }

  async function runSourceSearch() {
    if (!activeExtPkg || !activeSourceId) return;
    busy = true;
    searchLoading = true;
    searchError = null;
    try {
      const res: any = await invoke('search_manga', {
        pkgName: activeExtPkg,
        sourceId: activeSourceId,
        query: browseQuery,
        page: 1,
      });
      searchResults = res?.mangas ?? [];
      // Fetch ALL covers in gentle parallel batches (no 12-cover cap!)
      const urls = searchResults.map((m) => m.thumbnailUrl).filter((u) => u && !coverCache[u]);
      (async () => {
        for (let i = 0; i < urls.length; i += 4) {
          await Promise.all(urls.slice(i, i + 4).map((u) => fetchCoverLazy(u)));
        }
      })();
    } catch (e) {
      searchError = toFriendlyError(e);
    } finally {
      searchLoading = false;
      busy = false;
    }
  }

  async function openWorkDetails(work: any) {
    selectedWork = work;
    workSynopsisExpanded = false;
    workChapters = [];
    chaptersError = null;
    detailsLoading = true;
    busy = true;
    if (work.thumbnailUrl) fetchCoverLazy(work.thumbnailUrl);
    try {
      const details: any = await invoke('get_manga_details', {
        pkgName: activeExtPkg,
        sourceId: activeSourceId,
        mangaUrl: work.url,
        title: work.title || '',
      }).catch(() => null);
      if (details) {
        const merged: any = { ...work };
        for (const [k, v] of Object.entries(details)) {
          if (v !== '' && v !== null && v !== undefined && !(k === 'status' && v === 0 && work.status)) {
            merged[k] = v;
          }
        }
        selectedWork = merged;
        if (merged.thumbnailUrl && merged.thumbnailUrl !== work.thumbnailUrl) {
          fetchCoverLazy(merged.thumbnailUrl);
        }
      }
      const chs: any = await invoke('get_chapter_list', {
        pkgName: activeExtPkg,
        sourceId: activeSourceId,
        mangaUrl: work.url,
        title: work.title || '',
      });
      workChapters = Array.isArray(chs) ? chs : Array.isArray(chs?.chapters) ? chs.chapters : [];
    } catch (e) {
      chaptersError = toFriendlyError(e);
    } finally {
      detailsLoading = false;
      busy = false;
    }
  }

  const displayedChapters = $derived.by(() => {
    const q = chapterFilter.trim().toLowerCase();
    const list = q ? workChapters.filter((c) => (c.name || '').toLowerCase().includes(q) || (c.scanlator || '').toLowerCase().includes(q)) : [...workChapters];
    return chapterSortAsc ? list.reverse() : list;
  });

  function isInLibrary(url: string): boolean {
    return libraryItems.some((it) => it.url === url);
  }

  async function toggleFavorite(work: any) {
    const stableId = `${mediaTab}:${activeSourceId}:${work.url}`;
    if (isInLibrary(work.url)) {
      await invoke('remove_library_item', { stableId }).catch(() => {});
      libraryItems = await invoke<LibraryItem[]>('list_library', { contentType: null });
      notify('Removido da biblioteca.');
      return;
    }
    const item: LibraryItem = {
      stableId,
      contentType: mediaTab,
      sourceId: Number(activeSourceId) || 0,
      url: work.url,
      title: work.title || 'Sem título',
      author: work.author || null,
      coverUrl: coverCache[work.thumbnailUrl] || work.thumbnailUrl || null,
      category: 'Default',
      favorite: true,
      chaptersRead: 0,
      chaptersTotal: workChapters.length,
    };
    await invoke('upsert_library_item', { item });
    libraryItems = await invoke<LibraryItem[]>('list_library', { contentType: null });
    notify('Adicionado à biblioteca!');
  }

  async function openChapter(ch: any) {
    activeChapter = ch;
    readerPageIdx = 0;
    readerPages = [];
    readerImgSrc = '';
    chapterOpening = true;
    chapterError = null;
    busy = true;
    try {
      const list: any = await invoke('get_page_list', {
        pkgName: activeExtPkg,
        sourceId: activeSourceId,
        chapterUrl: ch.url,
        chapterName: ch.name || '',
      });
      readerPages = Array.isArray(list) ? list : Array.isArray(list?.pages) ? list.pages : [];
      if (!incognitoMode) {
        invoke('record_reading_history', {
          item: {
            contentType: mediaTab,
            mangaTitle: selectedWork?.title || '',
            mangaUrl: selectedWork?.url || '',
            chapterName: ch.name || '',
            chapterUrl: ch.url,
            sourcePkg: activeExtPkg,
            sourceId: activeSourceId,
            coverUrl: coverCache[selectedWork?.thumbnailUrl] || null,
            pageIndex: 0,
            readAt: new Date().toISOString(),
          },
        }).catch(() => {});
      }
    } catch (e) {
      chapterError = toFriendlyError(e);
    } finally {
      chapterOpening = false;
      busy = false;
    }
  }

  async function loadReaderPage(i: number) {
    const p = readerPages[i];
    if (!p) return;
    readerPageIdx = i;
    const img: any = await invoke('fetch_page_image', {
      pkgName: activeExtPkg,
      sourceId: activeSourceId,
      page: { index: p.index ?? i, url: p.url || '', imageUrl: p.imageUrl || '' },
    });
    readerImgSrc = `data:${img.mime};base64,${img.dataBase64}`;
  }

  async function nextReaderPage() {
    if (readerPageIdx + 1 < readerPages.length) await loadReaderPage(readerPageIdx + 1);
  }
  async function prevReaderPage() {
    if (readerPageIdx > 0) await loadReaderPage(readerPageIdx - 1);
  }

  async function openSupportLivePix() {
    try {
      await invoke('open_external_url', { url: 'https://livepix.gg/projectnox' });
    } catch (e) {
      notify('Abra https://livepix.gg/projectnox no seu navegador.', 'err');
    }
  }

  const pageTitle = $derived.by(() => {
    if (activeTab === 'library') return t.library;
    if (activeTab === 'updates') return layout === 'Yōkai' ? t.recents : t.updates;
    if (activeTab === 'history') return t.history;
    if (activeTab === 'browse') return t.browse;
    if (moreSection === 'sync') return t.syncTitle;
    if (moreSection === 'downloads') return t.downloads;
    if (moreSection === 'categories') return t.categories;
    if (moreSection === 'stats') return t.stats;
    if (moreSection === 'local') return t.localFolder;
    if (moreSection === 'telegram') return t.telegram;
    if (moreSection === 'translation') return t.translation;
    if (moreSection === 'backup') return t.backup;
    if (moreSection === 'settings') return t.settings;
    if (moreSection === 'about') return t.about;
    return t.more;
  });
</script>

<div class="app theme-{theme} layout-{layout === 'Yōkai' ? 'yokai' : layout.toLowerCase()} navpos-{navPosition}" dir={isRtl ? 'rtl' : 'ltr'}>
  <CosmicBackground {theme} paused={motionPaused} />

  <!-- Navigation Bar (Default: Android floating bottom pill; configurable: top, left, right) -->
  {#if !activeChapter && !playerOpenUrl}
    <NavigationBar
      items={visibleTabs.map((v) => ({
        ...v,
        badge: v.id === 'browse' ? updatesExtensionsFiltered.length : 0,
      }))}
      active={activeTab}
      position={navPosition}
      layoutStyle={layout}
      hidden={navHidden}
      onSelect={(id) => {
        activeTab = id;
        navHidden = false;
        if (id === 'more') moreSection = 'root';
      }}
    />
  {/if}

  <!-- Main column -->
  <main class="main-col">
    <!-- Transparent cosmic top bar -->
    <header class="topbar">
      <div class="topbar-left">
        {#if activeTab === 'more' && moreSection !== 'root'}
          <button class="icon-btn" onclick={() => (moreSection = 'root')} title="Voltar">
            <Icon name="back" size={20} />
          </button>
        {/if}
        <h1 class="page-title">{pageTitle}</h1>
        {#if activeTab === 'library' && filteredLibrary.length > 0}
          <span class="count-pill">{filteredLibrary.length}</span>
        {/if}
        {#if activeTab === 'browse' && browseTab === 'extensions' && filteredExtensions.length > 0}
          <span class="count-pill">{filteredExtensions.length}</span>
        {/if}
      </div>

      {#if activeTab === 'library' || activeTab === 'browse' || activeTab === 'updates' || activeTab === 'history'}
        <div class="media-switch" role="tablist">
          <button class="media-btn" class:selected={mediaTab === 'manga'} onclick={() => { mediaTab = 'manga'; selectedWork = null; activeSourceId = ''; }}>
            <Icon name="manga" size={16} /> <span>{t.manga}</span>
          </button>
          <button class="media-btn" class:selected={mediaTab === 'anime'} onclick={() => { mediaTab = 'anime'; selectedWork = null; activeSourceId = ''; }}>
            <Icon name="anime" size={16} /> <span>{t.anime}</span>
          </button>
          {#if !hideNovels}
            <button class="media-btn" class:selected={mediaTab === 'novel'} onclick={() => { mediaTab = 'novel'; selectedWork = null; activeSourceId = ''; }}>
              <Icon name="novel" size={16} /> <span>{t.novel}</span>
            </button>
          {/if}
        </div>
      {/if}

      <div class="topbar-actions">
        {#if activeTab === 'browse' && browseTab === 'extensions'}
          <button class="icon-btn" onclick={() => (showLangFilterModal = true)} title={t.selectedLanguages}>
            <Icon name="globe" size={20} />
          </button>
          <button class="icon-btn" onclick={() => (showExtMenu = !showExtMenu)} title="Opções">
            <Icon name="dots" size={22} />
          </button>
          {#if showExtMenu}
            <div class="dropdown-menu">
              <button class="dropdown-item" onclick={() => { showExtMenu = false; showRepoModal = true; }}>
                <Icon name="plus" size={18} /> <span>{t.manageRepos}</span>
              </button>
              <button class="dropdown-item" onclick={() => {
                showExtMenu = false;
                const init: Record<string, boolean> = {};
                for (const opt of batchLangOptions) init[opt.code] = extMatchesEnabledLangs(opt.code, enabledExtLangs);
                batchSelectedLangs = init;
                showBatchModal = true;
              }}>
                <Icon name="download" size={18} /> <span>{t.batchInstall}</span>
              </button>
              <button class="dropdown-item" onclick={() => { showExtMenu = false; refreshAllRepos(); }}>
                <Icon name="refresh" size={18} /> <span>{t.refresh}</span>
              </button>
            </div>
          {/if}
        {/if}
        {#if layout === 'Yōkai'}
          <button class="icon-btn" onclick={() => (showYokaiOverflow = true)} title={t.more}>
            <Icon name="more" size={22} />
          </button>
        {/if}
      </div>
    </header>

    <div class="content-scroll" bind:this={scrollEl} onscroll={handleContentScroll}>
      <!-- === LIBRARY === -->
      {#if activeTab === 'library'}
        <div class="toolbar-row">
          <div class="search-box">
            <Icon name="search" size={18} />
            <input type="text" placeholder={t.search} bind:value={libSearch} />
            {#if libSearch}
              <button class="icon-btn" style="width:28px;height:28px" onclick={() => (libSearch = '')}>
                <Icon name="close" size={15} />
              </button>
            {/if}
          </div>
          {#if filteredLibrary.length > 0}
            <button class="btn btn-tonal" onclick={() => { activeTab = 'more'; openMoreSection('local'); }}>
              <Icon name="folder" size={16} /> <span>{t.localFolder}</span>
            </button>
          {/if}
        </div>

        {#if filteredLibrary.length === 0}
          <div class="empty-state">
            <div class="empty-icon-ring"><Icon name="library" size={34} /></div>
            <h3>{t.noLibraryTitle}</h3>
            <p>{t.noLibraryDesc}</p>
            <div style="display:flex;gap:10px;margin-top:8px;">
              <button class="btn btn-primary" onclick={() => { activeTab = 'browse'; browseTab = 'extensions'; }}>
                <Icon name="browse" size={16} /> <span>{t.browse}</span>
              </button>
              <button class="btn btn-tonal" onclick={() => { activeTab = 'more'; openMoreSection('local'); }}>
                <Icon name="folder" size={16} /> <span>{t.localFolder}</span>
              </button>
            </div>
          </div>
        {:else}
          <div class="media-grid">
            {#each filteredLibrary as item}
              <button class="media-card" onclick={() => { selectedWork = item; activeTab = 'browse'; }}>
                <div class="cover-wrap">
                  {#if item.coverUrl}
                    <img src={item.coverUrl} alt={item.title} loading="lazy" />
                  {:else}
                    <div class="cover-fallback">{item.title.slice(0, 1).toUpperCase()}</div>
                  {/if}
                  {#if item.chaptersTotal > item.chaptersRead}
                    <span class="unread-badge">{item.chaptersTotal - item.chaptersRead}</span>
                  {/if}
                  <div class="cover-scrim">
                    <span class="cover-title">{item.title}</span>
                  </div>
                </div>
              </button>
            {/each}
          </div>
        {/if}

      <!-- === UPDATES (or Recents in Yōkai) === -->
      {:else if activeTab === 'updates'}
        {#if layout === 'Yōkai' && historyItems.length > 0}
          <div class="chapter-list">
            {#each historyItems as h}
              <div class="chapter-row">
                <div>
                  <strong>{h.mangaTitle}</strong>
                  <div style="font-size:12px;color:var(--text-dim)">{h.chapterName}</div>
                </div>
                <span style="font-size:12px;color:var(--text-dim)">{new Date(h.readAt).toLocaleDateString()}</span>
              </div>
            {/each}
          </div>
        {:else}
          <div class="empty-state">
            <div class="empty-icon-ring"><Icon name="updates" size={34} /></div>
            <h3>{t.noUpdatesTitle}</h3>
            <p>Quando seus favoritos receberem novos capítulos ou episódios, eles aparecerão aqui.</p>
          </div>
        {/if}

      <!-- === HISTORY === -->
      {:else if activeTab === 'history'}
        {#if historyItems.length === 0}
          <div class="empty-state">
            <div class="empty-icon-ring"><Icon name="history" size={34} /></div>
            <h3>{t.noHistoryTitle}</h3>
            <p>Suas leituras e episódios assistidos aparecerão automaticamente aqui.</p>
          </div>
        {:else}
          <div class="chapter-list">
            {#each historyItems as h}
              <div class="chapter-row">
                <div>
                  <strong style="font-size:14px">{h.mangaTitle}</strong>
                  <div style="font-size:12.5px;color:var(--text-dim)">{h.chapterName}</div>
                </div>
                <span style="font-size:12px;color:var(--text-dim)">{new Date(h.readAt).toLocaleString()}</span>
              </div>
            {/each}
          </div>
        {/if}

      <!-- === BROWSE === -->
      {:else if activeTab === 'browse'}
        {#if !activeSourceId}
          <div class="subtabs-bar" role="tablist">
            <button class="subtab" class:active={browseTab === 'sources'} onclick={() => (browseTab = 'sources')}>
              <Icon name="globe" size={16} /> <span>{t.sources}</span>
            </button>
            <button class="subtab" class:active={browseTab === 'extensions'} onclick={() => (browseTab = 'extensions')}>
              <Icon name="ext" size={16} /> <span>{t.extensions}</span>
            </button>
            <button class="subtab" class:active={browseTab === 'migrate'} onclick={() => (browseTab = 'migrate')}>
              <Icon name="swap" size={16} /> <span>{t.migrate}</span>
            </button>
            {#if !hideFeedTab}
              <button class="subtab" class:active={browseTab === 'feed'} onclick={() => (browseTab = 'feed')}>
                <Icon name="rss" size={16} /> <span>{t.feed}</span>
              </button>
            {/if}
          </div>
        {/if}

        {#if activeSourceId && selectedWork}
          <!-- Work Details (Android v0.4.1 centered sharp cover + cosmic bg + rich chapter list) -->
          <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:14px;flex-wrap:wrap;gap:10px">
            <button class="btn btn-ghost btn-sm" onclick={() => (selectedWork = null)}>
              <Icon name="back" size={18} /> <span>Voltar</span>
            </button>
            <button class="btn btn-tonal btn-sm" onclick={() => {
              const s = installedSourcesList.find((x) => x.sourceId === activeSourceId);
              settingsModalTarget = {
                pkgName: activeExtPkg,
                sourceId: activeSourceId,
                name: activeSourceName,
                baseUrl: s?.baseUrl || '',
              };
            }}>
              <Icon name="globe" size={16} /> <span>WebView &amp; Fonte</span>
            </button>
          </div>
          <div class="details-hero">
            {#if coverCache[selectedWork.thumbnailUrl]}
              <img class="details-cover" src={coverCache[selectedWork.thumbnailUrl]} alt={selectedWork.title} />
            {:else}
              <div class="details-cover cover-fallback">{(selectedWork.title || '?').slice(0, 1)}</div>
            {/if}
            <div class="details-info">
              <h2 class="details-title">{selectedWork.title}</h2>
              <div class="details-meta">
                {#if selectedWork.author}<span>{selectedWork.author}</span>{/if}
                {#if selectedWork.artist && selectedWork.artist !== selectedWork.author}<span>•</span><span>{selectedWork.artist}</span>{/if}
                <span>•</span><span>{activeSourceName}</span>
                {#if selectedWork.status}<span>•</span><span>{selectedWork.status === 1 ? 'Em andamento' : selectedWork.status === 2 ? 'Concluído' : selectedWork.status === 3 ? 'Licenciado' : selectedWork.status === 4 ? 'Encerrado' : selectedWork.status === 5 ? 'Cancelado' : selectedWork.status === 6 ? 'Hiato' : String(selectedWork.status)}</span>{/if}
              </div>
              <div class="details-actions">
                <button class="btn {isInLibrary(selectedWork.url) ? 'btn-accent' : 'btn-primary'}" onclick={() => toggleFavorite(selectedWork)}>
                  <Icon name={isInLibrary(selectedWork.url) ? 'heart' : 'heartOutline'} size={18} />
                  <span>{isInLibrary(selectedWork.url) ? t.inLibrary : t.favorite}</span>
                </button>
                <button class="btn btn-tonal" title="Intervalo estimado de atualização (algoritmo FetchInterval Android)" onclick={() => notify(`Intervalo estimado de atualização: ${computedUpdateIntervalLabel}`)}>
                  <Icon name="refresh" size={16} /> <span>{computedUpdateIntervalLabel}</span>
                </button>
                <button class="btn btn-tonal" onclick={() => (showTrackerModal = true)}>
                  <Icon name="stats" size={16} /> <span>Tracker</span>
                </button>
                <button class="btn btn-tonal" onclick={() => {
                  const s = installedSourcesList.find((x) => x.sourceId === activeSourceId);
                  let targetUrl = selectedWork.url || '';
                  if (targetUrl && !/^https?:\/\//i.test(targetUrl) && s?.baseUrl) {
                    targetUrl = s.baseUrl.replace(/\/$/, '') + (targetUrl.startsWith('/') ? targetUrl : '/' + targetUrl);
                  }
                  invoke('open_source_webview', {
                    sourceId: activeSourceId,
                    url: targetUrl || s?.baseUrl || '',
                    title: selectedWork.title || activeSourceName,
                    userAgent: null,
                  }).then(() => notify('WebView da obra aberta.')).catch((e) => notify(typeof e === 'string' ? e : 'URL indisponível.', 'err'));
                }}>
                  <Icon name="globe" size={16} /> <span>WebView</span>
                </button>
                {#if workChapters.length > 0}
                  <button class="btn btn-accent" onclick={() => openChapter(workChapters[workChapters.length - 1])}>
                    <Icon name="play" size={18} /> <span>{t.continueReading}</span>
                  </button>
                {/if}
                <button class="btn btn-ghost" onclick={() => openWorkDetails(selectedWork)} disabled={detailsLoading} aria-label="Atualizar obra">
                  <Icon name="refresh" size={16} />
                </button>
              </div>
              {#if selectedWork.genre}
                <div class="details-tags">
                  {#each String(selectedWork.genre).split(',').map((g) => g.trim()).filter(Boolean).slice(0, 12) as tag}
                    <span class="chip">{tag}</span>
                  {/each}
                </div>
              {/if}
              {#if selectedWork.description}
                <p class="details-synopsis">
                  {workSynopsisExpanded ? selectedWork.description : selectedWork.description.slice(0, 280) + (selectedWork.description.length > 280 ? '…' : '')}
                </p>
                {#if selectedWork.description.length > 280}
                  <button class="btn btn-ghost btn-sm" onclick={() => (workSynopsisExpanded = !workSynopsisExpanded)}>
                    {workSynopsisExpanded ? t.showLess : t.showMore}
                  </button>
                {/if}
              {/if}
            </div>
          </div>

          <div class="section-heading">
            <span>{mediaTab === 'anime' ? t.episodes : t.chapters} {!detailsLoading && !chaptersError ? `(${workChapters.length})` : ''}</span>
            <div style="display:flex;gap:8px;align-items:center">
              <input class="nox-input" style="max-width:220px;height:34px;font-size:0.86rem" placeholder="Filtrar capítulo..." bind:value={chapterFilter} />
              <button class="btn btn-ghost btn-sm" onclick={() => (chapterSortAsc = !chapterSortAsc)}>
                {chapterSortAsc ? '↑ Crescente' : '↓ Recentes'}
              </button>
            </div>
          </div>

          {#if detailsLoading}
            <StatusState mode="loading" title="Carregando obra e capítulos..." message="Aguardando resposta da fonte..." />
          {:else if chaptersError}
            <StatusState
              mode="error"
              error={chaptersError}
              onRetry={() => openWorkDetails(selectedWork)}
              onOpenWebView={() => {
                const s = installedSourcesList.find((x) => x.sourceId === activeSourceId);
                settingsModalTarget = { pkgName: activeExtPkg, sourceId: activeSourceId, name: activeSourceName, baseUrl: s?.baseUrl || '' };
              }}
              onOpenSettings={() => {
                const s = installedSourcesList.find((x) => x.sourceId === activeSourceId);
                settingsModalTarget = { pkgName: activeExtPkg, sourceId: activeSourceId, name: activeSourceName, baseUrl: s?.baseUrl || '' };
              }}
            />
          {:else if displayedChapters.length === 0}
            <StatusState mode="empty" icon="inbox" title="Nenhum capítulo disponível" message="A fonte retornou uma lista vazia para esta obra." onRetry={() => openWorkDetails(selectedWork)} />
          {:else}
            <div class="chapter-list">
              {#each displayedChapters as ch (ch.url)}
                <div class="chapter-row" style="gap:8px">
                  <button
                    style="all:unset;cursor:pointer;display:flex;flex-direction:column;gap:3px;min-width:0;flex:1"
                    onclick={() => openChapter(ch)}
                  >
                    <span style="font-weight:600;font-size:0.96rem">{ch.name}</span>
                    <span style="font-size:0.8rem;color:var(--text-dim)">
                      {[ch.scanlator, ch.dateUpload > 0 ? new Date(ch.dateUpload).toLocaleDateString() : ''].filter(Boolean).join(' • ') || 'Disponível'}
                    </span>
                  </button>
                  <button
                    class="icon-btn"
                    title="Baixar capítulo offline"
                    aria-label="Baixar capítulo offline"
                    onclick={(ev) => { ev.stopPropagation(); downloadChapterNow(ch); }}
                  >
                    <Icon name="download" size={18} />
                  </button>
                  <button class="icon-btn" aria-label="Abrir capítulo" onclick={() => openChapter(ch)}>
                    <Icon name="forward" size={18} />
                  </button>
                </div>
              {/each}
            </div>
          {/if}

        {:else if activeSourceId}
          <!-- Source search results -->
          <div class="toolbar-row">
            <button class="btn btn-ghost btn-sm" onclick={() => (activeSourceId = '')}>
              <Icon name="back" size={18} /> <span>{activeSourceName}</span>
            </button>
            <div class="search-box">
              <Icon name="search" size={18} />
              <input
                type="text"
                placeholder={t.search}
                bind:value={browseQuery}
                onkeydown={(e) => e.key === 'Enter' && runSourceSearch()}
              />
            </div>
            <button class="btn btn-primary" onclick={runSourceSearch} disabled={busy}>
              <Icon name="search" size={16} /> <span>{t.search}</span>
            </button>
            <button class="icon-btn" title="Configurações da fonte e WebView" onclick={() => {
              const s = installedSourcesList.find((x) => x.sourceId === activeSourceId);
              settingsModalTarget = { pkgName: activeExtPkg, sourceId: activeSourceId, name: activeSourceName, baseUrl: s?.baseUrl || '' };
            }}>
              <Icon name="settings" size={20} />
            </button>
          </div>
          {#if searchLoading}
            <StatusState mode="loading" title={`Pesquisando em ${activeSourceName}...`} />
          {:else if searchError}
            <StatusState
              mode="error"
              error={searchError}
              onRetry={runSourceSearch}
              onOpenWebView={() => {
                const s = installedSourcesList.find((x) => x.sourceId === activeSourceId);
                settingsModalTarget = { pkgName: activeExtPkg, sourceId: activeSourceId, name: activeSourceName, baseUrl: s?.baseUrl || '' };
              }}
              onOpenSettings={() => {
                const s = installedSourcesList.find((x) => x.sourceId === activeSourceId);
                settingsModalTarget = { pkgName: activeExtPkg, sourceId: activeSourceId, name: activeSourceName, baseUrl: s?.baseUrl || '' };
              }}
            />
          {:else if searchResults.length === 0}
            <StatusState mode="empty" icon="search" title="Nenhum resultado encontrado" message="Tente outro termo de pesquisa ou verifique a sessão na WebView." onRetry={runSourceSearch} />
          {:else}
            <div class="media-grid">
              {#each searchResults as m}
                <button class="media-card" onclick={() => openWorkDetails(m)}>
                  <div class="cover-wrap">
                    {#if coverCache[m.thumbnailUrl]}
                      <img src={coverCache[m.thumbnailUrl]} alt={m.title} loading="lazy" />
                    {:else}
                      <div class="cover-fallback">{(m.title || '?').slice(0, 1).toUpperCase()}</div>
                    {/if}
                    <div class="cover-scrim">
                      <span class="cover-title">{m.title}</span>
                    </div>
                  </div>
                </button>
              {/each}
            </div>
          {/if}

        {:else if browseTab === 'sources'}
          <div class="toolbar-row">
            <div class="search-box">
              <Icon name="search" size={18} />
              <input type="text" placeholder={t.searchSources} bind:value={srcSearch} />
            </div>
          </div>

          {#if installedSourcesList.length === 0 && !srcSearch.trim()}
            <div class="ext-grid" style="margin-bottom:14px">
              <button class="surface-card" style="display:flex;align-items:center;gap:12px;text-align:start;cursor:pointer" onclick={() => { activeTab = 'more'; openMoreSection('local'); }}>
                <div class="empty-icon-ring" style="width:42px;height:42px;margin:0">
                  <Icon name="folder" size={20} />
                </div>
                <div style="flex:1;min-width:0">
                  <div style="font-weight:600;font-size:14.5px">{t.localFolder}</div>
                  <div style="font-size:12px;color:var(--text-dim)">{t.manga}, {t.anime}, {t.novel}</div>
                </div>
                <Icon name="forward" size={18} />
              </button>
            </div>
            <div class="empty-state" style="min-height:240px">
              <div class="empty-icon-ring"><Icon name="globe" size={34} /></div>
              <h3>{t.noSourcesTitle}</h3>
              <p>{t.noSourcesDesc}</p>
              <button class="btn btn-primary" onclick={() => (browseTab = 'extensions')}>
                <Icon name="ext" size={16} /> <span>{t.extensions}</span>
              </button>
            </div>
          {:else}
            <div class="ext-grid">
              {#each installedSourcesList as src (src.sourceId)}
                <div class="surface-card" style="display:flex;align-items:center;gap:14px;padding:14px 16px">
                  <button
                    style="display:flex;align-items:center;gap:14px;flex:1;min-width:0;border:none;background:transparent;padding:0;text-align:start;color:inherit"
                    onclick={() => openSource(src.pkgName, src.sourceId, src.name)}
                  >
                    <div class="ext-icon-box" style="width:52px;height:52px;border-radius:13px;overflow:hidden;flex-shrink:0;background:linear-gradient(145deg, rgba(147,51,234,0.35), rgba(46,16,101,0.7));display:flex;align-items:center;justify-content:center">
                      {#if sourceIconCache[src.pkgName]}
                        <img src={sourceIconCache[src.pkgName]} alt={src.name} style="width:100%;height:100%;object-fit:cover" />
                      {:else}
                        <Icon name={mediaTab === 'anime' ? 'anime' : mediaTab === 'novel' ? 'novel' : 'manga'} size={24} />
                      {/if}
                    </div>
                    <div style="flex:1;min-width:0">
                      <div style="font-weight:650;font-size:1.02rem;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">{src.name}</div>
                      <div style="font-size:0.84rem;color:var(--text-dim)">{langDisplayName(src.lang)}</div>
                    </div>
                  </button>
                  <button
                    class="icon-btn"
                    title="Configurações da fonte e WebView"
                    onclick={() => (settingsModalTarget = { pkgName: src.pkgName, sourceId: src.sourceId, name: src.name, baseUrl: src.baseUrl })}
                  >
                    <Icon name="settings" size={20} />
                  </button>
                </div>
              {/each}
            </div>
          {/if}

        {:else if browseTab === 'extensions'}
          <div class="toolbar-row">
            <div class="search-box">
              <Icon name="search" size={18} />
              <input type="text" placeholder={t.searchExtensions} bind:value={extSearch} />
              {#if extSearch}
                <button class="icon-btn" style="width:28px;height:28px" onclick={() => (extSearch = '')}>
                  <Icon name="close" size={15} />
                </button>
              {/if}
            </div>
            <button class="btn btn-tonal" onclick={() => (showLangFilterModal = true)}>
              <Icon name="globe" size={16} />
              <span>{enabledExtLangs.map(langBadge).join(' · ')}</span>
            </button>
            {#if allExtensionsForMedia.length > 0 || installed.length > 0}
              <button class="btn btn-primary" onclick={() => (showRepoModal = true)}>
                <Icon name="plus" size={16} /> <span>{t.addRepo}</span>
              </button>
            {/if}
          </div>

          <!-- External audiovisual ecosystems (strictly inside Anime -> Extensions, clean & discreet!) -->
          {#if mediaTab === 'anime' && externalRepos.length > 0}
            <div class="section-heading"><span>Add-ons externos ({externalRepos.length})</span></div>
            <div class="ext-grid" style="margin-bottom:14px">
              {#each externalRepos as er}
                <div class="surface-card" style="display:flex;align-items:center;gap:12px;padding:12px 14px">
                  <div style="flex:1;min-width:0">
                    <div style="font-weight:600;font-size:14px">{er.name}</div>
                    <div style="font-size:12px;color:var(--text-dim)">{er.format} • {er.itemCount} itens</div>
                  </div>
                  {#if er.format === 'Stremio'}
                    <button class="btn btn-tonal btn-sm" onclick={async () => {
                      try {
                        const items = await invoke<any[]>('stremio_catalog', { manifestUrl: er.url, contentType: 'series', catalogId: 'top', searchQuery: null });
                        notify(`${er.name}: ${items.length} títulos carregados.`);
                        if (items.length > 0) {
                          const meta = await invoke<any>('stremio_meta', { manifestUrl: er.url, contentType: items[0].type || 'series', itemId: items[0].id });
                          if (meta?.videos?.length) {
                            const streams = await invoke<any[]>('stremio_streams', { manifestUrl: er.url, contentType: meta.type || 'series', videoId: meta.videos[0].id });
                            const playable = streams.find((s: any) => s.url && !s.is_torrent_info_hash);
                            if (playable) {
                              playerOpenUrl = playable.url;
                              playerOpenTitle = `${meta.name} — ${meta.videos[0].title}`;
                            }
                          }
                        }
                      } catch (e) { notify(typeof e === 'string' ? e : 'Erro consultando add-on Stremio.', 'err'); }
                    }}>Explorar</button>
                  {/if}
                  <button class="btn btn-danger btn-sm" onclick={async () => {
                    await invoke('remove_external_repo', { id: er.id });
                    externalRepos = await invoke<ExternalRepo[]>('list_external_repos');
                  }}>{t.remove}</button>
                </div>
              {/each}
            </div>
          {/if}

          {#if allExtensionsForMedia.length === 0 && installed.length === 0}
            <div class="empty-state">
              <div class="empty-icon-ring"><Icon name="ext" size={34} /></div>
              <h3>{t.noReposTitle}</h3>
              <p>{t.noReposDesc}</p>
              <button class="btn btn-primary" onclick={() => (showRepoModal = true)}>
                <Icon name="plus" size={16} /> <span>{t.addRepo}</span>
              </button>
            </div>
          {:else}
            {#if updatesExtensionsFiltered.length > 0}
              <div class="section-heading"><span>{t.update} ({updatesExtensionsFiltered.length})</span></div>
              <div class="ext-grid">
                {#each updatesExtensionsFiltered as ext (ext.repoUrl + ext.pkgName)}
                  <ExtensionCard
                    {ext}
                    isInstalled={true}
                    hasUpdate={true}
                    {busy}
                    installLabel={t.install}
                    updateLabel={t.update}
                    removeLabel={t.uninstall}
                    onInstall={installSingleExtension}
                    onRemove={removeSingleExtension}
                  />
                {/each}
              </div>
            {/if}

            {#if installedExtensionsFiltered.length > 0}
              <div class="section-heading"><span>{t.installed} ({installedExtensionsFiltered.length})</span></div>
              <div class="ext-grid">
                {#each installedExtensionsFiltered as ext (ext.repoUrl + ext.pkgName)}
                  <ExtensionCard
                    {ext}
                    isInstalled={true}
                    {busy}
                    installLabel={t.install}
                    updateLabel={t.update}
                    removeLabel={t.uninstall}
                    onInstall={installSingleExtension}
                    onRemove={removeSingleExtension}
                    onSettings={(e) => {
                      const s = e.sources?.[0];
                      settingsModalTarget = {
                        pkgName: e.pkgName,
                        sourceId: s?.id || '',
                        name: e.name,
                        baseUrl: s?.baseUrl || '',
                      };
                    }}
                  />
                {/each}
              </div>
            {/if}

            {#if availableExtensionsGrouped.length === 0 && installedExtensionsFiltered.length === 0}
              <div class="empty-state">
                <div class="empty-icon-ring"><Icon name="filter" size={30} /></div>
                <h3>{t.emptyExtensionsMatch}</h3>
                <button class="btn btn-tonal" onclick={() => (showLangFilterModal = true)}>
                  <Icon name="globe" size={16} /> <span>{t.selectedLanguages}</span>
                </button>
              </div>
            {:else}
              {#each availableExtensionsGrouped as group (group.lang)}
                <div class="section-heading">
                  <span>{group.label} ({group.items.length})</span>
                </div>
                <div class="ext-grid">
                  {#each group.items as ext (ext.repoUrl + ext.pkgName)}
                    <ExtensionCard
                      {ext}
                      isInstalled={false}
                      {busy}
                      installLabel={t.install}
                      updateLabel={t.update}
                      removeLabel={t.uninstall}
                      onInstall={installSingleExtension}
                      onRemove={removeSingleExtension}
                    />
                  {/each}
                </div>
              {/each}
              {#if hiddenNsfwCount > 0}
                <div style="text-align:center;margin-top:20px;font-size:0.86rem;color:var(--text-dim)">
                  {hiddenNsfwCount} extensão(ões) +18 ocultas pelo filtro de conteúdo adulto.
                </div>
              {/if}
            {/if}
          {/if}

        {:else if browseTab === 'migrate'}
          <div class="empty-state">
            <div class="empty-icon-ring"><Icon name="swap" size={32} /></div>
            <h3>{t.migrate}</h3>
            <p>Adicione obras à sua biblioteca para migrá-las entre fontes mantendo histórico e progresso.</p>
          </div>

        {:else if browseTab === 'feed'}
          <div class="empty-state">
            <div class="empty-icon-ring"><Icon name="rss" size={32} /></div>
            <h3>{t.feed}</h3>
            <p>Configure fontes salvas para acompanhar lançamentos recentes em um único lugar.</p>
          </div>
        {/if}

      <!-- === MORE === -->
      {:else if activeTab === 'more'}
        <div class="more-wrap">
          {#if moreSection === 'root'}
            <div class="more-header">
              <img src="/nox-logo.png" alt="Project Nox" class="more-logo" />
              <div style="font-size:1.35rem;font-weight:800;letter-spacing:-0.01em">Project Nox</div>
              <span class="more-ver-pill">v{appInfo.version}</span>
            </div>

            <!-- Group 1: Quick Modes (exact Android v0.4.0 switches) -->
            <div class="more-group-card">
              <div class="pref-row">
                <span class="pref-icon"><Icon name="download" size={24} /></span>
                <span class="pref-copy">
                  <span class="pref-title">Somente baixados</span>
                  <span class="pref-sub">Filtra a biblioteca para exibir apenas obras disponíveis offline</span>
                </span>
                <button
                  aria-label="Somente baixados"
                  class="nox-switch"
                  class:on={downloadedOnly}
                  onclick={() => { downloadedOnly = !downloadedOnly; saveSetting('ui.downloadedOnly', downloadedOnly); }}
                ></button>
              </div>
              <div class="pref-row">
                <span class="pref-icon"><Icon name="shield" size={24} /></span>
                <span class="pref-copy">
                  <span class="pref-title">Modo anônimo</span>
                  <span class="pref-sub">Suspende o registro de histórico e presença externa enquanto ativo</span>
                </span>
                <button
                  aria-label="Modo anônimo"
                  class="nox-switch"
                  class:on={incognitoMode}
                  onclick={() => { incognitoMode = !incognitoMode; saveSetting('ui.incognitoMode', incognitoMode); }}
                ></button>
              </div>
            </div>

            <div class="pref-divider"></div>

            <!-- Group 2: Management (exact Android v0.4.0 + Sincronização between Categorias and Estatísticas) -->
            <div class="more-group-card">
              {#if moveHistoryToMore}
                <button class="pref-row" onclick={() => { activeTab = 'history'; }}>
                  <span class="pref-icon"><Icon name="history" size={24} /></span>
                  <span class="pref-copy"><span class="pref-title">{t.history}</span></span>
                </button>
              {/if}
              <button class="pref-row" onclick={() => openMoreSection('downloads')}>
                <span class="pref-icon"><Icon name="download" size={24} /></span>
                <span class="pref-copy">
                  <span class="pref-title">{t.downloads}</span>
                  <span class="pref-sub">{downloads.length} itens na fila</span>
                </span>
              </button>
              <button class="pref-row" onclick={() => openMoreSection('categories')}>
                <span class="pref-icon"><Icon name="label" size={24} /></span>
                <span class="pref-copy"><span class="pref-title">{t.categories}</span></span>
              </button>
              <button class="pref-row highlight" onclick={() => openMoreSection('sync')}>
                <span class="pref-icon"><Icon name="sync" size={24} /></span>
                <span class="pref-copy">
                  <span class="pref-title">Sincronização entre dispositivos</span>
                  <span class="pref-sub">Sincronize sua biblioteca e progresso entre Android, Linux e Windows na mesma rede.</span>
                </span>
                <Icon name="forward" size={18} />
              </button>
              <button class="pref-row" onclick={() => openMoreSection('stats')}>
                <span class="pref-icon"><Icon name="stats" size={24} /></span>
                <span class="pref-copy"><span class="pref-title">{t.stats}</span></span>
              </button>
              <button class="pref-row" onclick={() => { openMoreSection('settings'); settingsOpenTab = 'data'; }}>
                <span class="pref-icon"><Icon name="storage" size={24} /></span>
                <span class="pref-copy">
                  <span class="pref-title">Dados e armazenamento</span>
                  <span class="pref-sub">Pasta local, backup e restauração</span>
                </span>
              </button>
            </div>

            <div class="pref-divider"></div>

            <!-- Group 3: Settings & Info (exact Android v0.4.0) -->
            <div class="more-group-card">
              <button class="pref-row" onclick={() => openMoreSection('settings')}>
                <span class="pref-icon"><Icon name="settings" size={24} /></span>
                <span class="pref-copy">
                  <span class="pref-title">{t.settings}</span>
                  <span class="pref-sub">Aparência, barra de navegação, Telegram, tradução</span>
                </span>
                <Icon name="forward" size={18} />
              </button>
              <button class="pref-row highlight" onclick={openSupportLivePix}>
                <span class="pref-icon"><Icon name="support" size={24} /></span>
                <span class="pref-copy">
                  <span class="pref-title">{t.support}</span>
                  <span class="pref-sub">{t.supportSubtitle}</span>
                </span>
                <Icon name="external" size={18} />
              </button>
              <button class="pref-row" onclick={() => openMoreSection('about')}>
                <span class="pref-icon"><Icon name="info" size={24} /></span>
                <span class="pref-copy">
                  <span class="pref-title">{t.about}</span>
                  <span class="pref-sub">Project Nox v{appInfo.version}</span>
                </span>
              </button>
            </div>

          {:else if moreSection === 'sync'}
            <div class="surface-card" style="display:flex;flex-direction:column;gap:14px">
              <div style="display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px">
                <div>
                  <div style="font-size:13.5px;color:var(--text-muted)">{t.syncSubtitle}</div>
                </div>
                <button class="btn btn-tonal" onclick={async () => {
                  syncInfo = await invoke<SyncOverview>('nox_sync_renew_code');
                }}>
                  <Icon name="refresh" size={16} /> <span>{t.renewCode}</span>
                </button>
              </div>
              {#if syncInfo}
                <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:12px">
                  <div class="surface-card" style="padding:12px">
                    <div style="font-size:12px;color:var(--text-dim)">{t.pairCode}</div>
                    <div style="display:flex;align-items:center;justify-content:space-between;gap:8px">
                      <div style="font-size:26px;font-weight:800;letter-spacing:0.14em;color:var(--accent)">{syncInfo.pairingCode}</div>
                      <button class="btn btn-ghost btn-sm" onclick={() => { navigator.clipboard?.writeText(syncInfo!.pairingCode); notify('Código copiado!'); }}>Copiar</button>
                    </div>
                  </div>
                  <div class="surface-card" style="padding:12px">
                    <div style="font-size:12px;color:var(--text-dim)">Endereço na rede</div>
                    <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;margin-top:6px">
                      <div style="font-size:14px;font-weight:600">{syncInfo.lanIps[0] ?? '127.0.0.1'}:{syncInfo.listenPort}</div>
                      <button class="btn btn-ghost btn-sm" onclick={() => { navigator.clipboard?.writeText(`${syncInfo!.lanIps[0] ?? '127.0.0.1'}:${syncInfo!.listenPort}`); notify('Endereço copiado!'); }}>Copiar</button>
                    </div>
                  </div>
                  <div class="surface-card" style="padding:12px">
                    <div style="font-size:12px;color:var(--text-dim)">Alterações pendentes</div>
                    <div style="font-size:22px;font-weight:700;margin-top:4px">{syncInfo.pendingOutbox}</div>
                  </div>
                </div>
                <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
                  <button class="btn btn-primary" onclick={async () => {
                    lanPeers = await invoke<any[]>('nox_sync_scan_lan').catch(() => []);
                  }}>
                    <Icon name="search" size={16} /> <span>{t.scanLan}</span>
                  </button>
                  <button class="btn btn-tonal" onclick={async () => {
                    syncSnapshots = await invoke<typeof syncSnapshots>('nox_sync_list_snapshots').catch(() => []);
                  }}>Cópias de segurança ({syncSnapshots.length})</button>
                  <button class="btn btn-tonal" onclick={() => (syncModalOpen = !syncModalOpen)}>
                    Configurar primeira sincronização
                  </button>
                  <button class="icon-btn" title="Ajuda do Nox Sync" aria-label="Ajuda do Nox Sync" onclick={() => (showSyncHelp = true)}>
                    <Icon name="info" size={18} />
                  </button>
                  <span style="font-size:13px;color:var(--text-dim)">{lanPeers.length} encontrados</span>
                </div>
                <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
                  <input class="nox-input" placeholder="IP (ex: 192.168.1.50)" bind:value={pairHost} style="flex:2;min-width:140px" />
                  <input class="nox-input" placeholder="Porta" bind:value={pairPort} style="width:90px" />
                  <input class="nox-input" placeholder="Código alfanumérico" bind:value={pairInputCode} style="width:170px" />
                  <button class="btn btn-accent btn-sm" onclick={async () => {
                    try {
                      await invoke('nox_sync_pair_peer', { host: pairHost.trim(), port: parseInt(pairPort, 10) || 49210, code: pairInputCode.trim() });
                      syncInfo = await invoke<SyncOverview>('nox_sync_overview');
                      notify('Dispositivo pareado com sucesso (PAKE + Ed25519)!');
                    } catch (e) { notify(typeof e === 'string' ? e : 'Erro no pareamento.', 'err'); }
                  }}>Parear IP</button>
                </div>
                {#if syncModalOpen}
                  <div class="surface-card" style="padding:14px;border:1px solid var(--accent);display:flex;flex-direction:column;gap:10px">
                    <strong>Decisão bilateral da 1ª sincronização (trava contra divergência)</strong>
                    <div style="display:flex;gap:10px;flex-wrap:wrap;align-items:center">
                      <label style="font-size:13px">Este PC:
                        <select class="nox-select" bind:value={syncLocalChoice}>
                          <option value="local">Manter este PC</option>
                          <option value="remote">Usar o outro dispositivo</option>
                          <option value="merge">Unificar ambos</option>
                        </select>
                      </label>
                      <label style="font-size:13px">Par remoto:
                        <select class="nox-select" bind:value={syncRemoteChoice}>
                          <option value="local">Usar este PC</option>
                          <option value="remote">Manter o outro dispositivo</option>
                          <option value="merge">Unificar ambos</option>
                        </select>
                      </label>
                      <button class="btn btn-primary btn-sm" onclick={async () => {
                        try {
                          const r = await invoke<any>('nox_sync_submit_first_choice', { localChoice: syncLocalChoice, remoteChoice: syncRemoteChoice });
                          syncDecisionMsg = r.agreed
                            ? `Acordo confirmado (${r.resolution})! Snapshot pré-sync: ${r.snapshotId}`
                            : `TRAVADO POR DIVERGÊNCIA: os dois lados escolheram opções diferentes. Snapshot salvo: ${r.snapshotId}`;
                        } catch (e) { syncDecisionMsg = String(e); }
                      }}>Validar acordo</button>
                    </div>
                    {#if syncDecisionMsg}
                      <div style="font-size:13px;color:var(--accent)">{syncDecisionMsg}</div>
                    {/if}
                  </div>
                {/if}
                {#if syncSnapshots.length > 0}
                  <div class="chapter-list">
                    {#each syncSnapshots as sn}
                      <div class="chapter-row">
                        <span style="font-size:13px">{sn.snapshotId} ({Math.round(sn.sizeBytes / 1024)} KB)</span>
                        <button class="btn btn-tonal btn-sm" onclick={async () => {
                          await invoke('nox_sync_restore_snapshot', { snapshotId: sn.snapshotId });
                          notify(`Snapshot ${sn.snapshotId} restaurado!`);
                        }}>Restaurar</button>
                      </div>
                    {/each}
                  </div>
                {/if}
                <div class="section-heading"><span>{t.pairedDevices}</span></div>
                {#if syncInfo.trustedPeers.length === 0}
                  <p style="margin:0;color:var(--text-dim);font-size:13.5px">{t.noPairedDevices}</p>
                {:else}
                  {#each syncInfo.trustedPeers as peer}
                    <div class="chapter-row">
                      <div>
                        <strong>{peer.displayName}</strong>
                        <div style="font-size:12px;color:var(--text-dim)">{peer.platform} • {peer.lastHost}:{peer.lastPort}</div>
                      </div>
                      {#if !peer.revoked}
                        <button class="btn btn-danger btn-sm" onclick={async () => {
                          await invoke('nox_sync_revoke_peer', { deviceId: peer.deviceId });
                          syncInfo = await invoke<SyncOverview>('nox_sync_overview');
                        }}>{t.revoke}</button>
                      {/if}
                    </div>
                  {/each}
                {/if}
              {/if}
            </div>

          {:else if moreSection === 'downloads'}
            {#if downloads.length === 0}
              <div class="empty-state">
                <div class="empty-icon-ring"><Icon name="download" size={32} /></div>
                <h3>Fila vazia</h3>
                <p>Extensões, capítulos e episódios em download aparecerão aqui.</p>
              </div>
            {:else}
              <div class="chapter-list">
                {#each downloads as d}
                  <div class="chapter-row">
                    <div>
                      <strong>{d.title}</strong>
                      <div style="font-size:12px;color:var(--text-dim)">{d.error || d.subtitle}</div>
                    </div>
                    <span class="count-pill">{d.status === 'done' ? 'Concluído' : d.status === 'error' ? 'Erro' : `${d.progress}%`}</span>
                  </div>
                {/each}
              </div>
            {/if}

          {:else if moreSection === 'categories'}
            <div class="surface-card">
              <h3 style="margin-top:0">{t.categories}</h3>
              <div class="chapter-row"><span>Padrão</span><span class="count-pill">{libraryItems.length}</span></div>
            </div>

          {:else if moreSection === 'stats'}
            <div class="ext-grid">
              <div class="surface-card"><div style="font-size:12px;color:var(--text-dim)">Obras na biblioteca</div><div style="font-size:28px;font-weight:800;color:var(--accent)">{libraryItems.length}</div></div>
              <div class="surface-card"><div style="font-size:12px;color:var(--text-dim)">Extensões instaladas</div><div style="font-size:28px;font-weight:800">{installed.length}</div></div>
              <div class="surface-card"><div style="font-size:12px;color:var(--text-dim)">Itens no histórico</div><div style="font-size:28px;font-weight:800">{historyItems.length}</div></div>
            </div>

          {:else if moreSection === 'local'}
            <StoragePanel
              status={storageStatus}
              indexed={indexedDownloads}
              onRefresh={() => refreshStorage(false)}
              onOpenOffline={openOfflineItem}
              onNotify={(m, k) => notify(m, k === 'err' ? 'err' : 'ok')}
            />
            <div class="surface-card" style="padding:18px;margin-top:14px">
              <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;margin-bottom:10px">
                <h3 style="margin:0">Arquivos na pasta local ({localItems.length})</h3>
                <button class="btn btn-tonal btn-sm" onclick={async () => {
                  localItems = await invoke<LocalItem[]>('scan_local_folder', { customPath: null });
                  notify(`${localItems.length} arquivos locais encontrados.`);
                }}>
                  <Icon name="refresh" size={14} /> <span>Atualizar</span>
                </button>
              </div>
              {#if localItems.length === 0}
                <div style="font-size:0.86rem;color:var(--text-dim)">Coloque arquivos CBZ, EPUB, MP4 ou MKV em local/, localanime/ ou localnovel/.</div>
              {:else}
                <div class="chapter-list">
                  {#each localItems as item}
                    <div class="chapter-row">
                      <div>
                        <strong>{item.title}</strong>
                        <div style="font-size:12px;color:var(--text-dim)">{item.kind} • {item.format.toUpperCase()}</div>
                      </div>
                      {#if item.format === 'mp4' || item.format === 'mkv' || item.format === 'webm'}
                        <button class="btn btn-accent btn-sm" onclick={() => {
                          playerOpenUrl = item.path;
                          playerOpenTitle = item.title;
                        }}>
                          <Icon name="play" size={14} /> <span>Reproduzir</span>
                        </button>
                      {/if}
                    </div>
                  {/each}
                </div>
              {/if}
            </div>

          {:else if moreSection === 'telegram'}
            <div class="surface-card" style="display:flex;flex-direction:column;gap:10px">
              <h3 style="margin:0">{t.telegram}</h3>
              <p style="margin:0;color:var(--text-muted);font-size:0.94rem">
                {telegramInfo?.detail ?? 'Conecte sua conta Telegram para backup automático em nuvem e acesso a canais.'}
              </p>
            </div>

          {:else if moreSection === 'translation'}
            <div class="surface-card" style="display:flex;flex-direction:column;gap:12px">
              <h3 style="margin:0">{t.smartLangTitle}</h3>
              <textarea class="nox-textarea" rows="3" bind:value={sampleLangText}></textarea>
              <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
                <select class="nox-select" bind:value={targetLangCode}>
                  {#each LOCALE_LIST as loc}
                    <option value={loc.code}>{loc.label}</option>
                  {/each}
                </select>
                <button class="btn btn-primary" onclick={async () => {
                  langVerdict = await invoke('detect_language_smart', { sampleText: sampleLangText, targetLang: targetLangCode });
                }}>
                  <Icon name="translate" size={16} /> <span>{t.smartLangCheck}</span>
                </button>
              </div>
              {#if langVerdict}
                {@const skipped = langVerdict.decision === 'SKIPPED_SAME_LANGUAGE'}
                <div class="surface-card" style="padding:12px;border-color:{skipped ? 'var(--ok)' : 'var(--accent)'}">
                  <strong>{skipped ? t.skippedSameLang : t.shouldTranslate}</strong>
                  <div style="font-size:0.84rem;color:var(--text-dim);margin-top:4px">
                    Idioma detectado: {langVerdict.detectedLang} (confiança {Math.round((langVerdict.confidence ?? 0) * 100)}%)
                  </div>
                </div>
              {/if}
            </div>

          {:else if moreSection === 'backup'}
            <div class="surface-card">
              <h3 style="margin-top:0">{t.backup}</h3>
              <p style="color:var(--text-muted);font-size:14px">Exporte e valide arquivos de backup compatíveis com Project Nox Android.</p>
            </div>

          {:else if moreSection === 'settings'}
            <div class="subtabs-bar">
              <button class="subtab" class:active={settingsOpenTab === 'appearance'} onclick={() => (settingsOpenTab = 'appearance')}>{t.appearance}</button>
              <button class="subtab" class:active={settingsOpenTab === 'library'} onclick={() => (settingsOpenTab = 'library')}>{t.library}</button>
              <button class="subtab" class:active={settingsOpenTab === 'reader'} onclick={() => (settingsOpenTab = 'reader')}>Leitor &amp; Player</button>
              <button class="subtab" class:active={settingsOpenTab === 'telegram'} onclick={() => { settingsOpenTab = 'telegram'; invoke<any>('telegram_status').then((v) => (telegramInfo = v)).catch(() => {}); }}>Telegram</button>
              <button class="subtab" class:active={settingsOpenTab === 'translation'} onclick={() => { settingsOpenTab = 'translation'; if (aiProviders.length === 0) invoke<any[]>('list_ai_providers').then((v) => (aiProviders = v)).catch(() => {}); }}>Traduções</button>
              <button class="subtab" class:active={settingsOpenTab === 'data'} onclick={() => { settingsOpenTab = 'data'; invoke<LocalItem[]>('scan_local_folder', { customPath: null }).then((v) => (localItems = v)).catch(() => {}); }}>Dados</button>
              <button class="subtab" class:active={settingsOpenTab === 'updates'} onclick={() => (settingsOpenTab = 'updates')}>Atualizações</button>
              <button class="subtab" class:active={settingsOpenTab === 'advanced'} onclick={() => (settingsOpenTab = 'advanced')}>{t.diagnostics}</button>
            </div>

            {#if settingsOpenTab === 'appearance'}
              <div class="surface-card" style="display:flex;flex-direction:column;gap:18px;padding:20px">
                <div>
                  <div style="font-weight:700;margin-bottom:8px">{t.theme}</div>
                  <div class="chip-row">
                    <button class="chip" class:active={theme === 'amoled'} onclick={() => { theme = 'amoled'; saveSetting('ui.theme', theme); }}>{t.amoledBlack} (Padrão)</button>
                    <button class="chip" class:active={theme === 'obsidian'} onclick={() => { theme = 'obsidian'; saveSetting('ui.theme', theme); }}>{t.obsidianPurple}</button>
                    <button class="chip" class:active={theme === 'light'} onclick={() => { theme = 'light'; saveSetting('ui.theme', theme); }}>{t.lightTheme}</button>
                  </div>
                </div>
                <div>
                  <div style="font-weight:700;margin-bottom:8px">Posição da barra de navegação (exclusivo deste dispositivo)</div>
                  <div class="chip-row">
                    {#each [
                      ['bottom_floating', 'Inferior flutuante (Padrão)'],
                      ['top', 'Superior'],
                      ['left', 'Lateral esquerda'],
                      ['right', 'Lateral direita'],
                    ] as [pos, lbl]}
                      <button class="chip" class:active={navPosition === pos} onclick={() => { navPosition = pos as NavPosition; navHidden = false; saveSetting('ui.navPosition', navPosition); }}>{lbl}</button>
                    {/each}
                  </div>
                </div>
                <div style="display:flex;align-items:center;justify-content:space-between;gap:12px">
                  <span>Ocultar barra automaticamente ao rolar para baixo</span>
                  <button aria-label="Ocultação automática da barra" class="nox-switch" class:on={navAutoHide} onclick={() => { navAutoHide = !navAutoHide; if (!navAutoHide) navHidden = false; saveSetting('ui.navAutoHide', navAutoHide); }}></button>
                </div>
                <div>
                  <div style="font-weight:700;margin-bottom:8px">Escala da interface ({Math.round(effectiveUiScale * 100)}%)</div>
                  <div class="chip-row">
                    {#each ['auto', '100', '110', '125', '150', '175', '200'] as sc}
                      <button class="chip" class:active={uiScaleMode === sc} onclick={() => { uiScaleMode = sc as UiScaleMode; saveSetting('ui.scaleMode', uiScaleMode); }}>{sc === 'auto' ? 'Automático' : `${sc}%`}</button>
                    {/each}
                  </div>
                </div>
                <div>
                  <div style="font-weight:700;margin-bottom:8px">{t.layout}</div>
                  <div class="chip-row">
                    {#each ['Nox', 'Yōkai', 'Tadami', 'Komikku', 'Mihon'] as LayoutStyle[] as ly}
                      <button class="chip" class:active={layout === ly} onclick={() => { layout = ly; saveSetting('ui.layout', ly); }}>{ly}</button>
                    {/each}
                  </div>
                </div>
                <div>
                  <div style="font-weight:700;margin-bottom:8px">{t.language}</div>
                  <select class="nox-select" bind:value={locale} onchange={() => saveSetting('ui.locale', locale)}>
                    {#each LOCALE_LIST as loc}
                      <option value={loc.code}>{loc.label}</option>
                    {/each}
                  </select>
                </div>
                <div style="display:flex;align-items:center;justify-content:space-between">
                  <span>Mover Histórico para Mais</span>
                  <button aria-label="Mover Histórico para Mais" class="nox-switch" class:on={moveHistoryToMore} onclick={() => { moveHistoryToMore = !moveHistoryToMore; saveSetting('ui.moveHistoryToMore', moveHistoryToMore); }}></button>
                </div>
              </div>

            {:else if settingsOpenTab === 'telegram'}
              <div class="surface-card" style="display:flex;flex-direction:column;gap:14px;padding:20px">
                <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
                  <h3 style="margin:0">{t.telegram}</h3>
                  <span class="count-pill">{telegramInfo?.libraryLoaded ? `TDLib ${telegramInfo.tdlibVersion}` : 'TDLib indisponível'}</span>
                </div>
                <p style="margin:0;color:var(--text-muted);font-size:0.94rem">
                  {telegramInfo?.detail ?? 'Configure a integração TDLib oficial para Telegram Nuvem e Telegram Extensão.'}
                </p>
                <div style="display:grid;grid-template-columns:1fr 2fr;gap:10px">
                  <input class="nox-input" placeholder="API ID" bind:value={tgApiId} />
                  <input class="nox-input" type="password" placeholder="API Hash" bind:value={tgApiHash} />
                </div>
                <div style="display:flex;gap:8px;flex-wrap:wrap">
                  <button class="btn btn-primary btn-sm" onclick={async () => {
                    const idNum = parseInt(tgApiId, 10);
                    if (!Number.isFinite(idNum) || !tgApiHash.trim()) {
                      tgStatusMsg = 'Informe API ID numérico e API Hash.';
                      return;
                    }
                    try {
                      await invoke('save_api_secret', { key: 'telegram_api_id', value: String(idNum) });
                      await invoke('save_api_secret', { key: 'telegram_api_hash', value: tgApiHash.trim() });
                      await invoke('telegram_start_session', { apiId: idNum, apiHash: tgApiHash.trim() });
                      telegramInfo = await invoke<any>('telegram_status');
                      tgStatusMsg = 'Sessão TDLib inicializada localmente.';
                    } catch (e) {
                      tgStatusMsg = typeof e === 'string' ? e : 'Erro iniciando TDLib.';
                    }
                  }}>Conectar TDLib</button>
                  <button class="btn btn-tonal btn-sm" onclick={async () => {
                    try {
                      await invoke('telegram_send', { request: { '@type': 'requestQrCodeAuthentication', other_user_ids: [] } });
                      const ev = await invoke<any>('telegram_poll', { timeoutMs: 1200 });
                      tgStatusMsg = ev ? `Evento TDLib: ${ev['@type']}` : 'Aguardando resposta QR do Telegram.';
                    } catch (e) { tgStatusMsg = typeof e === 'string' ? e : 'Erro no fluxo QR.'; }
                  }}>Login via QR</button>
                  <select class="nox-select" bind:value={tgUploadMode}>
                    <option value="original">Upload: Original</option>
                    <option value="translated">Upload: Traduzido</option>
                    <option value="both">Upload: Ambos</option>
                    <option value="translatedWhenAuto">Upload: Traduzido quando Auto</option>
                  </select>
                </div>
                <div style="display:flex;gap:8px;flex-wrap:wrap">
                  <input class="nox-input" placeholder="+55..." bind:value={tgPhone} style="max-width:170px" />
                  <button class="btn btn-tonal btn-sm" onclick={async () => {
                    try { await invoke('telegram_send', { request: { '@type': 'setAuthenticationPhoneNumber', phone_number: tgPhone.trim() } }); tgStatusMsg = 'Telefone enviado à TDLib.'; } catch (e) { tgStatusMsg = String(e); }
                  }}>Enviar telefone</button>
                  <input class="nox-input" placeholder="Código" bind:value={tgCode} style="max-width:120px" />
                  <button class="btn btn-tonal btn-sm" onclick={async () => {
                    try { await invoke('telegram_send', { request: { '@type': 'checkAuthenticationCode', code: tgCode.trim() } }); tgStatusMsg = 'Código enviado.'; } catch (e) { tgStatusMsg = String(e); }
                  }}>Validar código</button>
                  <input class="nox-input" type="password" placeholder="Senha 2FA" bind:value={tgPassword} style="max-width:150px" />
                  <button class="btn btn-tonal btn-sm" onclick={async () => {
                    try { await invoke('telegram_send', { request: { '@type': 'checkAuthenticationPassword', password: tgPassword } }); tgStatusMsg = 'Senha 2FA enviada.'; } catch (e) { tgStatusMsg = String(e); }
                  }}>Confirmar 2FA</button>
                </div>
                {#if tgStatusMsg}
                  <div style="font-size:0.86rem;color:var(--accent)">{tgStatusMsg}</div>
                {/if}
              </div>

            {:else if settingsOpenTab === 'translation'}
              <div class="surface-card" style="display:flex;flex-direction:column;gap:14px;padding:20px">
                <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
                  <h3 style="margin:0">{t.translation}</h3>
                  <button class="btn btn-tonal btn-sm" onclick={async () => { ocrProbe = await invoke('ocr_probe'); }}>
                    Verificar PP-OCRv6
                  </button>
                </div>
                {#if ocrProbe}
                  <div class="surface-card" style="padding:10px;border-color:{ocrProbe.ready ? 'var(--ok)' : 'var(--err)'}">
                    <strong>{ocrProbe.backend}</strong>
                    <div style="font-size:0.82rem;color:var(--text-dim)">{ocrProbe.detail}</div>
                  </div>
                {/if}
                <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
                  <select class="nox-select" bind:value={trApiProvider}>
                    {#each aiProviders as p}
                      <option value={p.id}>{p.name}</option>
                    {/each}
                    {#if aiProviders.length === 0}
                      <option value="openai">OpenAI</option>
                      <option value="openrouter">OpenRouter</option>
                      <option value="gemini">Google Gemini</option>
                      <option value="anthropic">Anthropic</option>
                    {/if}
                  </select>
                  <input class="nox-input" type="password" placeholder="API Key (salva localmente no cofre seguro)" bind:value={trApiKeyInput} style="flex:1;min-width:200px" />
                  <button class="btn btn-primary btn-sm" onclick={async () => {
                    if (!trApiKeyInput.trim()) return;
                    await invoke('save_api_secret', { key: `tr_${trApiProvider}_key`, value: trApiKeyInput.trim() });
                    trApiKeyInput = '';
                    notify(`Chave salva localmente para ${trApiProvider}.`);
                  }}>Salvar chave</button>
                </div>
                <div>
                  <div style="font-size:0.85rem;color:var(--text-dim);margin-bottom:4px">Glossário de termos (JSON)</div>
                  <textarea class="nox-textarea" rows="2" bind:value={trGlossaryJson}></textarea>
                </div>
                <p style="margin:0;color:var(--text-muted);font-size:0.92rem">{t.smartLangTitle}</p>
                <textarea class="nox-textarea" rows="3" bind:value={sampleLangText}></textarea>
                <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
                  <select class="nox-select" bind:value={targetLangCode}>
                    {#each LOCALE_LIST as loc}
                      <option value={loc.code}>{loc.label}</option>
                    {/each}
                  </select>
                  <button class="btn btn-primary" onclick={async () => {
                    langVerdict = await invoke('detect_language_smart', { sampleText: sampleLangText, targetLang: targetLangCode });
                  }}>
                    <Icon name="translate" size={16} /> <span>{t.smartLangCheck}</span>
                  </button>
                </div>
                {#if langVerdict}
                  {@const skipped = langVerdict.decision === 'SKIPPED_SAME_LANGUAGE'}
                  <div class="surface-card" style="padding:12px;border-color:{skipped ? 'var(--ok)' : 'var(--accent)'}">
                    <strong>{skipped ? t.skippedSameLang : t.shouldTranslate}</strong>
                    <div style="font-size:0.84rem;color:var(--text-dim);margin-top:4px">
                      Idioma detectado: {langVerdict.detectedLang} (confiança {Math.round((langVerdict.confidence ?? 0) * 100)}%)
                    </div>
                  </div>
                {/if}
              </div>

            {:else if settingsOpenTab === 'data'}
              <StoragePanel
                status={storageStatus}
                indexed={indexedDownloads}
                onRefresh={() => refreshStorage(false)}
                onOpenOffline={openOfflineItem}
                onNotify={(m, k) => notify(m, k === 'err' ? 'err' : 'ok')}
              />
              <div class="surface-card" style="padding:18px;margin-top:14px">
                <h3 style="margin:0 0 4px">{t.backup}</h3>
                <p style="margin:0;color:var(--text-muted);font-size:0.9rem">Compatível com backups .tachibk do Project Nox Android.</p>
              </div>

            {:else if settingsOpenTab === 'library'}
              <div class="surface-card" style="display:flex;flex-direction:column;gap:14px">
                <div style="display:flex;align-items:center;justify-content:space-between">
                  <span>{t.hideDuplicates}</span>
                  <button aria-label={t.hideDuplicates} class="nox-switch" class:on={skipDuplicates} onclick={() => { skipDuplicates = !skipDuplicates; saveSetting('lib.skipDuplicates', skipDuplicates); }}></button>
                </div>
                <div style="display:flex;align-items:center;justify-content:space-between">
                  <span>{t.showNsfw}</span>
                  <button aria-label={t.showNsfw} class="nox-switch" class:on={showNsfw} onclick={() => { showNsfw = !showNsfw; saveSetting('ext.showNsfw', showNsfw); }}></button>
                </div>
                <div style="display:flex;align-items:center;justify-content:space-between">
                  <span>{t.nsfwShield}</span>
                  <button aria-label={t.nsfwShield} class="nox-switch" class:on={discordShieldNsfw} onclick={() => (discordShieldNsfw = !discordShieldNsfw)}></button>
                </div>
                <div class="pref-divider"></div>
                <div style="display:flex;align-items:center;justify-content:space-between">
                  <div>
                    <span>Ocultar aba Feed</span>
                    <div style="font-size:0.8rem;color:var(--text-dim)">Remove a aba Feed de Explorar sem apagar pesquisas salvas.</div>
                  </div>
                  <button aria-label="Ocultar aba Feed" class="nox-switch" class:on={hideFeedTab} onclick={() => { hideFeedTab = !hideFeedTab; if (hideFeedTab && browseTab === 'feed') browseTab = 'sources'; saveSetting('ui.hideFeedTab', hideFeedTab); }}></button>
                </div>
                <div style="display:flex;align-items:center;justify-content:space-between">
                  <div>
                    <span>Exibir pesquisas anteriores</span>
                    <div style="font-size:0.8rem;color:var(--text-dim)">Mostra as pesquisas salvas anteriormente no Feed de Extensões.</div>
                  </div>
                  <button aria-label="Exibir pesquisas anteriores" class="nox-switch" class:on={showSavedSearches} onclick={() => { showSavedSearches = !showSavedSearches; saveSetting('feed.showSavedSearches', showSavedSearches); }}></button>
                </div>
                <div style="display:flex;align-items:center;justify-content:space-between">
                  <div>
                    <span>Ocultar categoria Light Novels</span>
                    <div style="font-size:0.8rem;color:var(--text-dim)">Esconde a aba Light Novel dos seletores principais.</div>
                  </div>
                  <button aria-label="Ocultar categoria Light Novels" class="nox-switch" class:on={hideNovels} onclick={() => { hideNovels = !hideNovels; if (hideNovels && mediaTab === 'novel') mediaTab = 'manga'; saveSetting('ui.hideNovels', hideNovels); }}></button>
                </div>
              </div>

            {:else if settingsOpenTab === 'reader'}
              <div class="surface-card" style="display:flex;flex-direction:column;gap:16px;padding:18px">
                <VideoPlayer sourceUrl={playerOpenUrl} title={playerOpenTitle} />
                <div class="pref-divider"></div>
                <div style="display:flex;flex-direction:column;gap:10px">
                  <div style="display:flex;align-items:center;justify-content:space-between;gap:12px">
                    <div>
                      <strong>Streaming P2P / BitTorrent (Opcional)</strong>
                      <div style="font-size:0.84rem;color:var(--text-dim)">Desativado por padrão. Ativar conecta-se à rede P2P e pode expor seu IP aos peers.</div>
                    </div>
                    <button
                      aria-label="Ativar streaming BitTorrent P2P"
                      class="nox-switch"
                      class:on={p2pEnabled}
                      onclick={async () => {
                        const next = !p2pEnabled;
                        if (next && !p2pAck) {
                          p2pMsg = 'Confirme o aviso de privacidade P2P abaixo antes de ativar.';
                          return;
                        }
                        try {
                          await invoke('torrent_set_policy', {
                            policy: {
                              p2pEnabled: next,
                              privacyAcknowledged: p2pAck,
                              maxConnections: 40,
                              maxDownloadKbps: 0,
                              maxUploadKbps: 256,
                              maxCacheMb: 2048,
                            },
                          });
                          p2pEnabled = next;
                          p2pMsg = next ? 'Motor BitTorrent (librqbit loopback) habilitado.' : 'Motor BitTorrent desativado e sessões encerradas.';
                        } catch (e) {
                          p2pMsg = typeof e === 'string' ? e : 'Erro configurando política P2P.';
                        }
                      }}
                    ></button>
                  </div>
                  <label style="display:flex;align-items:center;gap:8px;font-size:0.86rem;color:var(--text-muted)">
                    <input type="checkbox" bind:checked={p2pAck} />
                    <span>Entendo que o tráfego BitTorrent é ponto-a-ponto e pode expor meu endereço IP.</span>
                  </label>
                  {#if p2pMsg}
                    <div style="font-size:0.84rem;color:var(--accent)">{p2pMsg}</div>
                  {/if}
                </div>
              </div>

            {:else if settingsOpenTab === 'updates'}
              <div class="surface-card" style="display:flex;flex-direction:column;gap:12px">
                <div style="display:flex;gap:8px">
                  <input class="nox-input" placeholder="URL do manifesto de atualização (latest.json)" bind:value={updateManifestUrl} />
                  <button class="btn btn-primary" onclick={async () => {
                    try {
                      updateResult = await invoke('check_for_updates', { manifestUrl: updateManifestUrl.trim(), allowPrerelease: false });
                    } catch (e) { notify(typeof e === 'string' ? e : 'Erro verificando atualização.', 'err'); }
                  }}>{t.checkUpdates}</button>
                </div>
                {#if updateResult}
                  <div class="surface-card" style="padding:12px;display:flex;flex-direction:column;gap:8px">
                    <strong>{updateResult.status}</strong>
                    {#if updateResult.notes}<p style="margin:0;font-size:13px;color:var(--text-dim)">{updateResult.notes}</p>{/if}
                    {#if updateResult.updateAvailable}
                      <input class="nox-input" placeholder="Chave pública de verificação (Ed25519 base64)" bind:value={updatePubkeyB64} />
                      <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap">
                        <button class="btn btn-accent" disabled={busy || !updatePubkeyB64.trim()} onclick={async () => {
                          busy = true;
                          updateProgressPct = 5;
                          try {
                            updateApplied = await invoke('download_and_apply_update', {
                              manifestUrl: updateManifestUrl.trim(),
                              pubkeyB64: updatePubkeyB64.trim(),
                              allowPrerelease: false,
                              targetOverride: null,
                            });
                            updateProgressPct = 100;
                            notify(`Atualização aplicada (${updateApplied.newVersion}). Reinicie para usar!`);
                          } catch (e) {
                            notify(typeof e === 'string' ? e : 'Falha aplicando atualização.', 'err');
                          } finally { busy = false; }
                        }}>
                          <Icon name="download" size={16} /> <span>Baixar e aplicar atualização</span>
                        </button>
                        {#if busy}
                          <button class="btn btn-danger btn-sm" onclick={() => invoke('cancel_update_download').catch(() => {})}>Cancelar</button>
                        {/if}
                      </div>
                      {#if busy || updateProgressPct > 0}
                        <div style="height:6px;background:rgba(255,255,255,0.1);border-radius:4px;overflow:hidden">
                          <div style="height:100%;width:{updateProgressPct}%;background:var(--accent);transition:width 150ms ease"></div>
                        </div>
                      {/if}
                    {/if}
                  </div>
                {/if}
                {#if updateApplied}
                  <div class="surface-card" style="padding:12px;border-color:var(--ok);display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
                    <strong>Atualização verificada e instalada: v{updateApplied.newVersion}</strong>
                    <button class="btn btn-primary btn-sm" onclick={() => invoke('relaunch_after_update').catch(() => {})}>Reiniciar agora</button>
                  </div>
                {/if}
              </div>

            {:else if settingsOpenTab === 'advanced'}
              <div class="surface-card" style="font-size:13.5px;color:var(--text-muted);display:flex;flex-direction:column;gap:10px;padding:18px">
                <div><strong>Versão:</strong> Project Nox v{appInfo.version}</div>
                <div><strong>Isolamento de extensões:</strong> {bridgeInfo?.sandboxAvailable ? 'Ativo (fail-closed)' : 'Indisponível'}</div>
                <div><strong>Workers ativos:</strong> {bridgeInfo?.activeWorkers?.length ?? 0}</div>
                <div class="pref-divider"></div>
                <div>
                  <strong>Keiyoushi Runtime</strong>
                  <div style="font-size:12.5px;color:var(--ok);margin-top:2px">Integrado ao Project Nox • Status: Funcionando corretamente</div>
                  <div style="font-size:12px;color:var(--text-dim)">
                    Versão: {keiyoushiInfo?.versionName ?? '1.0.0-embedded-nox'} • Módulo: {keiyoushiInfo?.module ?? 'webviewpatch (api 1-2)'} • Licença: Apache-2.0
                  </div>
                </div>
                <div class="pref-divider"></div>
                <div>
                  <strong>Atalhos de teclado e mouse</strong>
                  <div style="font-size:12px;color:var(--text-dim);margin-top:4px;line-height:1.6">
                    ESC / Botão lateral Voltar / Alt+←: voltar contextual • Botão lateral Avançar / Alt+→: avançar<br />
                    Ctrl+F: pesquisar • Ctrl+R / F5: atualizar • Ctrl++ / Ctrl+- / Ctrl+0: escala • F11: tela cheia
                  </div>
                </div>
              </div>
            {/if}

          {:else if moreSection === 'about'}
            <div class="more-header">
              <img src="/nox-logo.png" alt="Project Nox" class="more-logo" />
              <div style="font-size:20px;font-weight:800">Project Nox Desktop</div>
              <span class="more-ver-pill">v{appInfo.version}</span>
              <p style="max-width:480px;text-align:center;color:var(--text-dim);font-size:14px">
                Leitor e gerenciador unificado de Mangás, Animes e Light Novels para Linux e Windows.
              </p>
              <button class="btn btn-accent" onclick={openSupportLivePix}>
                <Icon name="support" size={16} /> <span>{t.support}</span>
              </button>
            </div>
          {/if}
        </div>
      {/if}
    </div>
  </main>

  <!-- Inline Video Player Modal (when launched from Anime/Local!) -->
  {#if playerOpenUrl && !(activeTab === 'more' && moreSection === 'settings' && settingsOpenTab === 'reader')}
    <div class="modal-backdrop">
      <div class="modal-card" style="max-width:960px;padding:12px">
        <VideoPlayer
          sourceUrl={playerOpenUrl}
          title={playerOpenTitle}
          onClose={() => { playerOpenUrl = ''; playerOpenTitle = ''; }}
        />
      </div>
    </div>
  {/if}

  <!-- Manga & Webtoon Reader Overlay (no max-height compression, full modes, zoom/pan) -->
  {#if activeChapter}
    {#if chapterOpening}
      <div class="modal-backdrop">
        <div class="modal-card">
          <StatusState mode="loading" title="Abrindo capítulo..." message={activeChapter.name} onCancel={() => { activeChapter = null; chapterOpening = false; }} />
        </div>
      </div>
    {:else if chapterError}
      <div class="modal-backdrop">
        <div class="modal-card">
          <StatusState
            mode="error"
            error={chapterError}
            onRetry={() => openChapter(activeChapter)}
            onOpenWebView={() => {
              const s = installedSourcesList.find((x) => x.sourceId === activeSourceId);
              settingsModalTarget = { pkgName: activeExtPkg, sourceId: activeSourceId, name: activeSourceName, baseUrl: s?.baseUrl || '' };
            }}
            onCancel={() => { activeChapter = null; chapterError = null; }}
            cancelLabel="Fechar"
          />
        </div>
      </div>
    {:else if readerPages.length > 0}
      <MangaReader
        title={selectedWork?.title || activeSourceName}
        chapterName={activeChapter.name}
        pkgName={activeExtPkg}
        sourceId={activeSourceId}
        pages={readerPages}
        initialIndex={readerPageIdx}
        initialMode={readerMode}
        initialFit={readerFit}
        initialWidthPct={readerWidthPct}
        onClose={() => { activeChapter = null; readerPages = []; readerImgSrc = ''; }}
        onPageChange={(i) => { readerPageIdx = i; }}
        onModeChange={(m, f, w) => {
          readerMode = m;
          readerFit = f;
          readerWidthPct = w;
          saveSetting('reader.mode', m);
          saveSetting('reader.fit', f);
          saveSetting('reader.widthPct', w);
        }}
        onOpenWebView={() => {
          const s = installedSourcesList.find((x) => x.sourceId === activeSourceId);
          settingsModalTarget = { pkgName: activeExtPkg, sourceId: activeSourceId, name: activeSourceName, baseUrl: s?.baseUrl || '' };
        }}
      />
    {/if}
  {/if}

  <!-- Source Individual Preferences & Isolated WebView Modal -->
  {#if settingsModalTarget}
    <SourceSettingsModal
      pkgName={settingsModalTarget.pkgName}
      sourceId={settingsModalTarget.sourceId}
      sourceName={settingsModalTarget.name}
      baseUrl={settingsModalTarget.baseUrl}
      onClose={() => (settingsModalTarget = null)}
      onNotify={(msg, kind) => notify(msg, kind === 'err' ? 'err' : 'ok')}
    />
  {/if}

  <!-- Modal: Manage Repositories -->
  {#if showRepoModal}
    <div class="modal-backdrop" role="dialog" aria-modal="true">
      <div class="modal-card">
        <div class="modal-head">
          <h2>{t.manageRepos}</h2>
          <button class="icon-btn" onclick={() => (showRepoModal = false)}><Icon name="close" /></button>
        </div>
        <div style="display:flex;gap:8px">
          <input
            class="nox-input"
            placeholder="https://.../index.pb ou index.min.json"
            bind:value={newRepoUrl}
            onkeydown={(e) => e.key === 'Enter' && addRepository()}
          />
          <button class="btn btn-primary" onclick={addRepository} disabled={busy || !newRepoUrl.trim()}>
            <Icon name="plus" size={16} /> <span>{t.addRepo}</span>
          </button>
        </div>

        {#if mediaTab === 'anime'}
          <div style="border-top:1px solid var(--outline-variant);padding-top:12px;display:flex;flex-direction:column;gap:8px">
            <div style="font-size:13px;font-weight:600;color:var(--accent)">{t.externalReposTitle}</div>
            <div style="display:flex;gap:8px">
              <input class="nox-input" placeholder={t.externalReposHint} bind:value={externalUrl} />
              <button class="btn btn-tonal" onclick={addExternalRepo} disabled={busy || !externalUrl.trim()}>{t.addRepo}</button>
            </div>
          </div>
        {/if}

        <div style="display:flex;flex-direction:column;gap:6px">
          {#if savedRepos.length === 0}
            <p style="margin:6px 0;color:var(--text-dim);font-size:13px">{t.noReposTitle}</p>
          {:else}
            {#each savedRepos as repo}
              <div class="chapter-row">
                <div style="min-width:0;flex:1">
                  <div style="font-weight:600;font-size:14px">{repo.name}</div>
                  <div style="font-size:11.5px;color:var(--text-dim);overflow:hidden;text-overflow:ellipsis;white-space:nowrap">{repo.extensionCount} {t.extensionsCount} • {repo.url}</div>
                </div>
                <button class="btn btn-danger btn-sm" onclick={() => removeRepository(repo.url)}>{t.remove}</button>
              </div>
            {/each}
          {/if}
        </div>
      </div>
    </div>
  {/if}

  <!-- Modal: Language Filter -->
  {#if showLangFilterModal}
    <div class="modal-backdrop" role="dialog" aria-modal="true">
      <div class="modal-card">
        <div class="modal-head">
          <h2>{t.selectedLanguages}</h2>
          <button class="icon-btn" onclick={() => (showLangFilterModal = false)}><Icon name="close" /></button>
        </div>
        <div style="display:flex;align-items:center;justify-content:space-between;padding:6px 2px">
          <span style="font-size:14px">{t.showNsfw}</span>
          <button aria-label={t.showNsfw} class="nox-switch" class:on={showNsfw} onclick={() => { showNsfw = !showNsfw; saveSetting('ext.showNsfw', showNsfw); }}></button>
        </div>
        <div style="display:flex;flex-direction:column;gap:4px;max-height:360px;overflow-y:auto">
          {#each availableExtLangs as opt}
            <label class="chapter-row" style="cursor:pointer">
              <span style="display:flex;align-items:center;gap:10px">
                <input
                  type="checkbox"
                  checked={enabledExtLangs.includes(opt.code)}
                  onchange={() => toggleEnabledLang(opt.code)}
                />
                <span>{opt.label}</span>
              </span>
              <span class="count-pill">{opt.count}</span>
            </label>
          {/each}
        </div>
        <div style="display:flex;justify-content:flex-end">
          <button class="btn btn-primary" onclick={() => (showLangFilterModal = false)}>{t.close}</button>
        </div>
      </div>
    </div>
  {/if}

  <!-- Modal: Per-Language Batch Extension Install (Addendum 1 #2) -->
  {#if showBatchModal}
    <div class="modal-backdrop" role="dialog" aria-modal="true">
      <div class="modal-card">
        <div class="modal-head">
          <h2>{t.batchInstallTitle}</h2>
          <button class="icon-btn" onclick={() => { if (batchRunning) batchCancelRequested = true; else showBatchModal = false; }}>
            <Icon name="close" />
          </button>
        </div>
        {#if batchRunning}
          <div style="display:flex;flex-direction:column;gap:10px">
            <div style="font-size:14px">{batchProgress.current} ({batchProgress.done}/{batchProgress.total})</div>
            <progress value={batchProgress.done} max={Math.max(1, batchProgress.total)} style="width:100%;accent-color:var(--accent)"></progress>
            <button class="btn btn-danger btn-sm" onclick={() => (batchCancelRequested = true)}>{t.cancel}</button>
          </div>
        {:else}
          <div style="display:flex;flex-direction:column;gap:4px;max-height:340px;overflow-y:auto">
            {#each batchLangOptions as opt}
              <label class="chapter-row" style="cursor:pointer">
                <span style="display:flex;align-items:center;gap:10px">
                  <input type="checkbox" bind:checked={batchSelectedLangs[opt.code]} />
                  <span>{opt.label}</span>
                </span>
                <span class="count-pill">{opt.count}</span>
              </label>
            {/each}
          </div>
          <div style="display:flex;justify-content:space-between;align-items:center">
            <span style="font-size:13px;color:var(--text-dim)">{batchSelectedCount} {t.extensionsCount}</span>
            <div style="display:flex;gap:8px">
              <button class="btn btn-ghost" onclick={() => (showBatchModal = false)}>{t.cancel}</button>
              <button class="btn btn-accent" disabled={batchSelectedCount === 0} onclick={runBatchInstall}>
                {t.batchInstallConfirm} ({batchSelectedCount})
              </button>
            </div>
          </div>
        {/if}
      </div>
    </div>
  {/if}

  <!-- Yōkai quick overflow sheet -->
  {#if showYokaiOverflow}
    <div class="modal-backdrop" role="dialog" aria-modal="true">
      <div class="modal-card" style="max-width:420px">
        <div class="modal-head">
          <h2>Project Nox</h2>
          <button class="icon-btn" onclick={() => (showYokaiOverflow = false)}><Icon name="close" /></button>
        </div>
        <button class="pref-row highlight" onclick={() => { showYokaiOverflow = false; activeTab = 'more'; openMoreSection('sync'); }}>
          <span class="pref-icon"><Icon name="sync" /></span><span class="pref-copy"><span class="pref-title">{t.syncTitle}</span></span>
        </button>
        <button class="pref-row" onclick={() => { showYokaiOverflow = false; activeTab = 'more'; openMoreSection('settings'); }}>
          <span class="pref-icon"><Icon name="settings" /></span><span class="pref-copy"><span class="pref-title">{t.settings}</span></span>
        </button>
        <button class="pref-row" onclick={() => { showYokaiOverflow = false; openSupportLivePix(); }}>
          <span class="pref-icon"><Icon name="support" /></span><span class="pref-copy"><span class="pref-title">{t.support}</span></span>
        </button>
        <button class="pref-row" onclick={() => { showYokaiOverflow = false; activeTab = 'more'; openMoreSection('about'); }}>
          <span class="pref-icon"><Icon name="info" /></span><span class="pref-copy"><span class="pref-title">{t.about}</span></span>
        </button>
      </div>
    </div>
  {/if}

  <!-- First-Launch Storage Onboarding Modal (Adendo 6) -->
  {#if showStorageOnboarding && storageStatus}
    <div class="modal-backdrop" role="dialog" aria-modal="true" data-testid="storage-onboarding-modal">
      <div class="modal-card" style="max-width:560px">
        <div class="modal-head">
          <h2>Escolher pasta de armazenamento</h2>
        </div>
        <p style="margin:0;color:var(--text-muted);font-size:0.92rem;line-height:1.45">
          Escolha onde o Project Nox salvará seus downloads de mangás, animes, light novels, traduções e backups — organizados exatamente como no Android para acesso fácil pelo gerenciador de arquivos.
        </p>
        <div style="display:flex;flex-direction:column;gap:6px">
          <div style="font-size:0.78rem;color:var(--text-dim)">Pasta recomendada: {storageStatus.recommendedDefaultDir}</div>
          <div style="display:flex;gap:8px">
            <input class="nox-input" style="flex:1" bind:value={onboardDir} placeholder="Ex.: /home/usuario/Project Nox" />
            <button
              class="btn btn-tonal btn-sm"
              onclick={async () => {
                const chosen = await invoke<string | null>('storage_pick_folder', {
                  title: 'Selecionar pasta principal do Project Nox',
                  initialDir: onboardDir || storageStatus?.recommendedDefaultDir || null,
                });
                if (chosen) onboardDir = chosen;
              }}
            >
              <Icon name="folder" size={15} /> <span>Escolher pasta</span>
            </button>
          </div>
        </div>
        <div style="display:flex;align-items:center;justify-content:space-between;gap:12px">
          <div>
            <div style="font-weight:600;font-size:0.92rem">Salvar capítulos em arquivos .CBZ</div>
            <div style="font-size:0.78rem;color:var(--text-dim)">Quando desligado, salva imagens diretamente em pastas acessíveis.</div>
          </div>
          <button aria-label="Salvar em CBZ" class="nox-switch" class:on={onboardCbz} onclick={() => (onboardCbz = !onboardCbz)}></button>
        </div>
        <div style="font-size:0.78rem;color:var(--text-dim);padding:10px 12px;border-radius:10px;background:rgba(139,92,246,0.08)">
          Credenciais, tokens, banco de dados e chaves do Nox Sync permanecem privados e separados fora desta pasta.
        </div>
        {#if onboardErr}
          <div style="font-size:0.84rem;color:var(--danger, #f87171)">{onboardErr}</div>
        {/if}
        <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap">
          <button class="btn btn-ghost btn-sm" disabled={onboardBusy} onclick={() => { onboardDir = storageStatus!.recommendedDefaultDir; }}>
            Usar padrão recomendado
          </button>
          <button class="btn btn-accent" disabled={onboardBusy || !onboardDir.trim()} onclick={completeStorageOnboarding}>
            {onboardBusy ? 'Configurando...' : 'Continuar'}
          </button>
        </div>
      </div>
    </div>
  {/if}

  {#if showSyncHelp}
    <div class="modal-backdrop" role="dialog" aria-modal="true">
      <div class="modal-card" style="max-width:560px;max-height:82vh;overflow-y:auto">
        <div class="modal-head">
          <h2>Ajuda — Sincronização entre dispositivos</h2>
          <button class="icon-btn" onclick={() => (showSyncHelp = false)}><Icon name="close" /></button>
        </div>
        <div style="font-size:0.88rem;line-height:1.55;color:var(--text-muted);display:flex;flex-direction:column;gap:8px">
          <p style="margin:0"><strong>O que é:</strong> O Nox Sync conecta seus dispositivos <strong>Android, Linux e Windows</strong> na mesma rede Wi-Fi/LAN para sincronizar biblioteca, progresso, histórico, favoritos e categorias com criptografia SPAKE2 + Ed25519.</p>
          <p style="margin:0"><strong>Como conectar:</strong> Deixe os dispositivos na mesma rede local, gere o código alfanumérico e pareie manualmente (ou via descoberta automática).</p>
          <p style="margin:0"><strong>Primeira sincronização:</strong> Os dois lados precisam escolher a mesma opção (manter este dispositivo, usar o outro ou unificar ambos). Escolhas divergentes são bloqueadas e uma cópia de segurança é sempre criada antes.</p>
          <p style="margin:0"><strong>Recuperação e remoção:</strong> Use <em>Cópias de segurança</em> para restaurar o estado anterior ou <em>Revogar</em> para desconectar um aparelho pareado.</p>
        </div>
        <div style="display:flex;justify-content:flex-end">
          <button class="btn btn-primary btn-sm" onclick={() => (showSyncHelp = false)}>Entendi</button>
        </div>
      </div>
    </div>
  {/if}

  {#if showTrackerModal && selectedWork}
    <div class="modal-backdrop" role="dialog" aria-modal="true">
      <div class="modal-card" style="max-width:520px">
        <div class="modal-head">
          <h2>Trackers — {selectedWork.title}</h2>
          <button class="icon-btn" onclick={() => (showTrackerModal = false)}><Icon name="close" /></button>
        </div>
        <p style="margin:0;font-size:0.88rem;color:var(--text-muted)">
          Compatível com MyAnimeList, AniList, Kitsu, Shikimori, Bangumi, MangaUpdates, RanobeDB, NovelList e NovelUpdates. Configure suas contas autorizadas em Configurações → Rastreamento.
        </p>
        <div style="display:flex;justify-content:space-between;align-items:center;gap:8px">
          <span style="font-size:0.84rem;color:var(--text-dim)">Capítulos detectados: {workChapters.length} • Intervalo: {computedUpdateIntervalLabel}</span>
          <button class="btn btn-primary btn-sm" onclick={() => (showTrackerModal = false)}>Fechar</button>
        </div>
      </div>
    </div>
  {/if}

  {#if toastMsg}
    <div class="toast {toastKind}" role="status">
      <Icon name={toastKind === 'ok' ? 'check' : 'alert'} size={18} />
      <span>{toastMsg}</span>
      <button class="icon-btn" style="width:24px;height:24px" onclick={() => (toastMsg = '')}><Icon name="close" size={14} /></button>
    </div>
  {/if}
</div>
