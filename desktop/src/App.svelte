<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { SvelteMap } from 'svelte/reactivity';
  import { tick } from 'svelte';
  import AboutPanel from './components/AboutPanel.svelte';
  import SyncPanel from './components/SyncPanel.svelte';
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
    ExtensionUpdateDto,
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
    SettingsCategory,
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
  import NovelReader from './components/NovelReader.svelte';
  import NoxSelect from './components/ui/NoxSelect.svelte';
  import StoragePanel from './components/StoragePanel.svelte';
  import SettingsView from './components/SettingsView.svelte';
  import TrackerModal from './components/TrackerModal.svelte';
  import WorkDetail from './components/WorkDetail.svelte';
  import ProfileShowcaseView from './components/ProfileShowcaseView.svelte';
  import VirtualGrid from './components/VirtualGrid.svelte';
  import LibrarySettingsSheet, {
    type LibraryDisplayMode,
    type LibraryFilterState,
    type LibraryOverlayState,
    type LibrarySortKey,
    type TriState,
  } from './components/LibrarySettingsSheet.svelte';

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
  let settingsCategory = $state<SettingsCategory>('main');
  let autoCheckExtUpdates = $state(true);
  let extUpdatesList = $state<ExtensionUpdateDto[]>([]);
  let keiyoushiInfo = $state<any | null>(null);
  let navHistory: Array<{ activeTab: NavTab; mediaTab: MediaTab; browseTab: BrowseSubTab; moreSection: MoreSection; settingsCategory: SettingsCategory; activeSourceId: string; activeExtPkg: string; activeSourceName: string; selectedWork: any | null; scrollTop: number }> = [];
  let navForward: typeof navHistory = [];
  let showShowcaseModal = $state(false);
  let profileAvatarInitial = $state('N');
  let profileLevel = $state(1);
  let workOriginTab = $state<NavTab>('browse');
  let libCategories = $state<string[]>(['Default', 'Lendo', 'Planejados', 'Concluídos']);
  let selectedLibCat = $state('ALL');
  let libDisplayMode = $state<LibraryDisplayMode>('compact_grid');
  let libGridColumns = $state(0);
  let libSortMode = $state<LibrarySortKey>('alpha');
  let libSortAsc = $state(true);
  let libRandomSeed = $state(1);
  let showLibSettings = $state(false);
  let libFilters = $state<LibraryFilterState>({
    downloaded: 'DISABLED',
    unread: 'DISABLED',
    started: 'DISABLED',
    bookmarked: 'DISABLED',
    completed: 'DISABLED',
    tracked: 'DISABLED',
  });
  let libOverlays = $state<LibraryOverlayState>({
    downloadBadge: false,
    unreadBadge: true,
    localBadge: true,
    languageBadge: true,
    continueButton: false,
  });
  let libShowCategoryTabs = $state(true);
  let libShowItemCount = $state(true);
  let libShowUnreadBadge = $state(true);
  let newCatName = $state('');
  let editingCatOld = $state('');
  let editingCatNew = $state('');
  let perfReduceMotion = $state(false);
  let perfPauseMinimized = $state(true);
  let perfPreloadPages = $state(4);
  let downloadsAutoRemove = $state(true);
  let downloadsRecover = $state(true);
  let autoTrackSync = $state(true);
  let discordEnabled = $state(false);
  let discordAppId = $state('');
  let discordIdleText = $state('Navegando no Project Nox');
  let discordHideInIncognito = $state(true);
  let discordShowManga = $state(true);
  let discordShowAnime = $state(true);
  let discordShowNovel = $state(true);
  let discordShowNav = $state(true);
  let securityLockMins = $state(0);
  let appLocked = $state(false);
  let lastActivityAt = Date.now();
  let statsData = $state<any | null>(null);
  let backupBusy = $state(false);
  let backupPathInput = $state('');
  let backupPreview = $state<any | null>(null);
  let credPassphrase = $state('');
  let credKeysInput = $state('tr_openai_key,tr_gemini_key,tr_openrouter_key,tr_groq_key,tr_deepseek_key,tr_anthropic_key');
  let credBundleJson = $state('');
  let credBusy = $state(false);
  let lastBackupInfo = $state<any | null>(null);
  let savedSearches = $state<Array<{ id: string; query: string; sourceName: string; mediaType: string }>>([]);
  let showNsfw = $state(true);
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
  let sourceMode = $state<'popular' | 'latest' | 'search'>('popular');
  let sourceSupportsLatest = $state(false);
  let sourceFilters = $state<any[]>([]);
  let showSourceFilters = $state(false);
  let searchResults = $state<any[]>([]);
  let coverCache = new SvelteMap<string, string>();
  let coverFailed = new SvelteMap<string, boolean>();
  const coverInFlight = new Set<string>();
  let searchGen = 0;
  let detailsGen = 0;
  const scrollPosMap = new Map<string, number>();
  let visibleLibCount = $state(60);
  let visibleSearchCount = $state(60);
  let visibleHistCount = $state(60);
  let selectedWork = $state<any | null>(null);
  let workSynopsisExpanded = $state(false);
  let workChapters = $state<any[]>([]);
  let activeChapter = $state<any | null>(null);
  let readerPages = $state<any[]>([]);
  let readerPageIdx = $state(0);
  let readerImgSrc = $state('');
  let readerMode = $state<ReaderMode>('webtoon');
  let readerFit = $state<ReaderFitMode>('auto');
  let readerWidthPct = $state(78);
  let readerBrightness = $state(100);
  let readerContrast = $state(100);

  // Video Player (Immersive full-window overlay state)
  let playerOpenUrl = $state('');
  let playerOpenTitle = $state('');
  let playerEpisodeName = $state('');
  let playerEpisodeUrl = $state('');
  let playerWorkUrl = $state('');
  let playerSourcePkg = $state('');
  let playerSourceId = $state('');
  let playerCoverUrl = $state('');
  let playerStartSec = $state(0);
  let playerHeaders = $state<Record<string, string>>({});
  let playerVideoOptions = $state<Array<{ url: string; quality?: string; headers?: Record<string, string> }>>([]);
  let playerEpisodes = $state<Array<{ url: string; name: string; episodeNumber?: number }>>([]);

  // Light Novel Reader state (Rhino 1.8.0 LNReader JS runtime)
  let novelReaderOpen = $state(false);
  let novelChapterText = $state('');
  let novelChapterTitle = $state('');
  let novelChapterUrl = $state('');
  let novelScrollRatio = $state(0);
  let novelRuntimeLabel = $state('');
  let novelLoading = $state(false);

  // History UX state
  let historySearch = $state('');
  let historyCtxItem = $state<HistoryEntry | null>(null);
  let historyScrollTop = 0;

  // R4 Library Duplicates & Source Migration state
  let showDuplicatesModal = $state(false);
  let dupLoading = $state(false);
  let duplicateGroups = $state<Array<{ contentType: string; normalizedTitle: string; items: LibraryItem[] }>>([]);
  let libCtxItem = $state<LibraryItem | null>(null);

  let migrateSourceWork = $state<LibraryItem | null>(null);
  let migrateQuery = $state('');
  let migrateLoading = $state(false);
  let migrateResults = $state<Array<{ extPkg: string; sourceId: string; sourceName: string; mediaType: string; item: any }>>([]);
  let migrateTarget = $state<{ extPkg: string; sourceId: string; sourceName: string; mediaType: string; item: any } | null>(null);
  let migrateOpts = $state({
    progress: true,
    history: true,
    category: true,
    trackers: true,
    keepOldCopy: false,
  });

  function resolveExtPkgForItem(item: LibraryItem): string {
    const mt = item.contentType || 'manga';
    const match = installed.find((ex) => (ex.mediaType || 'manga') === mt && ex.sources.some((s) => String(s.id) === String(item.sourceId)));
    return match?.pkgName || String(item.sourceId || 'local');
  }

  function resolveSourceName(sourceId: number | string, contentType = 'manga'): string {
    const sid = String(sourceId);
    const match = installed.find((ex) => (ex.mediaType || 'manga') === contentType && ex.sources.some((s) => String(s.id) === sid));
    return match?.sources.find((s) => String(s.id) === sid)?.name || match?.name || `Fonte ${sid}`;
  }

  async function openDuplicatesScan() {
    showDuplicatesModal = true;
    dupLoading = true;
    try {
      duplicateGroups = await invoke('find_library_duplicates', { contentType: null });
    } catch (e) {
      duplicateGroups = [];
      notify(typeof e === 'string' ? e : 'Erro ao buscar duplicados.', 'err');
    } finally {
      dupLoading = false;
    }
  }

  function startMigrateForWork(item: LibraryItem) {
    migrateSourceWork = item;
    migrateQuery = item.title;
    migrateResults = [];
    migrateTarget = null;
    activeSourceId = '';
    activeTab = 'browse';
    browseTab = 'migrate';
    runMigrateSearch();
  }

  async function runMigrateSearch() {
    if (!migrateSourceWork || !migrateQuery.trim()) return;
    const mt = migrateSourceWork.contentType || 'manga';
    const candidates = installed.filter((ex) => (ex.mediaType || 'manga') === mt);
    migrateLoading = true;
    migrateResults = [];
    const found: typeof migrateResults = [];
    try {
      for (const ext of candidates) {
        const src = ext.sources[0];
        if (!src) continue;
        if (String(src.id) === String(migrateSourceWork.sourceId)) continue;
        try {
          if (mt === 'novel' || ext.extClass === 'novel-js') {
            const res: any = await invoke('novel_search', { pluginUrl: ext.repoUrl || '', site: src.baseUrl || '', query: migrateQuery.trim(), page: 1 });
            for (const it of (res?.novels ?? []).slice(0, 6)) {
              found.push({ extPkg: ext.pkgName, sourceId: String(src.id), sourceName: src.name || ext.name, mediaType: mt, item: it });
            }
          } else if (mt === 'anime') {
            const res: any = await invoke('anime_search', { pkgName: ext.pkgName, sourceId: String(src.id), query: migrateQuery.trim(), page: 1 });
            for (const it of (res?.animes ?? []).slice(0, 6)) {
              found.push({ extPkg: ext.pkgName, sourceId: String(src.id), sourceName: src.name || ext.name, mediaType: mt, item: it });
            }
          } else {
            const res: any = await invoke('search_manga', { pkgName: ext.pkgName, sourceId: String(src.id), query: migrateQuery.trim(), page: 1 });
            for (const it of (res?.mangas ?? []).slice(0, 6)) {
              found.push({ extPkg: ext.pkgName, sourceId: String(src.id), sourceName: src.name || ext.name, mediaType: mt, item: it });
            }
          }
        } catch {}
      }
      migrateResults = found;
    } finally {
      migrateLoading = false;
    }
  }

  async function confirmMigrateWork() {
    if (!migrateSourceWork || !migrateTarget) return;
    const oldItem = migrateSourceWork;
    const tgt = migrateTarget;
    const mt = oldItem.contentType || 'manga';
    const newItem: LibraryItem = {
      stableId: `${mt}:${tgt.sourceId}:${tgt.item.url}`,
      contentType: mt,
      sourceId: Number(tgt.sourceId) || 0,
      url: tgt.item.url,
      title: tgt.item.title || oldItem.title,
      author: tgt.item.author || oldItem.author || null,
      coverUrl: tgt.item.thumbnailUrl || tgt.item.cover || oldItem.coverUrl || null,
      category: oldItem.category || 'Default',
      favorite: true,
      chaptersRead: oldItem.chaptersRead,
      chaptersTotal: oldItem.chaptersTotal,
    };
    try {
      await invoke('migrate_library_work', {
        oldStableId: oldItem.stableId,
        oldSourcePkg: resolveExtPkgForItem(oldItem),
        oldUrl: oldItem.url,
        newItem,
        newSourcePkg: tgt.extPkg,
        migrateProgress: migrateOpts.progress,
        migrateHistory: migrateOpts.history,
        migrateCategory: migrateOpts.category,
        migrateTrackers: migrateOpts.trackers,
        keepOldCopy: migrateOpts.keepOldCopy,
      });
      libraryItems = await invoke<LibraryItem[]>('list_library', { contentType: null });
      historyItems = await invoke<HistoryEntry[]>('list_history', { contentType: null }).catch(() => historyItems);
      notify(`"${oldItem.title}" migrado para ${tgt.sourceName}!`, 'ok');
      migrateTarget = null;
      migrateSourceWork = null;
      migrateResults = [];
    } catch (e) {
      notify(typeof e === 'string' ? e : 'Erro ao migrar obra.', 'err');
    }
  }

  function activeNovelPluginUrl(): string {
    const ext = installed.find((e) => e.pkgName === activeExtPkg)
      || installed.find((e) => (e.mediaType || 'manga') === 'novel' && e.sources.some((s) => s.id === activeSourceId));
    return ext?.repoUrl || ext?.jarPath || '';
  }

  // Downloads queue (chapters/episodes ONLY — ext installs stay in extInstallTasks!)
  let downloads = $state<DownloadTask[]>([]);
  let bulkDownloadBusy = $state(false);
  let extInstallTasks = $state<DownloadTask[]>([]);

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
  let sampleForceTranslate = $state(false);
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
      w >= 3400 || h >= 1950 ? 1.5 :
      w >= 2500 || h >= 1400 ? 1.25 :
      1.0;
    return Number((raw / Math.max(1, dpr)).toFixed(2));
  }

  const effectiveUiScale = $derived(
    uiScaleMode === 'auto' ? autoScaleFactor : Number(uiScaleMode) / 100
  );

  $effect(() => {
    document.documentElement.style.setProperty('--ui-scale', String(effectiveUiScale));
    (document.documentElement.style as any).zoom = String(effectiveUiScale);
  });

  $effect(() => {
    const upd = () => { autoScaleFactor = computeAutoScale(); };
    upd();
    window.addEventListener('resize', upd);
    return () => window.removeEventListener('resize', upd);
  });

  function handleContentScroll() {
    if (!scrollEl) return;
    const st = scrollEl.scrollTop;
    const viewKey = `${activeTab}:${browseTab}:${mediaTab}:${activeSourceId}:${selectedWork?.url || ''}`;
    scrollPosMap.set(viewKey, st);
    // Progressive windowing expansion when nearing bottom of long lists (zero 1000-node DOM stalls!)
    const nearBottom = st + scrollEl.clientHeight >= scrollEl.scrollHeight - 420;
    if (nearBottom) {
      if (activeTab === 'library' && visibleLibCount < filteredLibrary.length) visibleLibCount += 48;
      if (activeTab === 'browse' && activeSourceId && !selectedWork && visibleSearchCount < searchResults.length) visibleSearchCount += 48;
      if (activeTab === 'history' && visibleHistCount < historyItems.length) visibleHistCount += 48;
    }
    if (!navAutoHide || (navPosition !== 'bottom_floating' && navPosition !== 'top')) {
      navHidden = false;
      return;
    }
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
    if (kind === 'err' && toastKind === 'err' && toastMsg === msg) {
      return;
    }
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

  // Filtered library by media tab + category + search + tri-state filters + sortMode (1:1 Android LibrarySettingsDialog)
  const filteredLibrary = $derived.by(() => {
    const matchTri = (state: TriState, cond: boolean) =>
      state === 'DISABLED' ? true : state === 'INCLUDE' ? cond : !cond;
    const base = libraryItems
      .filter((it) => it.contentType === mediaTab)
      .filter((it) => !downloadedOnly || (it.chaptersRead > 0 && it.category === 'Local'))
      .filter((it) => matchTri(libFilters.downloaded, it.category === 'Local'))
      .filter((it) => matchTri(libFilters.unread, it.chaptersTotal > it.chaptersRead))
      .filter((it) => matchTri(libFilters.started, it.chaptersRead > 0))
      .filter((it) => matchTri(libFilters.bookmarked, Boolean(it.favorite)))
      .filter((it) => matchTri(libFilters.completed, it.chaptersTotal > 0 && it.chaptersRead >= it.chaptersTotal))
      .filter((it) => selectedLibCat === 'ALL' || (it.category || 'Default') === selectedLibCat)
      .filter((it) => !libSearch.trim() || it.title.toLowerCase().includes(libSearch.toLowerCase()));
    const copy = [...base];
    const dir = libSortAsc ? 1 : -1;
    if (libSortMode === 'random') {
      const h = (s: string) => {
        let x = libRandomSeed | 0;
        for (let i = 0; i < s.length; i++) x = (Math.imul(x, 31) + s.charCodeAt(i)) | 0;
        return x >>> 0;
      };
      copy.sort((a, b) => h(a.stableId) - h(b.stableId));
    } else if (libSortMode === 'unread') {
      copy.sort((a, b) => ((a.chaptersTotal - a.chaptersRead) - (b.chaptersTotal - b.chaptersRead)) * dir);
    } else if (libSortMode === 'total') {
      copy.sort((a, b) => (a.chaptersTotal - b.chaptersTotal) * dir);
    } else if (libSortMode === 'last_update' || libSortMode === 'date_added' || libSortMode === 'last_read' || libSortMode === 'latest_chapter' || libSortMode === 'chapter_fetch_date') {
      copy.sort((a, b) => String(a.updatedAt || '').localeCompare(String(b.updatedAt || '')) * dir);
    } else {
      copy.sort((a, b) => a.title.localeCompare(b.title) * dir);
    }
    return copy;
  });

  const hiddenNsfwCount = $derived.by(() => {
    if (showNsfw) return 0;
    return allExtensionsForMedia.filter((e) => e.isNsfw && extMatchesEnabledLangs(e.lang, enabledExtLangs)).length;
  });
  const hiddenNsfwOtherLangsCount = $derived.by(() => {
    if (!showNsfw) return 0;
    return allExtensionsForMedia.filter((e) => e.isNsfw && !extMatchesEnabledLangs(e.lang, enabledExtLangs)).length;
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
      if (!inst) return false;
      if (e.versionName && inst.versionName && e.versionName.trim() === inst.versionName.trim()) return false;
      if (e.versionCode >= 100000 && inst.versionCode < 100000 && e.versionCode % 100000 === inst.versionCode) return false;
      return e.versionCode > inst.versionCode;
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

  // STRICT mediaTab separation (Section 13): NEVER show Manga extensions inside Anime -> Fontes or Novel -> Fontes!
  const installedForMedia = $derived.by(() =>
    installed.filter((ex) => {
      const mt = ex.mediaType
        || (ex.pkgName.toLowerCase().includes('animeextension') || (ex.repoUrl || '').toLowerCase().includes('anime-extensoes') ? 'anime'
        : (ex.repoUrl || '').toLowerCase().includes('novel-extensoes') || ex.extClass === 'novel-js' ? 'novel'
        : 'manga');
      return mt === mediaTab;
    })
  );

  const installedSourcesList = $derived.by(() => {
    const q = srcSearch.trim().toLowerCase();
    const rows: { pkgName: string; sourceId: string; name: string; lang: string; baseUrl: string; iconUrl: string; mediaType: string }[] = [];
    for (const ex of installedForMedia) {
      for (const s of ex.sources) {
        if (q && !s.name.toLowerCase().includes(q) && !ex.name.toLowerCase().includes(q)) continue;
        rows.push({
          pkgName: ex.pkgName,
          sourceId: s.id,
          name: s.name,
          lang: s.lang,
          baseUrl: s.baseUrl,
          iconUrl: ex.iconUrl || '',
          mediaType: ex.mediaType || mediaTab,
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
      mediaTab,
      browseTab,
      moreSection,
      settingsCategory,
      activeSourceId,
      activeExtPkg,
      activeSourceName,
      selectedWork,
      scrollTop: scrollEl?.scrollTop ?? 0,
    };
  }

  function applyNavSnap(s: (typeof navHistory)[number]) {
    activeTab = s.activeTab;
    mediaTab = s.mediaTab;
    browseTab = s.browseTab;
    moreSection = s.moreSection;
    settingsCategory = s.settingsCategory;
    activeSourceId = s.activeSourceId;
    activeExtPkg = s.activeExtPkg;
    activeSourceName = s.activeSourceName;
    selectedWork = s.selectedWork;
    requestAnimationFrame(() => { if (scrollEl) scrollEl.scrollTop = s.scrollTop; });
  }

  function pushNavHistory() {
    navHistory.push(snapshotNav());
    if (navHistory.length > 50) navHistory.shift();
    navForward = [];
  }

  function navigateBackContextual() {
    if (document.fullscreenElement) { document.exitFullscreen?.().catch(() => {}); return; }
    if (showShowcaseModal) { showShowcaseModal = false; return; }
    if (showSyncHelp) { showSyncHelp = false; return; }
    if (showTrackerModal) { showTrackerModal = false; return; }
    // Let SourceSettingsModal handle ESC itself so pending drafts flush BEFORE close!
    if (settingsModalTarget) return;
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
    if (activeTab === 'more' && moreSection === 'settings' && settingsCategory !== 'main') {
      settingsCategory = 'main';
      return;
    }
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
    const onMouseBtn = (e: MouseEvent) => {
      if (e.button === 3) { e.preventDefault(); e.stopPropagation(); navigateBackContextual(); }
      else if (e.button === 4) { e.preventDefault(); e.stopPropagation(); navigateForwardContextual(); }
    };
    window.addEventListener('keydown', onKey);
    window.addEventListener('mousedown', onMouseBtn, true);
    window.addEventListener('auxclick', onMouseBtn, true);
    return () => {
      window.removeEventListener('keydown', onKey);
      window.removeEventListener('mousedown', onMouseBtn, true);
      window.removeEventListener('auxclick', onMouseBtn, true);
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
    loadSetting('ext.autoCheckUpdates', (v) => { if (typeof v === 'boolean') autoCheckExtUpdates = v; });
    loadSetting('lib.skipDuplicates', (v) => { if (typeof v === 'boolean') skipDuplicates = v; });
    loadSetting('library.categories', (v) => { if (Array.isArray(v) && v.length > 0) libCategories = v; });
    loadSetting('library.displayMode', (v) => { if (typeof v === 'string') libDisplayMode = v as LibraryDisplayMode; });
    loadSetting('library.gridColumns', (v) => { if (typeof v === 'number') libGridColumns = v; });
    loadSetting('library.sortMode', (v) => { if (typeof v === 'string') libSortMode = v as LibrarySortKey; });
    loadSetting('library.sortAsc', (v) => { if (typeof v === 'boolean') libSortAsc = v; });
    loadSetting('library.filters', (v) => { if (v && typeof v === 'object') libFilters = { ...libFilters, ...v }; });
    loadSetting('library.overlays', (v) => { if (v && typeof v === 'object') { libOverlays = { ...libOverlays, ...v }; libShowUnreadBadge = libOverlays.unreadBadge; } });
    loadSetting('library.showCategoryTabs', (v) => { if (typeof v === 'boolean') libShowCategoryTabs = v; });
    loadSetting('library.showItemCount', (v) => { if (typeof v === 'boolean') libShowItemCount = v; });
    loadSetting('library.showUnreadBadge', (v) => { if (typeof v === 'boolean') libShowUnreadBadge = v; });
    loadSetting('perf.reduceMotion', (v) => { if (typeof v === 'boolean') perfReduceMotion = v; });
    loadSetting('perf.pauseMinimized', (v) => { if (typeof v === 'boolean') perfPauseMinimized = v; });
    loadSetting('perf.preloadPages', (v) => { if (typeof v === 'number') perfPreloadPages = v; });
    loadSetting('downloads.autoRemoveCompleted', (v) => { if (typeof v === 'boolean') downloadsAutoRemove = v; });
    loadSetting('downloads.recoverOnRestart', (v) => {
      if (typeof v === 'boolean') downloadsRecover = v;
      if (v) {
        loadSetting('downloads.pendingQueue', (q) => {
          if (Array.isArray(q) && q.length > 0 && downloads.length === 0) downloads = q;
        });
      }
    });
    loadSetting('discord.enabled', (v) => { if (typeof v === 'boolean') discordEnabled = v; });
    loadSetting('discord.applicationId', (v) => { if (typeof v === 'string') discordAppId = v; });
    loadSetting('discord.idleText', (v) => { if (typeof v === 'string') discordIdleText = v; });
    loadSetting('discord.hideInIncognito', (v) => { if (typeof v === 'boolean') discordHideInIncognito = v; });
    loadSetting('discord.showManga', (v) => { if (typeof v === 'boolean') discordShowManga = v; });
    loadSetting('discord.showAnime', (v) => { if (typeof v === 'boolean') discordShowAnime = v; });
    loadSetting('discord.showNovel', (v) => { if (typeof v === 'boolean') discordShowNovel = v; });
    loadSetting('discord.showAppNavigation', (v) => { if (typeof v === 'boolean') discordShowNav = v; });
    loadSetting('discord.hideNsfw', (v) => { if (typeof v === 'boolean') discordShieldNsfw = v; });
    loadSetting('security.lockAppAfterMinutes', (v) => { if (typeof v === 'number') securityLockMins = v; });
    loadSetting('track.autoUpdateMangaSync', (v) => { if (typeof v === 'boolean') autoTrackSync = v; });
    invoke<any>('showcase_get_snapshot')
      .then((s) => {
        const name = s?.profile?.displayName || s?.profile?.nickname || '';
        if (name) profileAvatarInitial = String(name).trim().slice(0, 1).toUpperCase() || 'N';
        if (s?.level) profileLevel = Number(s.level) || 1;
      })
      .catch(() => {});

    const onLibPref = (e: Event) => {
      const { key, value } = (e as CustomEvent).detail || {};
      if (key === 'library.categories' && Array.isArray(value)) libCategories = value;
      else if (key === 'library.displayMode') libDisplayMode = String(value);
      else if (key === 'library.gridColumns') libGridColumns = Number(value);
      else if (key === 'library.sortMode') libSortMode = String(value);
      else if (key === 'library.showCategoryTabs') libShowCategoryTabs = Boolean(value);
      else if (key === 'library.showItemCount') libShowItemCount = Boolean(value);
      else if (key === 'library.showUnreadBadge') libShowUnreadBadge = Boolean(value);
    };
    const onPerfPref = (e: Event) => {
      const { key, value } = (e as CustomEvent).detail || {};
      if (key === 'perf.reduceMotion') perfReduceMotion = Boolean(value);
      else if (key === 'perf.pauseMinimized') perfPauseMinimized = Boolean(value);
      else if (key === 'perf.preloadPages') perfPreloadPages = Number(value);
    };
    const onDlPref = (e: Event) => {
      const { key, value } = (e as CustomEvent).detail || {};
      if (key === 'downloads.autoRemoveCompleted') downloadsAutoRemove = Boolean(value);
      else if (key === 'downloads.recoverOnRestart') downloadsRecover = Boolean(value);
    };
    const onTrackPref = (e: Event) => {
      const { key, value } = (e as CustomEvent).detail || {};
      if (key === 'track.autoUpdateMangaSync') autoTrackSync = Boolean(value);
    };
    const markActivity = () => { lastActivityAt = Date.now(); };
    const lockTimer = window.setInterval(() => {
      if (securityLockMins > 0 && !appLocked && Date.now() - lastActivityAt > securityLockMins * 60000) {
        appLocked = true;
      }
    }, 15000);
    const onOpenDuplicates = () => { openDuplicatesScan(); };
    const onExtPref = (e: Event) => {
      const { key, value } = (e as CustomEvent).detail || {};
      if (key === 'ext.showNsfw') showNsfw = Boolean(value);
      else if (key === 'ext.enabledLangs' && Array.isArray(value)) enabledExtLangs = value;
      else if (key === 'ext.autoCheckUpdates') autoCheckExtUpdates = Boolean(value);
    };
    window.addEventListener('nox-library-pref-changed', onLibPref);
    window.addEventListener('nox-ext-prefs-changed', onExtPref);
    window.addEventListener('nox-perf-changed', onPerfPref);
    window.addEventListener('nox-downloads-pref-changed', onDlPref);
    window.addEventListener('nox-tracking-pref-changed', onTrackPref);
    window.addEventListener('nox-open-duplicates', onOpenDuplicates);
    window.addEventListener('pointerdown', markActivity, { passive: true });
    window.addEventListener('keydown', markActivity, { passive: true });

    invoke<LibraryItem[]>('list_library', { contentType: null }).then((v) => (libraryItems = v)).catch(() => {});
    invoke<InstalledExt[]>('list_installed_extensions').then((v) => (installed = v)).catch(() => {});
    invoke<ExtensionUpdateDto[]>('check_extension_updates', { refreshRepos: autoCheckExtUpdates }).then(async (v) => {
      extUpdatesList = v;
      if (autoCheckExtUpdates) {
        cachedCatalogs = await invoke<RepoCatalog[]>('get_cached_repo_catalogs', { mediaType: null }).catch(() => cachedCatalogs);
        savedRepos = await invoke<ExtensionRepoMeta[]>('list_extension_repos', { mediaType: null }).catch(() => savedRepos);
      }
    }).catch(() => {});
    invoke<any>('get_app_info').then((v) => (appInfo = v)).catch(() => {});
    refreshStorage(true);

    return () => {
      clearInterval(lockTimer);
      window.removeEventListener('nox-library-pref-changed', onLibPref);
      window.removeEventListener('nox-ext-prefs-changed', onExtPref);
      window.removeEventListener('nox-perf-changed', onPerfPref);
      window.removeEventListener('nox-downloads-pref-changed', onDlPref);
      window.removeEventListener('nox-tracking-pref-changed', onTrackPref);
      window.removeEventListener('nox-open-duplicates', onOpenDuplicates);
      window.removeEventListener('pointerdown', markActivity);
      window.removeEventListener('keydown', markActivity);
    };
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
    const existing = downloads.find((d) => d.id === taskId);
    if (existing?.status === 'running') {
      return;
    }
    downloads = [
      { id: taskId, title: `${selectedWork?.title || 'Obra'} — ${ch.name}`, subtitle: activeSourceName, progress: 15, status: 'running' },
      ...downloads.filter((d) => d.id !== taskId),
    ];
    if (downloadsRecover) saveSetting('downloads.pendingQueue', downloads.filter((d) => d.status !== 'done'));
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
        d.id === taskId ? { ...d, progress: 100, status: 'done', subtitle: `${res.pagesCount} pág(s) • ${res.savedPath}`, error: undefined } : d
      );
      if (downloadsAutoRemove) {
        setTimeout(() => {
          downloads = downloads.filter((d) => !(d.id === taskId && d.status === 'done'));
          if (downloadsRecover) saveSetting('downloads.pendingQueue', downloads.filter((d) => d.status !== 'done'));
        }, 1800);
      }
      if (downloadsRecover) saveSetting('downloads.pendingQueue', downloads.filter((d) => d.status !== 'done'));
      notify(`Capítulo salvo (${res.pagesCount} pág(s))!`);
      await refreshStorage(false);
    } catch (e) {
      const msg = typeof e === 'string' ? e : 'Erro no download.';
      downloads = downloads.map((d) => (d.id === taskId ? { ...d, progress: 0, status: 'error', error: msg } : d));
      if (downloadsRecover) saveSetting('downloads.pendingQueue', downloads.filter((d) => d.status !== 'done'));
      notify(msg, 'err');
    }
  }

  function nextChaptersToDownload(limit: number): any[] {
    if (workChapters.length === 0) return [];
    const chrono = [...workChapters].reverse();
    const lastUrl = historyItems.find((h) => h.mangaUrl === selectedWork?.url)?.chapterUrl || '';
    let startIdx = 0;
    if (lastUrl) {
      const foundIdx = chrono.findIndex((c) => c.url === lastUrl);
      if (foundIdx >= 0) {
        startIdx = foundIdx + 1 < chrono.length ? foundIdx + 1 : foundIdx;
      }
    }
    return chrono.slice(startIdx, startIdx + limit);
  }

  async function downloadChaptersBulk(chapters: any[]) {
    if (bulkDownloadBusy || !selectedWork || !activeSourceId || !activeExtPkg) return;
    const unique: any[] = [];
    const seen = new Set<string>();
    for (const ch of chapters) {
      if (!ch?.url || seen.has(ch.url)) continue;
      const tid = `${activeSourceId}:${ch.url}`;
      if (downloads.some((d) => d.id === tid && d.status === 'running')) continue;
      seen.add(ch.url);
      unique.push(ch);
    }
    if (unique.length === 0) {
      notify('Todos os capítulos selecionados já estão em download.');
      return;
    }
    bulkDownloadBusy = true;
    const workTitle = selectedWork?.title || 'Obra';
    const srcName = activeSourceName || 'Fonte';
    const newTasks: DownloadTask[] = unique.map((ch) => ({
      id: `${activeSourceId}:${ch.url}`,
      title: `${workTitle} — ${ch.name || 'Capítulo'}`,
      subtitle: srcName,
      progress: 10,
      status: 'running',
    }));
    const newIds = new Set(newTasks.map((t) => t.id));
    downloads = [...newTasks, ...downloads.filter((d) => !newIds.has(d.id))];
    if (downloadsRecover) saveSetting('downloads.pendingQueue', downloads.filter((d) => d.status !== 'done'));
    try {
      const res = await invoke<{
        total: number;
        succeeded: number;
        failed: number;
        items: Array<{
          chapterName: string;
          chapterUrl: string;
          ok: boolean;
          error?: string | null;
          savedPath?: string | null;
          pagesCount?: number;
        }>;
      }>('download_chapters_bulk', {
        pkgName: activeExtPkg,
        sourceId: activeSourceId,
        sourceName: srcName,
        mediaType: mediaTab,
        workTitle,
        chapters: unique.map((ch) => ({
          chapterName: ch.name || 'Capítulo',
          chapterUrl: ch.url,
        })),
        saveAsCbz: null,
      });
      const byUrl = new Map(res.items.map((it) => [it.chapterUrl, it]));
      downloads = downloads.map((d) => {
        if (!newIds.has(d.id)) return d;
        const chUrl = d.id.slice(activeSourceId.length + 1);
        const item = byUrl.get(chUrl);
        if (!item) return d;
        if (item.ok) {
          return {
            ...d,
            progress: 100,
            status: 'done',
            subtitle: `${item.pagesCount ?? 0} pág(s) • ${item.savedPath ?? ''}`,
            error: undefined,
          };
        }
        return {
          ...d,
          progress: 0,
          status: 'error',
          error: item.error || 'Erro no download.',
        };
      });
      if (downloadsAutoRemove) {
        const doneIds = new Set(
          res.items.filter((it) => it.ok).map((it) => `${activeSourceId}:${it.chapterUrl}`)
        );
        if (doneIds.size > 0) {
          setTimeout(() => {
            downloads = downloads.filter((d) => !(doneIds.has(d.id) && d.status === 'done'));
            if (downloadsRecover) saveSetting('downloads.pendingQueue', downloads.filter((d) => d.status !== 'done'));
          }, 1800);
        }
      }
      if (downloadsRecover) saveSetting('downloads.pendingQueue', downloads.filter((d) => d.status !== 'done'));
      notify(
        `Baixados: ${res.succeeded} | Falhas: ${res.failed}`,
        res.failed > 0 ? 'err' : 'ok'
      );
      if (res.succeeded > 0) await refreshStorage(false);
    } catch (e) {
      const msg = typeof e === 'string' ? e : 'Erro no download em lote.';
      downloads = downloads.map((d) =>
        newIds.has(d.id) ? { ...d, progress: 0, status: 'error', error: msg } : d
      );
      if (downloadsRecover) saveSetting('downloads.pendingQueue', downloads.filter((d) => d.status !== 'done'));
      notify(msg, 'err');
    } finally {
      bulkDownloadBusy = false;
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
      const targetType = activeTab === 'history' ? mediaTab : null;
      invoke<HistoryEntry[]>('list_reading_history', { contentType: targetType })
        .then((v) => {
          historyItems = v;
          if (activeTab === 'history' && scrollEl && historyScrollTop > 0) {
            requestAnimationFrame(() => { if (scrollEl) scrollEl.scrollTop = historyScrollTop; });
          }
        })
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
    } else if (sec === 'stats') {
      invoke<any>('get_library_stats').then((v) => (statsData = v)).catch(() => {});
    } else if (sec === 'settings') {
      settingsCategory = 'main';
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
    let okCount = 0;
    let failCount = 0;
    try {
      for (const r of savedRepos) {
        try {
          await invoke('add_or_fetch_repo', { url: r.url, mediaType: r.mediaType || 'manga' });
          okCount += 1;
        } catch {
          failCount += 1;
        }
      }
      cachedCatalogs = await invoke<RepoCatalog[]>('get_cached_repo_catalogs', { mediaType: null });
      savedRepos = await invoke<ExtensionRepoMeta[]>('list_extension_repos', { mediaType: null });
      extUpdatesList = await invoke<ExtensionUpdateDto[]>('check_extension_updates', { refreshRepos: false }).catch(() => extUpdatesList);
      notify(
        failCount > 0
          ? `Repositórios atualizados (${okCount} ok, ${failCount} falha(s)).`
          : `Repositórios atualizados (${okCount}).`,
        failCount > 0 ? 'err' : 'ok',
      );
    } catch (e) {
      notify(typeof e === 'string' ? e : 'Falha ao atualizar.', 'err');
    } finally {
      busy = false;
    }
  }

  async function checkExtUpdatesNow(refreshRepos = true) {
    busy = true;
    try {
      const found = await invoke<ExtensionUpdateDto[]>('check_extension_updates', { refreshRepos });
      extUpdatesList = found;
      if (refreshRepos) {
        cachedCatalogs = await invoke<RepoCatalog[]>('get_cached_repo_catalogs', { mediaType: null });
        savedRepos = await invoke<ExtensionRepoMeta[]>('list_extension_repos', { mediaType: null });
      }
      notify(found.length > 0 ? `${found.length} atualização(ões) de extensão disponível(is)!` : 'Todas as extensões estão atualizadas.');
    } catch (e) {
      notify(typeof e === 'string' ? e : 'Erro verificando atualizações de extensões.', 'err');
    } finally {
      busy = false;
    }
  }

  async function updateSingleExtensionSafe(ext: RepoExtension) {
    busy = true;
    const taskId = `ext-upd:${ext.pkgName}`;
    extInstallTasks = [
      { id: taskId, title: `Atualizar ${ext.name}`, subtitle: `v${ext.versionName}`, progress: 30, status: 'running' },
      ...extInstallTasks.filter((d) => d.id !== taskId),
    ];
    try {
      await invoke<InstalledExt>('update_extension', {
        repoUrl: ext.repoUrl || cachedCatalogs[0]?.repoUrl || '',
        entry: ext,
      });
      installed = await invoke<InstalledExt[]>('list_installed_extensions');
      extUpdatesList = await invoke<ExtensionUpdateDto[]>('check_extension_updates', { refreshRepos: false }).catch(() => []);
      extInstallTasks = extInstallTasks.filter((d) => d.id !== taskId);
      notify(`${ext.name} atualizada para v${ext.versionName} (preferências preservadas)!`);
    } catch (e) {
      const msg = typeof e === 'string' ? e : 'Falha ao atualizar extensão (versão anterior mantida).';
      extInstallTasks = extInstallTasks.map((d) => (d.id === taskId ? { ...d, status: 'error', error: msg } : d));
      notify(msg, 'err');
    } finally {
      busy = false;
    }
  }

  async function updateAllExtensionsSafe() {
    busy = true;
    try {
      const res = await invoke<{ updated: string[]; failed: [string, string][] }>('update_all_extensions');
      installed = await invoke<InstalledExt[]>('list_installed_extensions');
      extUpdatesList = await invoke<ExtensionUpdateDto[]>('check_extension_updates', { refreshRepos: false }).catch(() => []);
      notify(`Atualização em lote: ${res.updated.length} atualizada(s), ${res.failed.length} falha(s).`, res.failed.length > 0 ? 'err' : 'ok');
    } catch (e) {
      notify(typeof e === 'string' ? e : 'Erro na atualização em lote.', 'err');
    } finally {
      busy = false;
    }
  }

  async function installSingleExtension(ext: RepoExtension) {
    busy = true;
    const taskId = `ext:${ext.pkgName}`;
    extInstallTasks = [
      { id: taskId, title: ext.name, subtitle: `v${ext.versionName}`, progress: 30, status: 'running' },
      ...extInstallTasks.filter((d) => d.id !== taskId),
    ];
    try {
      await invoke<InstalledExt>('install_extension', {
        repoUrl: ext.repoUrl || cachedCatalogs[0]?.repoUrl || '',
        entry: ext,
      });
      installed = await invoke<InstalledExt[]>('list_installed_extensions');
      extInstallTasks = extInstallTasks.filter((d) => d.id !== taskId);
      notify(`${ext.name} instalada.`);
    } catch (e) {
      const msg = typeof e === 'string' ? e : 'Falha ao instalar extensão.';
      extInstallTasks = extInstallTasks.map((d) => (d.id === taskId ? { ...d, status: 'error', error: msg } : d));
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
    pushNavHistory();
    activeExtPkg = pkgName;
    activeSourceId = sourceId;
    activeSourceName = name;
    selectedWork = null;
    workChapters = [];
    searchResults = [];
    browseQuery = '';
    sourceMode = 'popular';
    sourceFilters = [];
    showSourceFilters = false;
    const extObj = installed.find((e) => e.pkgName === pkgName);
    const srcMeta = extObj?.sources?.find((s) => String(s.id) === String(sourceId)) as any;
    sourceSupportsLatest = Boolean(srcMeta?.supportsLatest ?? true);
    if (mediaTab !== 'novel' && extObj?.extClass !== 'novel-js') {
      invoke<any>('get_source_filters', { pkgName, sourceId, mediaType: mediaTab })
        .then((res) => {
          if (activeSourceId !== sourceId) return;
          if (typeof res?.supportsLatest === 'boolean') sourceSupportsLatest = res.supportsLatest;
          if (Array.isArray(res?.filters)) sourceFilters = res.filters;
        })
        .catch(() => {});
    }
    await runSourceSearch('popular');
  }

  async function fetchCoverLazy(url: string | undefined, pkgOverride?: string, srcOverride?: string, thumb = true) {
    const pkg = pkgOverride || activeExtPkg;
    const sid = srcOverride || activeSourceId;
    if (!url) return;
    const cacheId = thumb ? `t:${url}` : `f:${url}`;
    if (coverCache.has(cacheId) || coverInFlight.has(cacheId) || coverFailed.get(cacheId)) return;
    // Already hydrated platform URL (http://noxcover.localhost/..., noxthumb://localhost/..., noxcover://localhost/...)
    if (url.startsWith('noxcover://localhost/') || url.startsWith('noxthumb://localhost/') || url.includes('noxcover.localhost/') || url.includes('noxthumb.localhost/')) {
      coverCache.set(cacheId, url);
      coverCache.set(url, url);
      return;
    }
    if (!sid && !url.startsWith('noxcover://') && !url.startsWith('http')) return;
    coverInFlight.add(cacheId);
    try {
      const protoUrl = await invoke<string>('resolve_cover_url', {
        pkgName: pkg || '',
        sourceId: sid || 'local',
        url,
        thumb,
      });
      if (protoUrl) {
        coverCache.set(cacheId, protoUrl);
        if (!thumb || !coverCache.has(url)) coverCache.set(url, protoUrl);
      } else {
        coverFailed.set(cacheId, true);
      }
    } catch {
      coverFailed.set(cacheId, true);
    } finally {
      coverInFlight.delete(cacheId);
    }
  }

  function coverDisplaySrc(rawUrl: string | undefined, thumb = true): string {
    if (!rawUrl) return '';
    const cacheId = thumb ? `t:${rawUrl}` : `f:${rawUrl}`;
    const hit = coverCache.get(cacheId) || coverCache.get(rawUrl);
    if (hit) return hit;
    if (rawUrl.startsWith('noxcover://localhost/') || rawUrl.startsWith('noxthumb://localhost/') || rawUrl.includes('noxcover.localhost/') || rawUrl.includes('noxthumb.localhost/')) {
      return rawUrl;
    }
    return '';
  }

  function handleCoverError(rawUrl: string | undefined, pkgOverride?: string, srcOverride?: string, thumb = true) {
    if (!rawUrl) return;
    const cacheId = thumb ? `t:${rawUrl}` : `f:${rawUrl}`;
    // Retry once via full-res or backend resolve if thumbnail failed
    if (thumb && rawUrl.includes('noxthumb')) {
      const fallbackFull = rawUrl.replace('noxthumb', 'noxcover');
      coverCache.set(cacheId, fallbackFull);
      return;
    }
    coverFailed.set(cacheId, true);
    if (rawUrl.startsWith('http')) {
      coverCache.delete(cacheId);
      fetchCoverLazy(rawUrl, pkgOverride, srcOverride, false);
    }
  }

  async function runSourceSearch(modeOverride?: 'popular' | 'latest' | 'search') {
    if (!activeExtPkg || !activeSourceId) return;
    const mode = modeOverride ?? (browseQuery.trim() ? 'search' : sourceMode);
    sourceMode = mode;
    const gen = ++searchGen;
    busy = true;
    searchLoading = true;
    searchError = null;
    visibleSearchCount = 60;
    try {
      const extObj = installed.find((e) => e.pkgName === activeExtPkg);
      const isNovel = mediaTab === 'novel' || extObj?.extClass === 'novel-js';
      const activeFilters = sourceFilters.length > 0 ? sourceFilters : null;
      let nextResults: any[] = [];
      let nextRt = '';
      if (isNovel) {
        const pluginUrl = extObj?.repoUrl || '';
        const baseSite = extObj?.sources?.[0]?.baseUrl || '';
        const res: any = mode === 'search' && browseQuery.trim()
          ? await invoke('novel_search', { pluginUrl, site: baseSite, query: browseQuery, page: 1 })
          : await invoke('novel_popular', { pluginUrl, site: baseSite, page: 1 });
        nextResults = res?.novels ?? [];
        nextRt = res?.runtime || '';
      } else if (mediaTab === 'anime') {
        const res: any = mode === 'latest'
          ? await invoke('anime_latest', { pkgName: activeExtPkg, sourceId: activeSourceId, page: 1 })
          : mode === 'popular' && !browseQuery.trim() && !activeFilters
            ? await invoke('anime_popular', { pkgName: activeExtPkg, sourceId: activeSourceId, page: 1 })
            : await invoke('anime_search', { pkgName: activeExtPkg, sourceId: activeSourceId, query: browseQuery, page: 1, filters: activeFilters });
        nextResults = res?.animes ?? [];
      } else {
        const res: any = mode === 'latest'
          ? await invoke('manga_latest', { pkgName: activeExtPkg, sourceId: activeSourceId, page: 1 })
          : mode === 'popular' && !browseQuery.trim() && !activeFilters
            ? await invoke('manga_popular', { pkgName: activeExtPkg, sourceId: activeSourceId, page: 1 })
            : await invoke('search_manga', { pkgName: activeExtPkg, sourceId: activeSourceId, query: browseQuery, page: 1, filters: activeFilters });
        nextResults = res?.mangas ?? [];
      }
      if (gen !== searchGen) return; // drop stale response!
      searchResults = nextResults;
      if (nextRt) novelRuntimeLabel = nextRt;
      // Fetch cover thumbnails in gentle parallel batches via binary noxthumb:// protocol
      const pkgSnap = activeExtPkg;
      const sidSnap = activeSourceId;
      const urls = searchResults.map((m) => m.thumbnailUrl).filter((u) => u && !coverCache.has(`t:${u}`));
      (async () => {
        for (let i = 0; i < urls.length; i += 6) {
          if (gen !== searchGen) return;
          await Promise.all(urls.slice(i, i + 6).map((u) => fetchCoverLazy(u, pkgSnap, sidSnap, true)));
        }
      })();
    } catch (e) {
      if (gen === searchGen) searchError = toFriendlyError(e);
    } finally {
      if (gen === searchGen) {
        searchLoading = false;
        busy = false;
      }
    }
  }

  async function openWorkDetails(work: any) {
    const gen = ++detailsGen;
    pushNavHistory();
    selectedWork = work;
    workSynopsisExpanded = false;
    workChapters = [];
    chaptersError = null;
    detailsLoading = true;
    busy = true;
    if (work.thumbnailUrl) fetchCoverLazy(work.thumbnailUrl, activeExtPkg, activeSourceId, false);
    try {
      const extObj = installed.find((e) => e.pkgName === activeExtPkg);
      const isNovel = mediaTab === 'novel' || extObj?.extClass === 'novel-js';
      if (isNovel) {
        const det: any = await invoke('novel_details', {
          pluginUrl: extObj?.repoUrl || '',
          url: work.url,
          path: work.path || null,
        });
        if (gen !== detailsGen) return;
        if (det) {
          selectedWork = { ...work, ...det, thumbnailUrl: det.thumbnailUrl || work.thumbnailUrl };
          workChapters = Array.isArray(det.chapters) ? det.chapters : [];
          novelRuntimeLabel = det.runtime || '';
          if (selectedWork.thumbnailUrl) fetchCoverLazy(selectedWork.thumbnailUrl, activeExtPkg, activeSourceId, false);
        }
        return;
      }
      const details: any = mediaTab === 'anime'
        ? await invoke('anime_details', {
            pkgName: activeExtPkg,
            sourceId: activeSourceId,
            url: work.url,
          }).catch(() => null)
        : await invoke('get_manga_details', {
            pkgName: activeExtPkg,
            sourceId: activeSourceId,
            mangaUrl: work.url,
            title: work.title || '',
            memoJson: work.memoJson || null,
          }).catch(() => null);
      if (gen !== detailsGen) return;
      if (details) {
        const merged: any = { ...work };
        for (const [k, v] of Object.entries(details)) {
          if (v !== '' && v !== null && v !== undefined && !(k === 'status' && v === 0 && work.status)) {
            merged[k] = v;
          }
        }
        selectedWork = merged;
        if (merged.thumbnailUrl && merged.thumbnailUrl !== work.thumbnailUrl) {
          fetchCoverLazy(merged.thumbnailUrl, activeExtPkg, activeSourceId, false);
        }
      }
      if (mediaTab === 'anime') {
        const eps: any = await invoke('anime_episodes', {
          pkgName: activeExtPkg,
          sourceId: activeSourceId,
          url: work.url,
        });
        if (gen !== detailsGen) return;
        workChapters = Array.isArray(eps?.episodes) ? eps.episodes : [];
      } else {
        const chs: any = await invoke('get_chapter_list', {
          pkgName: activeExtPkg,
          sourceId: activeSourceId,
          mangaUrl: work.url,
          title: work.title || '',
          memoJson: work.memoJson || (selectedWork?.memoJson ?? null),
        });
        if (gen !== detailsGen) return;
        workChapters = Array.isArray(chs) ? chs : Array.isArray(chs?.chapters) ? chs.chapters : [];
      }
    } catch (e) {
      if (gen === detailsGen) chaptersError = toFriendlyError(e);
    } finally {
      if (gen === detailsGen) {
        detailsLoading = false;
        busy = false;
      }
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
      coverUrl: coverRefForDb(work.thumbnailUrl),
      category: 'Default',
      favorite: true,
      chaptersRead: 0,
      chaptersTotal: workChapters.length,
    };
    await invoke('upsert_library_item', { item });
    libraryItems = await invoke<LibraryItem[]>('list_library', { contentType: null });
    notify('Adicionado à biblioteca!');
  }

  function coverRefForDb(rawUrl: string | undefined): string | null {
    if (!rawUrl) return null;
    const cached = coverCache.get(`f:${rawUrl}`) || coverCache.get(`t:${rawUrl}`) || coverCache.get(rawUrl);
    if (cached && (cached.startsWith('noxcover://') || cached.startsWith('noxthumb://') || cached.includes('noxcover.localhost') || cached.includes('noxthumb.localhost'))) {
      const key = cached.split('/').pop() || '';
      if (key) return `noxcover://${key}`;
    }
    return rawUrl.startsWith('data:') ? null : rawUrl;
  }

  $effect(() => {
    if (searchLoading) return; // P0-07: never compete with active source search
    // Hydrate remote HTTP covers inside Library & History lazily using thumbs
    const libBatch = filteredLibrary.slice(0, visibleLibCount).filter((x) => x.coverUrl && /^https?:\/\//i.test(x.coverUrl) && !coverCache.has(`t:${x.coverUrl}`));
    for (const it of libBatch.slice(0, 8)) {
      fetchCoverLazy(it.coverUrl, '', String(it.sourceId || 'local'), true);
    }
    const histBatch = historyItems.slice(0, visibleHistCount).filter((h) => h.coverUrl && /^https?:\/\//i.test(h.coverUrl) && !coverCache.has(`t:${h.coverUrl}`));
    for (const h of histBatch.slice(0, 8)) {
      fetchCoverLazy(h.coverUrl, h.sourcePkg, h.sourceId, true);
    }
  });

  async function openChapter(ch: any, resumePageIdx = 0, resumePosSec = 0) {
    const extObj = installed.find((e) => e.pkgName === activeExtPkg);
    const isNovel = mediaTab === 'novel' || extObj?.extClass === 'novel-js';

    if (isNovel) {
      novelLoading = true;
      novelReaderOpen = true;
      novelChapterTitle = ch.name || '';
      novelChapterUrl = ch.url;
      novelScrollRatio = resumePosSec;
      novelChapterText = '';
      try {
        const res: any = await invoke('novel_chapter_content', {
          pluginUrl: extObj?.repoUrl || '',
          url: ch.url,
          path: ch.path || null,
        });
        novelChapterText = res?.text || '';
        novelRuntimeLabel = res?.runtime || '';
        syncDiscordPresence('novel', selectedWork?.title || activeSourceName, ch.name || '', false);
        if (!incognitoMode && selectedWork?.title && selectedWork?.url) {
          invoke('record_reading_history', {
            item: {
              contentType: 'novel',
              mangaTitle: selectedWork.title,
              mangaUrl: selectedWork.url,
              chapterName: ch.name || '',
              chapterUrl: ch.url,
              sourcePkg: activeExtPkg,
              sourceId: activeSourceId,
              coverUrl: coverRefForDb(selectedWork.thumbnailUrl),
              pageIndex: 0,
              positionSec: resumePosSec,
              durationSec: 1,
              readAt: new Date().toISOString(),
            },
          }).catch(() => {});
          autoPushTrackers(activeSourceId, selectedWork.url || selectedWork.title, 'novel', ch.name || '');
        }
      } catch (e) {
        notify(typeof e === 'string' ? e : 'Falha ao carregar capítulo da novel.', 'err');
      } finally {
        novelLoading = false;
      }
      return;
    }

    if (mediaTab === 'anime') {
      busy = true;
      try {
        const res: any = await invoke('anime_videos', {
          pkgName: activeExtPkg,
          sourceId: activeSourceId,
          url: ch.url,
        });
        const vids: any[] = (res?.videos ?? []).filter((v: any) => v?.url);
        const playable = vids[0];
        if (!playable) {
          notify('Nenhum servidor de vídeo disponível para este episódio.', 'err');
          return;
        }
        // Check saved episode progress if caller didn't supply explicit start
        let startSec = resumePosSec;
        if (!startSec && selectedWork?.url) {
          const saved = await invoke<any>('get_chapter_progress', {
            contentType: 'anime',
            sourcePkg: activeExtPkg,
            mangaUrl: selectedWork.url,
            chapterUrl: ch.url,
          }).catch(() => null);
          if (saved?.positionSec && saved.positionSec > 5 && (!saved.durationSec || saved.positionSec / saved.durationSec < 0.92)) {
            startSec = saved.positionSec;
          }
        }
        // Launch TRUE full-window immersive player (NEVER navigate to Settings -> Player!)
        // History is ONLY recorded inside VideoPlayer's onPlaybackStarted AFTER mpv_load succeeds!
        playerOpenUrl = playable.url;
        playerOpenTitle = selectedWork?.title || activeSourceName || 'Anime';
        playerEpisodeName = ch.name || '';
        playerEpisodeUrl = ch.url;
        playerWorkUrl = selectedWork?.url || '';
        playerSourcePkg = activeExtPkg;
        playerSourceId = activeSourceId;
        playerCoverUrl = coverRefForDb(selectedWork?.thumbnailUrl) || '';
        playerStartSec = startSec;
        playerHeaders = playable.headers || {};
        playerVideoOptions = vids.map((v: any) => ({ url: v.url, quality: v.quality, headers: v.headers || {} }));
        playerEpisodes = workChapters.map((e: any) => ({ url: e.url, name: e.name, episodeNumber: e.episodeNumber }));
      } catch (e) {
        notify(typeof e === 'string' ? e : 'Falha ao extrair vídeo do episódio.', 'err');
      } finally {
        busy = false;
      }
      return;
    }

    activeChapter = ch;
    let initPage = resumePageIdx;
    if (!initPage && selectedWork?.url) {
      const saved = await invoke<any>('get_chapter_progress', {
        contentType: 'manga',
        sourcePkg: activeExtPkg,
        mangaUrl: selectedWork.url,
        chapterUrl: ch.url,
      }).catch(() => null);
      if (saved?.pageIndex && saved.pageIndex > 0) initPage = saved.pageIndex;
    }
    readerPageIdx = initPage;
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
        memoJson: ch.memoJson || null,
      });
      readerPages = Array.isArray(list) ? list : Array.isArray(list?.pages) ? list.pages : [];
      if (!incognitoMode && selectedWork?.title && selectedWork?.url) {
        invoke('record_reading_history', {
          item: {
            contentType: 'manga',
            mangaTitle: selectedWork.title,
            mangaUrl: selectedWork.url,
            chapterName: ch.name || '',
            chapterUrl: ch.url,
            sourcePkg: activeExtPkg,
            sourceId: activeSourceId,
            coverUrl: coverRefForDb(selectedWork.thumbnailUrl),
            pageIndex: initPage,
            positionSec: 0,
            durationSec: 0,
            readAt: new Date().toISOString(),
          },
        }).catch(() => {});
        autoPushTrackers(activeSourceId, selectedWork.url || selectedWork.title, 'manga', ch.name || '');
      }
    } catch (e) {
      chapterError = toFriendlyError(e);
    } finally {
      chapterOpening = false;
      busy = false;
    }
  }

  async function resumeHistoryEntry(h: HistoryEntry, openDetailsOnly = false) {
    if (scrollEl) historyScrollTop = scrollEl.scrollTop;
    activeExtPkg = h.sourcePkg;
    activeSourceId = h.sourceId;
    const targetMedia = (h.contentType === 'anime' || h.contentType === 'novel' ? h.contentType : 'manga') as MediaTab;
    const extObj = installed.find((e) => e.pkgName === h.sourcePkg)
      || installed.find((e) => (e.mediaType || 'manga') === targetMedia && e.sources.some((s) => s.id === h.sourceId));
    activeSourceName = extObj?.name || h.sourcePkg.split('.').pop() || 'Fonte';
    mediaTab = targetMedia;
    selectedWork = {
      title: h.mangaTitle,
      url: h.mangaUrl,
      thumbnailUrl: h.coverUrl || '',
      coverUrl: h.coverUrl || '',
    };
    if (openDetailsOnly) {
      activeTab = 'browse';
      await openWorkDetails(selectedWork);
      return;
    }
    if (targetMedia === 'anime') {
      busy = true;
      try {
        const epsRes: any = await invoke('anime_episodes', { pkgName: h.sourcePkg, sourceId: h.sourceId, url: h.mangaUrl }).catch(() => null);
        workChapters = Array.isArray(epsRes?.episodes) ? epsRes.episodes : [];
        await openChapter({ url: h.chapterUrl, name: h.chapterName }, 0, h.positionSec || 0);
      } finally {
        busy = false;
      }
    } else if (targetMedia === 'novel') {
      await openChapter({ url: h.chapterUrl, name: h.chapterName }, 0, h.positionSec || 0);
    } else {
      await openChapter({ url: h.chapterUrl, name: h.chapterName }, h.pageIndex || 0, 0);
    }
  }

  async function deleteHistoryRow(h: HistoryEntry) {
    await invoke('delete_history_item', {
      contentType: h.contentType,
      sourcePkg: h.sourcePkg,
      mangaUrl: h.mangaUrl,
    }).catch(() => {});
    historyItems = historyItems.filter(
      (x) => !(x.contentType === h.contentType && x.sourcePkg === h.sourcePkg && x.mangaUrl === h.mangaUrl)
    );
    historyCtxItem = null;
    notify('Removido do histórico.');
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

  function syncDiscordPresence(kind: 'nav' | 'manga' | 'anime' | 'novel', title = '', detail = '', isNsfw = false) {
    if (!discordEnabled) return;
    if (incognitoMode && discordHideInIncognito) return;
    if (kind === 'manga' && !discordShowManga) return;
    if (kind === 'anime' && !discordShowAnime) return;
    if (kind === 'novel' && !discordShowNovel) return;
    if (kind === 'nav' && !discordShowNav) return;
    const verb = kind === 'anime' ? 'Assistindo' : kind === 'manga' || kind === 'novel' ? 'Lendo' : 'Navegando';
    invoke('discord_update_presence', {
      appId: discordAppId || '',
      payload: {
        state: kind === 'nav' ? discordIdleText : detail,
        details: kind === 'nav' ? 'Project Nox Desktop' : title,
        isNsfw,
        shieldNsfw: discordShieldNsfw,
        mediaVerb: verb,
      },
    }).catch(() => {});
  }

  function autoPushTrackers(sourceId: string, workRef: string, mediaType: 'manga' | 'anime' | 'novel', chapterName: string) {
    if (!autoTrackSync || incognitoMode || !workRef) return;
    const match = String(chapterName || '').match(/(\d+(?:\.\d+)?)/);
    if (!match) return;
    const num = Math.floor(Number(match[1]));
    if (!Number.isFinite(num) || num <= 0) return;
    const workKey = `${sourceId || 'local'}:${workRef}`;
    invoke<any[]>('list_work_trackers', { workKey })
      .then((linked) => {
        for (const tr of linked || []) {
          if (!tr?.remoteId || !tr?.serviceId) continue;
          const prev = Number(tr.progress) || 0;
          if (num <= prev) continue;
          invoke('tracker_push_progress', {
            serviceId: tr.serviceId,
            remoteId: String(tr.remoteId),
            mediaType,
            status: tr.status || 'READING',
            progress: num,
            score: typeof tr.score === 'number' && tr.score > 0 ? tr.score : null,
          }).catch(() => {});
        }
      })
      .catch(() => {});
  }

  const pageTitle = $derived.by(() => {
    if (activeTab === 'browse' && activeSourceId && selectedWork) {
      return workOriginTab === 'library' ? t.library : workOriginTab === 'history' ? t.history : (activeSourceName || t.browse);
    }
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

<div class="app theme-{theme} layout-{layout === 'Yōkai' ? 'yokai' : layout.toLowerCase()} navpos-{navPosition}" class:reduce-motion={perfReduceMotion} dir={isRtl ? 'rtl' : 'ltr'}>
  <CosmicBackground {theme} paused={(perfPauseMinimized && motionPaused) || perfReduceMotion || Boolean(activeChapter) || Boolean(playerOpenUrl) || novelReaderOpen} />

  <!-- Navigation Bar (Default: Android floating bottom pill; configurable: top, left, right) -->
  {#if !activeChapter && !playerOpenUrl}
    <NavigationBar
      items={visibleTabs.map((v) => ({
        ...v,
        badge: v.id === 'browse' ? updatesExtensionsFiltered.length : 0,
      }))}
      active={activeTab === 'browse' && selectedWork ? workOriginTab : activeTab}
      position={navPosition}
      layoutStyle={layout}
      hidden={navHidden}
      onSelect={(id) => {
        activeTab = id;
        workOriginTab = id;
        navHidden = false;
        if (id === 'more') moreSection = 'root';
        syncDiscordPresence('nav');
        const viewKey = `${id}:${browseTab}:${mediaTab}:${activeSourceId}:${selectedWork?.url || ''}`;
        tick().then(() => { if (scrollEl) scrollEl.scrollTop = scrollPosMap.get(viewKey) || 0; });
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
        {#if activeTab === 'library' && libShowItemCount && filteredLibrary.length > 0}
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
        <button
          type="button"
          class="icon-btn"
          title="Perfil e Vitrine (Nível {profileLevel})"
          aria-label="Perfil e Vitrine"
          onclick={() => (showShowcaseModal = true)}
          style="width:36px;height:36px;border-radius:999px;background:linear-gradient(145deg,#7e22ce,#581c87);border:1px solid rgba(251,191,36,0.75);color:#fff;font-weight:800;font-size:0.86rem"
        >{profileAvatarInitial}</button>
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
          <button type="button" class="icon-btn" onclick={() => (showLibSettings = true)} title="Filtrar, ordenar e visualizar" aria-label="Filtrar, ordenar e visualizar">
            <Icon name="filterList" size={20} />
          </button>
          {#if filteredLibrary.length > 0}
            <button type="button" class="btn btn-tonal" onclick={openDuplicatesScan} title="Buscar obras duplicadas na biblioteca">
              <Icon name="search" size={16} /> <span>Duplicados</span>
            </button>
            <button class="btn btn-tonal" onclick={() => { activeTab = 'more'; openMoreSection('local'); }}>
              <Icon name="folder" size={16} /> <span>{t.localFolder}</span>
            </button>
          {/if}
        </div>

        {#if libShowCategoryTabs && libCategories.length > 1}
          <div style="display:flex;gap:6px;flex-wrap:wrap;margin-bottom:10px">
            <button type="button" class="chip" class:active={selectedLibCat === 'ALL'} onclick={() => (selectedLibCat = 'ALL')}>Todas</button>
            {#each libCategories as cat}
              <button type="button" class="chip" class:active={selectedLibCat === cat} onclick={() => (selectedLibCat = cat)}>{cat === 'Default' ? 'Padrão' : cat}</button>
            {/each}
          </div>
        {/if}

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
        {:else if libDisplayMode === 'list'}
          <div class="chapter-list">
            {#each filteredLibrary.slice(0, visibleLibCount) as item (item.stableId)}
              {@const libSrc = coverDisplaySrc(item.coverUrl, true)}
              <button class="chapter-row history-clickable" oncontextmenu={(e) => { e.preventDefault(); libCtxItem = item; }} onclick={() => {
                pushNavHistory();
                const itemMedia = item.contentType || mediaTab || 'manga';
                const matchExt = installed.find((ex) => (ex.mediaType || 'manga') === itemMedia && ex.sources.some((s) => String(s.id) === String(item.sourceId)));
                if (matchExt) {
                  activeExtPkg = matchExt.pkgName;
                  activeSourceId = String(item.sourceId);
                  activeSourceName = matchExt.sources.find((s) => String(s.id) === String(item.sourceId))?.name || matchExt.name;
                } else {
                  activeSourceId = String(item.sourceId || 'local');
                }
                workOriginTab = 'library';
                selectedWork = item;
                activeTab = 'browse';
                if (matchExt) openWorkDetails(item);
              }}>
                <div style="width:42px;height:58px;border-radius:8px;overflow:hidden;flex-shrink:0;background:var(--surface-high);display:flex;align-items:center;justify-content:center">
                  {#if libSrc}<img src={libSrc} alt={item.title} style="width:100%;height:100%;object-fit:cover" loading="lazy" decoding="async" onerror={() => handleCoverError(item.coverUrl, '', String(item.sourceId || 'local'), true)} />{:else}{item.title.slice(0, 1).toUpperCase()}{/if}
                </div>
                <div style="flex:1;min-width:0;text-align:start"><strong>{item.title}</strong><div style="font-size:12px;color:var(--text-dim)">{(item.category || 'Default') === 'Default' ? 'Padrão' : item.category}</div></div>
                {#if libOverlays.unreadBadge && libShowUnreadBadge && item.chaptersTotal > item.chaptersRead}<span class="unread-badge" style="position:static">{item.chaptersTotal - item.chaptersRead}</span>{/if}
              </button>
            {/each}
          </div>
          {#if visibleLibCount < filteredLibrary.length}
            <div style="text-align:center;margin:18px 0">
              <button class="btn btn-tonal btn-sm" onclick={() => (visibleLibCount += 60)}>
                Mostrar mais ({filteredLibrary.length - visibleLibCount} restantes)
              </button>
            </div>
          {/if}
        {:else}
          <VirtualGrid
            items={filteredLibrary}
            minItemWidth={libDisplayMode === 'comfortable_grid' ? 190 : 164}
            itemHeight={libDisplayMode === 'cover_only_grid' ? 248 : 268}
            gap={14}
            scrollEl={scrollEl}
            columnsOverride={libGridColumns}
            getKey={(it) => it.stableId}
          >
            {#snippet children(item)}
              {@const libSrc = coverDisplaySrc(item.coverUrl, true)}
              <button class="media-card" style="width:100%;height:100%" oncontextmenu={(e) => { e.preventDefault(); libCtxItem = item; }} onclick={() => {
                pushNavHistory();
                const itemMedia = item.contentType || mediaTab || 'manga';
                const matchExt = installed.find((ex) => (ex.mediaType || 'manga') === itemMedia && ex.sources.some((s) => String(s.id) === String(item.sourceId)));
                if (matchExt) {
                  activeExtPkg = matchExt.pkgName;
                  activeSourceId = String(item.sourceId);
                  activeSourceName = matchExt.sources.find((s) => String(s.id) === String(item.sourceId))?.name || matchExt.name;
                } else {
                  activeSourceId = String(item.sourceId || 'local');
                }
                workOriginTab = 'library';
                selectedWork = item;
                activeTab = 'browse';
                if (matchExt) openWorkDetails(item);
              }}>
                <div class="cover-wrap">
                  {#if libSrc}
                    <img src={libSrc} alt={item.title} loading="lazy" decoding="async" onerror={() => handleCoverError(item.coverUrl, '', String(item.sourceId || 'local'), true)} />
                  {:else}
                    <div class="cover-fallback">{item.title.slice(0, 1).toUpperCase()}</div>
                  {/if}
                  {#if libOverlays.unreadBadge && libShowUnreadBadge && item.chaptersTotal > item.chaptersRead}
                    <span class="unread-badge">{item.chaptersTotal - item.chaptersRead}</span>
                  {/if}
                  {#if libOverlays.localBadge && item.category === 'Local'}
                    <span class="unread-badge" style="top:8px;inset-inline-end:8px;inset-inline-start:auto;background:rgba(124,58,237,0.92);color:#fff">Local</span>
                  {/if}
                  {#if libDisplayMode !== 'cover_only_grid' && libDisplayMode !== 'cover_only'}
                    <div class="cover-scrim">
                      <span class="cover-title">{item.title}</span>
                    </div>
                  {/if}
                </div>
              </button>
            {/snippet}
          </VirtualGrid>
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

      <!-- === HISTORY (strictly isolated by mediaTab, clickable, deduped, contextual menu!) === -->
      {:else if activeTab === 'history'}
        {@const isolatedHistory = historyItems.filter((h) => h.contentType === mediaTab && (!historySearch.trim() || h.mangaTitle.toLowerCase().includes(historySearch.trim().toLowerCase()) || h.chapterName.toLowerCase().includes(historySearch.trim().toLowerCase())))}
        <div class="toolbar-row" style="max-width:860px;margin:0 auto 12px">
          <div class="search-box" style="flex:1;min-width:220px">
            <Icon name="search" size={18} />
            <input type="text" placeholder="Pesquisar no histórico..." bind:value={historySearch} />
          </div>
          {#if historyItems.some((h) => h.contentType === mediaTab)}
            <button type="button" class="btn btn-danger btn-sm" onclick={async () => {
              await invoke('clear_history', { contentType: mediaTab }).catch(() => {});
              historyItems = historyItems.filter((h) => h.contentType !== mediaTab);
              notify('Histórico limpo.');
            }}>Limpar</button>
          {/if}
        </div>
        {#if isolatedHistory.length === 0}
          <div class="empty-state">
            <div class="empty-icon-ring"><Icon name="history" size={34} /></div>
            <h3>{t.noHistoryTitle}</h3>
            <p>Suas leituras e episódios de {mediaTab === 'anime' ? 'anime' : mediaTab === 'novel' ? 'light novel' : 'mangá'} aparecerão aqui.</p>
          </div>
        {:else}
          {@const nowMs = Date.now()}
          {@const dayMs = 86400000}
          {@const groupedHistory = [
            { label: 'Hoje', items: isolatedHistory.filter((h) => nowMs - new Date(h.readAt).getTime() < dayMs) },
            { label: 'Ontem', items: isolatedHistory.filter((h) => { const d = nowMs - new Date(h.readAt).getTime(); return d >= dayMs && d < 2 * dayMs; }) },
            { label: 'Esta semana', items: isolatedHistory.filter((h) => { const d = nowMs - new Date(h.readAt).getTime(); return d >= 2 * dayMs && d < 7 * dayMs; }) },
            { label: 'Anterior', items: isolatedHistory.filter((h) => nowMs - new Date(h.readAt).getTime() >= 7 * dayMs) },
          ].filter((g) => g.items.length > 0)}
          <div class="chapter-list" style="max-width:860px;margin:0 auto">
            {#each groupedHistory as group}
              <div style="font-size:12px;font-weight:700;text-transform:uppercase;letter-spacing:0.06em;color:var(--accent);padding:12px 4px 4px">{group.label}</div>
              {#each group.items as h (`${h.contentType}:${h.sourcePkg}:${h.mangaUrl}`)}
                <div
                  class="chapter-row history-clickable"
                  role="button"
                  tabindex="0"
                  title="Clique para continuar {mediaTab === 'anime' ? 'assistindo' : 'lendo'}"
                  onclick={() => resumeHistoryEntry(h, false)}
                  onkeydown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); resumeHistoryEntry(h, false); } }}
                  oncontextmenu={(e) => { e.preventDefault(); historyCtxItem = h; }}
                  style="gap:12px;align-items:center;cursor:pointer"
                >
                  <div style="width:46px;height:64px;border-radius:8px;overflow:hidden;flex-shrink:0;background:var(--surface-high);display:flex;align-items:center;justify-content:center">
                    {#if h.coverUrl && coverDisplaySrc(h.coverUrl, true)}
                      <img src={coverDisplaySrc(h.coverUrl, true)} alt={h.mangaTitle} style="width:100%;height:100%;object-fit:cover" loading="lazy" decoding="async" onerror={() => handleCoverError(h.coverUrl, h.sourcePkg, h.sourceId, true)} />
                    {:else}
                      <Icon name={h.contentType === 'anime' ? 'anime' : h.contentType === 'novel' ? 'novel' : 'manga'} size={18} />
                    {/if}
                  </div>
                  <div style="flex:1;min-width:0">
                    <strong style="font-size:14.5px;display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">{h.mangaTitle}</strong>
                    <div style="font-size:12.5px;color:var(--text-dim);white-space:nowrap;overflow:hidden;text-overflow:ellipsis">
                      {h.chapterName}{h.contentType === 'manga' && h.pageIndex > 0 ? ` · pág. ${h.pageIndex + 1}` : ''}{h.contentType === 'anime' && (h.positionSec || 0) > 5 ? ` · ${Math.floor((h.positionSec || 0) / 60)}:${String(Math.floor((h.positionSec || 0) % 60)).padStart(2, '0')}` : ''}
                    </div>
                  </div>
                  <span style="font-size:12px;color:var(--text-dim);white-space:nowrap">{new Date(h.readAt).toLocaleTimeString(locale === 'pt-BR' ? 'pt-BR' : locale, { hour: '2-digit', minute: '2-digit', hour12: false })}</span>
                  <button type="button" class="icon-btn" title="Detalhes da obra" aria-label="Detalhes da obra" onclick={(e) => { e.stopPropagation(); resumeHistoryEntry(h, true); }}>
                    <Icon name="info" size={16} />
                  </button>
                  <button type="button" class="icon-btn" title="Remover do histórico" aria-label="Remover do histórico" onclick={(e) => { e.stopPropagation(); deleteHistoryRow(h); }}>
                    <Icon name="close" size={16} />
                  </button>
                </div>
              {/each}
            {/each}
          </div>
        {/if}

        {#if historyCtxItem}
          <div class="modal-backdrop" role="dialog" aria-modal="true" onclick={() => (historyCtxItem = null)}>
            <div class="modal-card" style="max-width:340px" onclick={(e) => e.stopPropagation()}>
              <div class="modal-head">
                <h3 style="margin:0;font-size:1rem">{historyCtxItem.mangaTitle}</h3>
                <button type="button" class="icon-btn" onclick={() => (historyCtxItem = null)}><Icon name="close" size={16} /></button>
              </div>
              <button type="button" class="btn btn-primary" onclick={() => { const it = historyCtxItem!; historyCtxItem = null; resumeHistoryEntry(it, false); }}>
                Continuar {historyCtxItem.contentType === 'anime' ? 'assistindo' : 'lendo'}
              </button>
              <button type="button" class="btn btn-tonal" onclick={() => { const it = historyCtxItem!; historyCtxItem = null; resumeHistoryEntry(it, true); }}>
                Abrir detalhes da obra
              </button>
              <button type="button" class="btn btn-danger" onclick={() => deleteHistoryRow(historyCtxItem!)}>
                Remover do histórico
              </button>
            </div>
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
          {#if mediaTab === 'manga' && workChapters.length > 0}
            <div style="display:flex;gap:8px;justify-content:flex-end;align-items:center;flex-wrap:wrap;margin-bottom:8px">
              <button
                type="button"
                class="btn btn-tonal btn-sm"
                disabled={bulkDownloadBusy}
                onclick={() => downloadChaptersBulk(nextChaptersToDownload(5))}
              >
                <Icon name="download" size={14} /> <span>Baixar próximos 5</span>
              </button>
              <button
                type="button"
                class="btn btn-ghost btn-sm"
                disabled={bulkDownloadBusy}
                onclick={() => downloadChaptersBulk([...workChapters].reverse())}
              >
                <Icon name="download" size={14} /> <span>Baixar todos ({workChapters.length})</span>
              </button>
            </div>
          {/if}
          <WorkDetail
            work={selectedWork}
            {mediaTab}
            sourceId={activeSourceId}
            sourcePkg={activeExtPkg}
            sourceName={activeSourceName}
            sourceBaseUrl={installedSourcesList.find((x) => x.sourceId === activeSourceId)?.baseUrl || ''}
            sourceLang={installedSourcesList.find((x) => x.sourceId === activeSourceId)?.lang || ''}
            coverSrc={coverDisplaySrc(selectedWork.thumbnailUrl || selectedWork.coverUrl, false) || coverDisplaySrc(selectedWork.thumbnailUrl || selectedWork.coverUrl, true)}
            inLibrary={isInLibrary(selectedWork.url)}
            chapters={workChapters}
            {detailsLoading}
            {chaptersError}
            {chapterFilter}
            {chapterSortAsc}
            lastReadChapterUrl={historyItems.find((h) => h.mangaUrl === selectedWork.url)?.chapterUrl || ''}
            onBack={() => (selectedWork = null)}
            onToggleLibrary={() => toggleFavorite(selectedWork)}
            onOpenTracker={() => (showTrackerModal = true)}
            onOpenWebView={() => {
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
            }}
            onOpenWebViewExternal={() => {
              const s = installedSourcesList.find((x) => x.sourceId === activeSourceId);
              let targetUrl = selectedWork.url || '';
              if (targetUrl && !/^https?:\/\//i.test(targetUrl) && s?.baseUrl) {
                targetUrl = s.baseUrl.replace(/\/$/, '') + (targetUrl.startsWith('/') ? targetUrl : '/' + targetUrl);
              }
              invoke('open_external_url', { url: targetUrl || s?.baseUrl || '' }).catch(() => {});
            }}
            onOpenChapter={(ch) => openChapter(ch)}
            onDownloadChapter={(ch) => downloadChapterNow(ch)}
            onRefresh={() => openWorkDetails(selectedWork)}
            onFilterChange={(v) => (chapterFilter = v)}
            onToggleSort={() => (chapterSortAsc = !chapterSortAsc)}
            onNotify={(msg, kind) => notify(msg, kind === 'err' ? 'err' : 'ok')}
          />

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
          <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center;margin-bottom:10px">
            <button type="button" class="chip" class:active={sourceMode === 'popular'} onclick={() => { browseQuery = ''; runSourceSearch('popular'); }}>Popular</button>
            {#if sourceSupportsLatest}
              <button type="button" class="chip" class:active={sourceMode === 'latest'} onclick={() => { browseQuery = ''; runSourceSearch('latest'); }}>Recentes</button>
            {/if}
            {#if sourceFilters.length > 0}
              <button type="button" class="chip" class:active={showSourceFilters} onclick={() => (showSourceFilters = !showSourceFilters)}>
                <Icon name="filterList" size={14} /> Filtrar ({sourceFilters.length})
              </button>
            {/if}
            {#if browseQuery.trim()}
              <button type="button" class="chip" onclick={async () => {
                const entry = { id: `${activeSourceId}:${browseQuery.trim()}`, query: browseQuery.trim(), sourceName: activeSourceName, mediaType: mediaTab };
                if (!savedSearches.some((s) => s.id === entry.id)) {
                  savedSearches = [entry, ...savedSearches];
                  await invoke('set_saved_searches', { items: savedSearches }).catch(() => {});
                  notify('Pesquisa salva nas pesquisas rápidas.');
                }
              }}>Salvar pesquisa</button>
            {/if}
          </div>
          {#if showSourceFilters && sourceFilters.length > 0}
            <div class="surface-card" style="display:flex;gap:10px;flex-wrap:wrap;padding:12px;margin-bottom:12px">
              {#each sourceFilters as flt, idx (idx)}
                {#if flt.type === 'checkbox'}
                  <label style="display:flex;align-items:center;gap:6px;font-size:13px">
                    <input type="checkbox" checked={Boolean(flt.state)} onchange={(e) => { sourceFilters[idx] = { ...flt, state: (e.currentTarget as HTMLInputElement).checked }; }} />
                    <span>{flt.name}</span>
                  </label>
                {:else if flt.type === 'text'}
                  <label style="display:flex;align-items:center;gap:6px;font-size:13px">
                    <span>{flt.name}</span>
                    <input class="nox-input" style="height:28px;width:140px" value={flt.state || ''} onchange={(e) => { sourceFilters[idx] = { ...flt, state: (e.currentTarget as HTMLInputElement).value }; }} />
                  </label>
                {:else if flt.type === 'select' && Array.isArray(flt.values)}
                  <label style="display:flex;align-items:center;gap:6px;font-size:13px">
                    <span>{flt.name}</span>
                    <select class="nox-input" style="height:28px" value={flt.state ?? 0} onchange={(e) => { sourceFilters[idx] = { ...flt, state: Number((e.currentTarget as HTMLSelectElement).value) }; }}>
                      {#each flt.values as opt, oi}<option value={oi}>{opt}</option>{/each}
                    </select>
                  </label>
                {/if}
              {/each}
              <button type="button" class="btn btn-primary btn-sm" onclick={() => { showSourceFilters = false; runSourceSearch('search'); }}>Aplicar</button>
            </div>
          {/if}
          {#if searchLoading}
            <StatusState
              mode="loading"
              title={`Pesquisando em ${activeSourceName}...`}
              cancelLabel="Cancelar pesquisa"
              onCancel={() => { ++searchGen; searchLoading = false; busy = false; }}
            />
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
              {#each searchResults.slice(0, visibleSearchCount) as m (m.url)}
                {@const cardSrc = coverDisplaySrc(m.thumbnailUrl, true)}
                <button class="media-card" onclick={() => openWorkDetails(m)}>
                  <div class="cover-wrap">
                    {#if cardSrc}
                      <img src={cardSrc} alt={m.title} loading="lazy" decoding="async" onerror={() => handleCoverError(m.thumbnailUrl, activeExtPkg, activeSourceId, true)} />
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
            {#if visibleSearchCount < searchResults.length}
              <div style="text-align:center;margin:18px 0">
                <button class="btn btn-tonal btn-sm" onclick={() => (visibleSearchCount += 60)}>
                  Mostrar mais ({searchResults.length - visibleSearchCount} restantes)
                </button>
              </div>
            {/if}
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
              <h3>Nenhuma extensão online instalada</h3>
              <p>Use a Pasta local acima para arquivos no computador ou instale fontes na aba Extensões.</p>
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
              <div class="section-heading" style="display:flex;justify-content:space-between;align-items:center;gap:10px">
                <span>{t.update} ({updatesExtensionsFiltered.length})</span>
                <button class="btn btn-accent btn-sm" disabled={busy} onclick={updateAllExtensionsSafe}>
                  Atualizar todas ({updatesExtensionsFiltered.length})
                </button>
              </div>
              <div class="ext-grid">
                {#each updatesExtensionsFiltered as ext (ext.repoUrl + ext.pkgName)}
                  <ExtensionCard
                    {ext}
                    isInstalled={true}
                    installedIcon={sourceIconCache[ext.pkgName] || ''}
                    hasUpdate={true}
                    {busy}
                    installLabel={t.install}
                    updateLabel={t.update}
                    removeLabel={t.uninstall}
                    onInstall={updateSingleExtensionSafe}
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
                    installedIcon={sourceIconCache[ext.pkgName] || ''}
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
              {#if hiddenNsfwOtherLangsCount > 0}
                <div style="text-align:center;margin-top:14px;font-size:0.86rem;color:var(--accent)">
                  {hiddenNsfwOtherLangsCount} extensão(ões) +18 disponíveis em outros idiomas —
                  <button class="btn btn-ghost btn-sm" onclick={() => (showLangFilterModal = true)}>ajustar idiomas</button>
                </div>
              {/if}
            {/if}
          {/if}

        {:else if browseTab === 'migrate'}
          {@const migrateWorks = libraryItems.filter((it) => it.contentType === mediaTab)}
          {#if migrateWorks.length === 0}
            <div class="empty-state">
              <div class="empty-icon-ring"><Icon name="swap" size={32} /></div>
              <h3>{t.migrate}</h3>
              <p>Adicione obras de {mediaTab === 'anime' ? 'anime' : mediaTab === 'novel' ? 'light novel' : 'mangá'} à sua biblioteca para migrá-las entre fontes mantendo histórico e progresso.</p>
            </div>
          {:else if !migrateSourceWork}
            <div style="display:flex;flex-direction:column;gap:12px">
              <div class="setting-sub">Selecione uma obra de {mediaTab === 'anime' ? 'anime' : mediaTab === 'novel' ? 'light novel' : 'mangá'} da sua biblioteca para buscar em outras fontes instaladas e migrar preservando histórico, progresso e categorias.</div>
              <div class="chapter-list">
                {#each migrateWorks as item (item.stableId)}
                  <button type="button" class="chapter-row history-clickable" onclick={() => startMigrateForWork(item)}>
                    <div style="width:42px;height:58px;border-radius:8px;overflow:hidden;flex-shrink:0;background:var(--surface-high);display:flex;align-items:center;justify-content:center">
                      {#if coverDisplaySrc(item.coverUrl, true)}
                        <img src={coverDisplaySrc(item.coverUrl, true)} alt={item.title} style="width:100%;height:100%;object-fit:cover" />
                      {:else}
                        {item.title.slice(0, 1).toUpperCase()}
                      {/if}
                    </div>
                    <div style="flex:1;min-width:0;text-align:start">
                      <strong>{item.title}</strong>
                      <div style="font-size:12px;color:var(--text-dim)">{resolveSourceName(item.sourceId, item.contentType)} · {item.contentType === 'anime' ? 'Anime' : item.contentType === 'novel' ? 'Light Novel' : 'Mangá'} · {(item.category || 'Default') === 'Default' ? 'Padrão' : item.category}</div>
                    </div>
                    <span class="btn btn-tonal btn-sm">Migrar</span>
                  </button>
                {/each}
              </div>
            </div>
          {:else}
            <div style="display:flex;flex-direction:column;gap:12px">
              <div style="display:flex;align-items:center;gap:10px;flex-wrap:wrap">
                <button type="button" class="btn btn-ghost btn-sm" onclick={() => { migrateSourceWork = null; migrateResults = []; }}>
                  <Icon name="back" size={16} /> Trocar obra
                </button>
                <div style="font-weight:700">Migrando: {migrateSourceWork.title}</div>
                <span class="setting-sub">({resolveSourceName(migrateSourceWork.sourceId, migrateSourceWork.contentType)})</span>
              </div>
              <div class="toolbar-row">
                <div class="search-box">
                  <Icon name="search" size={18} />
                  <input type="text" placeholder="Termo de busca nas fontes destino..." bind:value={migrateQuery} onkeydown={(e) => e.key === 'Enter' && runMigrateSearch()} />
                </div>
                <button type="button" class="btn btn-primary" disabled={migrateLoading} onclick={runMigrateSearch}>
                  {migrateLoading ? 'Buscando...' : 'Buscar nas fontes'}
                </button>
              </div>
              {#if migrateLoading}
                <StatusState mode="loading" title="Buscando alternativas..." message="Consultando fontes instaladas compatíveis." />
              {:else if migrateResults.length === 0}
                <StatusState mode="empty" icon="search" title="Nenhum resultado encontrado" message="Instale outra extensão compatível ou ajuste o termo de busca." onRetry={runMigrateSearch} />
              {:else}
                <div class="chapter-list">
                  {#each migrateResults as mr (`${mr.sourceId}:${mr.item.url}`)}
                    <button type="button" class="chapter-row history-clickable" onclick={() => (migrateTarget = mr)}>
                      <div style="flex:1;min-width:0;text-align:start">
                        <strong>{mr.item.title}</strong>
                        <div style="font-size:12px;color:var(--text-dim)">{mr.sourceName}</div>
                      </div>
                      <span class="btn btn-primary btn-sm">Selecionar</span>
                    </button>
                  {/each}
                </div>
              {/if}
            </div>
          {/if}

        {:else if browseTab === 'feed'}
          <div class="empty-state" style="min-height:260px">
            <div class="empty-icon-ring"><Icon name="rss" size={32} /></div>
            <h3>{t.feed}</h3>
            {#if showSavedSearches && savedSearches.length > 0}
              <p>Suas pesquisas salvas aparecerão aqui.</p>
              <div style="display:flex;gap:8px;flex-wrap:wrap;justify-content:center">
                {#each savedSearches as ss (ss.id)}
                  <button class="chip" onclick={() => { browseQuery = ss.query; notify(`Pesquisa "${ss.query}" selecionada.`); }}>{ss.query} ({ss.sourceName})</button>
                {/each}
              </div>
            {:else if !showSavedSearches}
              <p>Pesquisas anteriores ocultadas (seus dados continuam preservados).</p>
            {:else}
              <p>Nenhuma pesquisa salva ainda. Adicione fontes para acompanhar novidades no Feed.</p>
            {/if}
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
                <Icon name="forward" size={18} />
              </button>
              <button class="pref-row" onclick={() => openMoreSection('categories')}>
                <span class="pref-icon"><Icon name="label" size={24} /></span>
                <span class="pref-copy"><span class="pref-title">{t.categories}</span></span>
                <Icon name="forward" size={18} />
              </button>
              <button class="pref-row highlight" onclick={() => openMoreSection('sync')}>
                <span class="pref-icon"><Icon name="sync" size={24} /></span>
                <span class="pref-copy">
                  <span class="pref-title">Sincronização entre dispositivos</span>
                  <span class="pref-sub">Sincronize sua biblioteca e progresso entre Android, Linux e Windows na mesma rede</span>
                </span>
                <Icon name="forward" size={18} />
              </button>
              <button class="pref-row" onclick={() => openMoreSection('stats')}>
                <span class="pref-icon"><Icon name="stats" size={24} /></span>
                <span class="pref-copy"><span class="pref-title">{t.stats}</span></span>
                <Icon name="forward" size={18} />
              </button>
              <button class="pref-row" onclick={() => { openMoreSection('settings'); settingsCategory = 'data'; }}>
                <span class="pref-icon"><Icon name="storage" size={24} /></span>
                <span class="pref-copy">
                  <span class="pref-title">Dados e armazenamento</span>
                  <span class="pref-sub">Pasta local, backup e restauração</span>
                </span>
                <Icon name="forward" size={18} />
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
                <Icon name="forward" size={18} />
              </button>
            </div>

          {:else if moreSection === 'sync'}
            <SyncPanel
              {syncInfo}
              onRefresh={async () => {
                syncInfo = await invoke<SyncOverview>('nox_sync_overview');
              }}
              onNotify={(m, k) => notify(m, k === 'err' ? 'err' : 'ok')}
            />

          {:else if moreSection === 'downloads'}
            {#if downloads.length === 0}
              <div class="empty-state">
                <div class="empty-icon-ring"><Icon name="download" size={32} /></div>
                <h3>Nenhum download na fila.</h3>
                <p>Capítulos e episódios em download aparecerão aqui e serão removidos automaticamente ao concluir.</p>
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
            <div class="surface-card" style="display:flex;flex-direction:column;gap:12px;padding:18px">
              <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
                <h3 style="margin:0">{t.categories} ({libCategories.length})</h3>
                <div style="display:flex;gap:8px">
                  <input class="nox-input" style="height:36px;min-width:190px" placeholder="Nova categoria..." bind:value={newCatName} onkeydown={(e) => {
                    if (e.key === 'Enter' && newCatName.trim() && !libCategories.includes(newCatName.trim())) {
                      const next = [...libCategories, newCatName.trim()];
                      libCategories = next;
                      saveSetting('library.categories', next);
                      newCatName = '';
                    }
                  }} />
                  <button type="button" class="btn btn-primary btn-sm" onclick={() => {
                    const clean = newCatName.trim();
                    if (!clean || libCategories.includes(clean)) return;
                    const next = [...libCategories, clean];
                    libCategories = next;
                    saveSetting('library.categories', next);
                    newCatName = '';
                    notify(`Categoria "${clean}" criada.`);
                  }}>Adicionar</button>
                </div>
              </div>
              <div class="chapter-list">
                {#each libCategories as cat, idx (cat)}
                  {@const catCount = libraryItems.filter((it) => (it.category || 'Default') === cat).length}
                  <div class="chapter-row" style="gap:10px;align-items:center">
                    {#if editingCatOld === cat}
                      <input class="nox-input" style="flex:1;height:34px" bind:value={editingCatNew} />
                      <button type="button" class="btn btn-primary btn-sm" onclick={() => {
                        const clean = editingCatNew.trim();
                        if (clean && !libCategories.includes(clean)) {
                          const next = libCategories.map((c) => (c === cat ? clean : c));
                          libCategories = next;
                          saveSetting('library.categories', next);
                        }
                        editingCatOld = '';
                      }}>Salvar</button>
                    {:else}
                      <span style="flex:1;font-weight:600">{cat}</span>
                      <span class="count-pill">{catCount}</span>
                      <button type="button" class="icon-btn" title="Mover acima" disabled={idx === 0} onclick={() => {
                        const next = [...libCategories];
                        [next[idx - 1], next[idx]] = [next[idx], next[idx - 1]];
                        libCategories = next;
                        saveSetting('library.categories', next);
                      }}>↑</button>
                      <button type="button" class="icon-btn" title="Mover abaixo" disabled={idx === libCategories.length - 1} onclick={() => {
                        const next = [...libCategories];
                        [next[idx + 1], next[idx]] = [next[idx], next[idx + 1]];
                        libCategories = next;
                        saveSetting('library.categories', next);
                      }}>↓</button>
                      {#if cat !== 'Default'}
                        <button type="button" class="btn btn-ghost btn-sm" onclick={() => { editingCatOld = cat; editingCatNew = cat; }}>Renomear</button>
                        <button type="button" class="icon-btn" title="Remover" onclick={() => {
                          const next = libCategories.filter((c) => c !== cat);
                          libCategories = next;
                          saveSetting('library.categories', next);
                        }}><Icon name="close" size={16} /></button>
                      {:else}
                        <span style="min-width:128px;text-align:center;font-size:11.5px;color:var(--text-dim);font-weight:600">Padrão</span>
                      {/if}
                    {/if}
                  </div>
                {/each}
              </div>
            </div>

          {:else if moreSection === 'stats'}
            <div style="display:flex;flex-direction:column;gap:14px">
              <div class="ext-grid">
                <div class="surface-card" style="padding:16px"><div style="font-size:12px;color:var(--text-dim)">Mangás na biblioteca</div><div style="font-size:28px;font-weight:800;color:var(--accent)">{statsData?.db?.library?.manga ?? libraryItems.filter((x) => x.contentType === 'manga').length}</div></div>
                <div class="surface-card" style="padding:16px"><div style="font-size:12px;color:var(--text-dim)">Animes na biblioteca</div><div style="font-size:28px;font-weight:800;color:var(--primary)">{statsData?.db?.library?.anime ?? libraryItems.filter((x) => x.contentType === 'anime').length}</div></div>
                <div class="surface-card" style="padding:16px"><div style="font-size:12px;color:var(--text-dim)">Light Novels</div><div style="font-size:28px;font-weight:800">{statsData?.db?.library?.novel ?? libraryItems.filter((x) => x.contentType === 'novel').length}</div></div>
                <div class="surface-card" style="padding:16px"><div style="font-size:12px;color:var(--text-dim)">Capítulos/Ep. concluídos</div><div style="font-size:28px;font-weight:800;color:var(--ok)">{statsData?.db?.chaptersCompleted ?? 0}</div><div style="font-size:11px;color:var(--text-dim)">de {statsData?.db?.chaptersProgressTotal ?? 0} registrados</div></div>
                <div class="surface-card" style="padding:16px"><div style="font-size:12px;color:var(--text-dim)">Tempo assistido (Anime)</div><div style="font-size:28px;font-weight:800">{Math.floor((statsData?.db?.animeWatchSeconds ?? 0) / 3600)}h {Math.floor(((statsData?.db?.animeWatchSeconds ?? 0) % 3600) / 60)}m</div></div>
                <div class="surface-card" style="padding:16px"><div style="font-size:12px;color:var(--text-dim)">Extensões instaladas</div><div style="font-size:28px;font-weight:800">{statsData?.db?.extensions?.total ?? installed.length}</div><div style="font-size:11px;color:var(--text-dim)">{statsData?.db?.reposCount ?? savedRepos.length} repositório(s) • {statsData?.db?.trackedWorks ?? 0} obras rastreadas</div></div>
              </div>
              {#if statsData?.cache?.metrics?.byCategory}
                <div class="surface-card" style="padding:16px">
                  <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px">
                    <h3 style="margin:0;font-size:1rem">Cache inteligente (16 categorias)</h3>
                    <button type="button" class="btn btn-tonal btn-sm" onclick={() => invoke<any>('get_library_stats').then((v) => (statsData = v)).catch(() => {})}>Atualizar</button>
                  </div>
                  <div style="display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:8px">
                    {#each Object.entries(statsData.cache.metrics.byCategory) as [catName, cs]}
                      {@const CAT_LABELS = {
                        covers: 'Capas',
                        thumbs: 'Miniaturas',
                        pages: 'Páginas',
                        icons: 'Ícones',
                        repo_catalogs: 'Catálogos de repos',
                        extension_meta: 'Metadados de ext.',
                        catalog_lists: 'Listas de catálogo',
                        work_details: 'Detalhes de obras',
                        chapters_episodes: 'Capítulos/Episódios',
                        video_links: 'Links de vídeo',
                        novel_chapters: 'Capítulos de novels',
                        source_prefs: 'Preferências de fonte',
                        tracker_catalogs: 'Catálogos de trackers',
                        tracker_search: 'Buscas de trackers',
                        showcase_assets: 'Recursos do perfil',
                        update_manifests: 'Manifestos de update',
                      }}
                      <div style="padding:8px 10px;border-radius:10px;background:rgba(255,255,255,0.03);border:1px solid var(--outline-variant);font-size:12px">
                        <strong style="display:block">{(CAT_LABELS as Record<string, string>)[catName] || catName}</strong>
                        <span style="color:var(--text-dim)">Hits: {(cs as any).hits} · Miss: {(cs as any).misses} · Rev: {(cs as any).revalidations} · {(((cs as any).bytes || 0) / 1024).toFixed(1)} KB</span>
                      </div>
                    {/each}
                  </div>
                </div>
              {/if}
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
                <NoxSelect
                  minWidth="170px"
                  ariaLabel="Idioma de destino"
                  value={targetLangCode}
                  options={LOCALE_LIST.map((loc) => ({ value: loc.code, label: loc.label }))}
                  onchange={(v) => (targetLangCode = String(v))}
                />
                <label style="display:flex;align-items:center;gap:6px;font-size:0.86rem;color:var(--text-muted);cursor:pointer">
                  <input type="checkbox" bind:checked={sampleForceTranslate} />
                  <span>Forçar tradução</span>
                </label>
                <button class="btn btn-primary" onclick={async () => {
                  langVerdict = await invoke('detect_language_smart', { sampleText: sampleLangText, targetLang: targetLangCode, forceTranslate: sampleForceTranslate });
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
            <div class="surface-card" style="display:flex;flex-direction:column;gap:12px;padding:18px">
              <h3 style="margin:0">{t.backup}</h3>
              <p style="margin:0;color:var(--text-muted);font-size:14px">Exporte biblioteca, histórico, progresso e configurações (sem tokens) ou valide backups .tachibk do Project Nox Android.</p>
              <div style="display:flex;gap:8px;flex-wrap:wrap">
                <button type="button" class="btn btn-primary btn-sm" disabled={backupBusy} onclick={async () => {
                  backupBusy = true;
                  try {
                    lastBackupInfo = await invoke<any>('export_full_backup', { destPath: null });
                    backupPathInput = lastBackupInfo.path || '';
                    notify(`Backup salvo (${lastBackupInfo.libraryCount} obras, ${lastBackupInfo.historyCount} histórico).`);
                  } catch (e) { notify(typeof e === 'string' ? e : 'Erro no backup.', 'err'); }
                  finally { backupBusy = false; }
                }}>{backupBusy ? 'Exportando...' : 'Exportar backup agora'}</button>
              </div>
              <div style="display:flex;gap:8px;flex-wrap:wrap">
                <input class="nox-input" style="flex:1;min-width:220px" placeholder="Caminho .noxbackup.json ou .tachibk" bind:value={backupPathInput} />
                <button type="button" class="btn btn-ghost btn-sm" disabled={backupBusy || !backupPathInput.trim()} onclick={async () => {
                  backupBusy = true;
                  try {
                    backupPreview = await invoke<any>('preview_backup_import', { path: backupPathInput.trim() });
                    notify('Pré-visualização do backup carregada.');
                  } catch (e) { notify(typeof e === 'string' ? e : 'Falha pré-visualizando backup.', 'err'); }
                  finally { backupBusy = false; }
                }}>Pré-visualizar</button>
                <button type="button" class="btn btn-tonal btn-sm" disabled={backupBusy || !backupPathInput.trim()} onclick={async () => {
                  backupBusy = true;
                  try {
                    const res = await invoke<any>('import_full_backup', { path: backupPathInput.trim() });
                    lastBackupInfo = res;
                    backupPreview = null;
                    notify(res?.kind === 'tachibk_validated' ? res.message : `Backup restaurado (${res.restoredLibrary} obras).`);
                  } catch (e) { notify(typeof e === 'string' ? e : 'Falha restaurando backup.', 'err'); }
                  finally { backupBusy = false; }
                }}>Importar / Validar</button>
              </div>
              {#if backupPreview}
                <div class="surface-card" style="padding:10px;font-size:12px;color:var(--text-muted);display:flex;flex-direction:column;gap:4px">
                  <strong>Pré-visualização (sem alterar o banco)</strong>
                  <span>Obras: {backupPreview.library?.new ?? 0} novas / {backupPreview.library?.updated ?? 0} atualizadas · Histórico: {backupPreview.history?.new ?? 0} novas · Progresso: {backupPreview.chapterProgress?.new ?? 0} novas · Repos: {backupPreview.repos?.new ?? 0} novos · Ext. fila: {backupPreview.installedExtensions?.queuedForReinstall ?? 0}</span>
                  <span>Segredos ignorados: {backupPreview.skippedSecrets ?? 0} · Caminhos estrangeiros ignorados: {backupPreview.skippedForeignPaths ?? 0} · URLs inválidas: {backupPreview.skippedInvalidUrls ?? 0}</span>
                </div>
              {/if}
              {#if lastBackupInfo}
                <div style="font-size:12px;color:var(--text-dim);word-break:break-all">{lastBackupInfo.path || lastBackupInfo.backupCopy || ''}</div>
              {/if}
              <details style="margin-top:6px;border-top:1px solid var(--border);padding-top:10px">
                <summary style="cursor:pointer;font-size:13px;font-weight:600;color:var(--text-muted)">
                  Pacote criptografado de credenciais (opcional — excluído por padrão)
                </summary>
                <div style="display:flex;flex-direction:column;gap:8px;margin-top:10px">
                  <p style="margin:0;font-size:12px;color:var(--text-dim)">
                    Por padrão, nenhuma chave/token sai do dispositivo. Use apenas se quiser transferir segredos protegidos por senha (AES-256-GCM + PBKDF2-HMAC-SHA256 310k).
                  </p>
                  <input class="nox-input" type="password" autocomplete="off" placeholder="Senha forte (mínimo 8 caracteres)" bind:value={credPassphrase} />
                  <input class="nox-input" placeholder="Chaves separadas por vírgula" bind:value={credKeysInput} />
                  <div style="display:flex;gap:8px;flex-wrap:wrap">
                    <button type="button" class="btn btn-tonal btn-sm" disabled={credBusy || credPassphrase.length < 8} onclick={async () => {
                      credBusy = true;
                      try {
                        const keys = credKeysInput.split(',').map((s) => s.trim()).filter(Boolean);
                        credBundleJson = await invoke<string>('export_encrypted_cred_bundle', { secretKeys: keys, passphrase: credPassphrase });
                        notify('Pacote criptografado gerado.');
                      } catch (e) { notify(typeof e === 'string' ? e : 'Erro exportando credenciais.', 'err'); }
                      finally { credBusy = false; }
                    }}>Exportar pacote</button>
                    <button type="button" class="btn btn-primary btn-sm" disabled={credBusy || credPassphrase.length < 8 || !credBundleJson.trim()} onclick={async () => {
                      credBusy = true;
                      try {
                        const count = await invoke<number>('import_encrypted_cred_bundle', { bundleJson: credBundleJson.trim(), passphrase: credPassphrase });
                        credPassphrase = '';
                        credBundleJson = '';
                        notify(`${count} credencial(is) importada(s) para o cofre local.`);
                      } catch (e) { notify(typeof e === 'string' ? e : 'Falha importando credenciais.', 'err'); }
                      finally { credBusy = false; }
                    }}>Importar pacote</button>
                  </div>
                  <textarea class="nox-textarea" rows="3" placeholder="Cole aqui o JSON criptografado para importar (ou copie o gerado)" bind:value={credBundleJson}></textarea>
                </div>
              </details>
            </div>

          {:else if moreSection === 'settings'}
            <SettingsView
              {t}
              category={settingsCategory}
              onCategoryChange={(c) => (settingsCategory = c)}
              {theme}
              onThemeChange={(v) => { theme = v; saveSetting('ui.theme', v); }}
              {navPosition}
              onNavPositionChange={(v) => { navPosition = v; navHidden = false; saveSetting('ui.navPosition', v); }}
              {navAutoHide}
              onNavAutoHideChange={(v) => { navAutoHide = v; if (!v) navHidden = false; saveSetting('ui.navAutoHide', v); }}
              {uiScaleMode}
              {effectiveUiScale}
              onUiScaleChange={(v) => { uiScaleMode = v; saveSetting('ui.scaleMode', v); }}
              {layout}
              onLayoutChange={(v) => { layout = v; saveSetting('ui.layout', v); }}
              {locale}
              onLocaleChange={(v) => { locale = v; saveSetting('ui.locale', v); }}
              {moveHistoryToMore}
              onMoveHistoryChange={(v) => { moveHistoryToMore = v; saveSetting('ui.moveHistoryToMore', v); }}
              {hideFeedTab}
              onHideFeedChange={(v) => { hideFeedTab = v; if (v && browseTab === 'feed') browseTab = 'sources'; saveSetting('ui.hideFeedTab', v); }}
              {showSavedSearches}
              onShowSavedSearchesChange={(v) => { showSavedSearches = v; saveSetting('feed.showSavedSearches', v); }}
              {hideNovels}
              onHideNovelsChange={(v) => { hideNovels = v; if (v && mediaTab === 'novel') mediaTab = 'manga'; saveSetting('ui.hideNovels', v); }}
              {skipDuplicates}
              onSkipDuplicatesChange={(v) => { skipDuplicates = v; saveSetting('lib.skipDuplicates', v); }}
              {showNsfw}
              onShowNsfwChange={(v) => { showNsfw = v; saveSetting('ext.showNsfw', v); window.dispatchEvent(new CustomEvent('nox-ext-prefs-changed', { detail: { key: 'ext.showNsfw', value: v } })); }}
              {autoCheckExtUpdates}
              onAutoCheckExtUpdatesChange={(v) => { autoCheckExtUpdates = v; saveSetting('ext.autoCheckUpdates', v); }}
              onCheckExtUpdatesNow={() => checkExtUpdatesNow(true)}
              {discordShieldNsfw}
              onDiscordShieldChange={(v) => (discordShieldNsfw = v)}
              {playerOpenUrl}
              {playerOpenTitle}
              {storageStatus}
              {indexedDownloads}
              onRefreshStorage={() => refreshStorage(false)}
              onOpenOffline={openOfflineItem}
              {telegramInfo}
              onRefreshTelegram={() => { invoke<any>('telegram_status').then((v) => (telegramInfo = v)).catch(() => {}); }}
              {aiProviders}
              onLoadAiProviders={() => { invoke<any[]>('list_ai_providers').then((v) => (aiProviders = v)).catch(() => {}); }}
              {bridgeInfo}
              {keiyoushiInfo}
              {appInfo}
              onOpenSync={() => openMoreSection('sync')}
              onOpenSupport={openSupportLivePix}
              onOpenProfile={() => { showShowcaseModal = true; }}
              onNotify={(m, k) => notify(m, k === 'err' ? 'err' : 'ok')}
            />

          {:else if moreSection === 'about'}
            <AboutPanel
              {appInfo}
              supportLabel={t.support}
              onOpenSupport={openSupportLivePix}
              onNotify={(m, k) => notify(m, k === 'err' ? 'err' : 'ok')}
            />
          {/if}
        </div>
      {/if}
    </div>
  </main>

  {#if appLocked}
    <div class="modal-backdrop" role="dialog" aria-modal="true" style="z-index:9999;backdrop-filter:blur(20px)">
      <div class="modal-card" style="max-width:360px;text-align:center;display:flex;flex-direction:column;gap:12px">
        <h3 style="margin:0">Project Nox bloqueado</h3>
        <p style="margin:0;color:var(--text-dim);font-size:0.9rem">Bloqueio automático por inatividade ({securityLockMins} min).</p>
        <button type="button" class="btn btn-primary" onclick={() => { lastActivityAt = Date.now(); appLocked = false; }}>Desbloquear</button>
      </div>
    </div>
  {/if}

  <!-- True Full-Window Immersive Video Player (hides dock & saves history ONLY after real playback!) -->
  {#if playerOpenUrl}
    <VideoPlayer
      immersive={true}
      sourceUrl={playerOpenUrl}
      title={playerOpenTitle}
      episodeName={playerEpisodeName}
      initialPositionSec={playerStartSec}
      headers={playerHeaders}
      videoOptions={playerVideoOptions}
      episodes={playerEpisodes}
      currentEpisodeUrl={playerEpisodeUrl}
      onSelectEpisode={(ep) => openChapter(ep, 0, 0)}
      onPlaybackStarted={(durSec) => {
        syncDiscordPresence('anime', playerOpenTitle, playerEpisodeName, false);
        if (!incognitoMode && playerWorkUrl && playerOpenTitle && playerEpisodeUrl) {
          invoke('record_reading_history', {
            item: {
              contentType: 'anime',
              mangaTitle: playerOpenTitle,
              mangaUrl: playerWorkUrl,
              chapterName: playerEpisodeName,
              chapterUrl: playerEpisodeUrl,
              sourcePkg: playerSourcePkg,
              sourceId: playerSourceId,
              coverUrl: playerCoverUrl || null,
              pageIndex: 0,
              positionSec: playerStartSec,
              durationSec: durSec,
              readAt: new Date().toISOString(),
            },
          }).catch(() => {});
          autoPushTrackers(playerSourceId, playerWorkUrl || playerOpenTitle, 'anime', playerEpisodeName);
        }
      }}
      onProgress={(posSec, durSec) => {
        if (!incognitoMode && playerWorkUrl && playerEpisodeUrl && durSec > 0) {
          invoke('upsert_chapter_progress', {
            progress: {
              contentType: 'anime',
              sourcePkg: playerSourcePkg,
              mangaUrl: playerWorkUrl,
              chapterUrl: playerEpisodeUrl,
              chapterName: playerEpisodeName,
              pageIndex: 0,
              positionSec: posSec,
              durationSec: durSec,
              completed: posSec / durSec >= 0.85,
              readAt: new Date().toISOString(),
            },
          }).catch(() => {});
        }
      }}
      onClose={() => {
        playerOpenUrl = '';
        playerOpenTitle = '';
        syncDiscordPresence('nav');
        playerEpisodeName = '';
        playerEpisodeUrl = '';
      }}
    />
  {/if}

  <!-- Light Novel Reader Overlay (Rhino 1.8.0 LNReader JS) -->
  {#if novelReaderOpen}
    <NovelReader
      workTitle={selectedWork?.title || activeSourceName}
      chapterTitle={novelChapterTitle}
      text={novelChapterText}
      initialScrollRatio={novelScrollRatio}
      loading={novelLoading}
      runtimeLabel={novelRuntimeLabel}
      onBack={() => { novelReaderOpen = false; syncDiscordPresence('nav'); }}
      onProgress={(ratio) => {
        if (!incognitoMode && selectedWork?.url && novelChapterUrl) {
          invoke('upsert_chapter_progress', {
            progress: {
              contentType: 'novel',
              sourcePkg: activeExtPkg,
              mangaUrl: selectedWork.url,
              chapterUrl: novelChapterUrl,
              chapterName: novelChapterTitle,
              pageIndex: 0,
              positionSec: ratio,
              durationSec: 1,
              completed: ratio >= 0.92,
              readAt: new Date().toISOString(),
            },
          }).catch(() => {});
        }
      }}
    />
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
        preloadPages={perfPreloadPages}
        initialFit={readerFit}
        initialWidthPct={readerWidthPct}
        onClose={() => { activeChapter = null; readerPages = []; readerImgSrc = ''; }}
        onPageChange={(i) => {
          readerPageIdx = i;
          if (!incognitoMode && selectedWork?.url && activeChapter?.url) {
            invoke('upsert_chapter_progress', {
              progress: {
                contentType: 'manga',
                sourcePkg: activeExtPkg,
                mangaUrl: selectedWork.url,
                chapterUrl: activeChapter.url,
                chapterName: activeChapter.name || '',
                pageIndex: i,
                positionSec: 0,
                durationSec: 0,
                completed: readerPages.length > 0 && i >= readerPages.length - 1,
                readAt: new Date().toISOString(),
              },
            }).catch(() => {});
          }
        }}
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

  {#if showShowcaseModal}
    <div class="modal-backdrop" role="dialog" aria-modal="true" style="padding:20px;overflow-y:auto;z-index:120;background:#090512">
      <div class="modal-card" style="width:min(1160px,96%);max-height:92%;overflow-y:auto;background:#110a1e">
        <ProfileShowcaseView
          onBack={() => (showShowcaseModal = false)}
          onNotify={(msg, kind) => notify(msg, kind === 'err' ? 'err' : 'ok')}
        />
      </div>
    </div>
  {/if}

  {#if libCtxItem}
    <div class="modal-backdrop" role="dialog" aria-modal="true" onclick={() => (libCtxItem = null)}>
      <div class="modal-card" style="max-width:340px;display:flex;flex-direction:column;gap:8px" onclick={(e) => e.stopPropagation()}>
        <div class="modal-head">
          <h3 style="margin:0;font-size:1rem">{libCtxItem.title}</h3>
          <button type="button" class="icon-btn" aria-label="Fechar" onclick={() => (libCtxItem = null)}><Icon name="close" size={16} /></button>
        </div>
        <button type="button" class="btn btn-primary" onclick={() => {
          const item = libCtxItem!;
          libCtxItem = null;
          const matchExt = installed.find((ex) => (ex.mediaType || 'manga') === (item.contentType || 'manga') && ex.sources.some((s) => String(s.id) === String(item.sourceId)));
          if (matchExt) { activeExtPkg = matchExt.pkgName; activeSourceId = String(item.sourceId); activeSourceName = resolveSourceName(item.sourceId, item.contentType); }
          selectedWork = item; activeTab = 'browse'; if (matchExt) openWorkDetails(item);
        }}>Abrir detalhes</button>
        <button type="button" class="btn btn-tonal" onclick={() => { const it = libCtxItem!; libCtxItem = null; startMigrateForWork(it); }}>Migrar de fonte</button>
        <button type="button" class="btn btn-tonal" onclick={() => { libCtxItem = null; openDuplicatesScan(); }}>Buscar duplicados</button>
        <button type="button" class="btn btn-danger" onclick={async () => {
          const it = libCtxItem!; libCtxItem = null;
          await invoke('remove_library_item', { stableId: it.stableId }).catch(() => {});
          libraryItems = await invoke<LibraryItem[]>('list_library', { contentType: null });
          notify('Removido da biblioteca.');
        }}>Remover da biblioteca</button>
      </div>
    </div>
  {/if}

  {#if showDuplicatesModal}
    <div class="modal-backdrop" role="dialog" aria-modal="true" onclick={() => (showDuplicatesModal = false)}>
      <div class="modal-card" style="width:min(680px,94vw);max-height:84vh;overflow:auto;display:flex;flex-direction:column;gap:12px" onclick={(e) => e.stopPropagation()}>
        <div class="modal-head">
          <h3 style="margin:0">Obras duplicadas na biblioteca</h3>
          <button type="button" class="icon-btn" aria-label="Fechar" onclick={() => (showDuplicatesModal = false)}><Icon name="close" size={18} /></button>
        </div>
        {#if dupLoading}
          <div class="setting-sub">Analisando biblioteca...</div>
        {:else if duplicateGroups.length === 0}
          <div class="empty-state" style="min-height:140px">
            <h3>Nenhuma duplicata encontrada</h3>
            <p>Todas as obras na sua biblioteca possuem títulos distintos por tipo de mídia.</p>
          </div>
        {:else}
          {#each duplicateGroups as grp (`${grp.contentType}:${grp.normalizedTitle}`)}
            <div class="surface-card" style="padding:12px;display:flex;flex-direction:column;gap:8px">
              <div style="font-weight:700">{grp.items[0]?.title || grp.normalizedTitle} <span class="setting-sub">({grp.contentType === 'anime' ? 'Anime' : grp.contentType === 'novel' ? 'Light Novel' : 'Mangá'} · {grp.items.length} cópias)</span></div>
              {#each grp.items as dupItem (dupItem.stableId)}
                <div style="display:flex;align-items:center;gap:8px;justify-content:space-between;flex-wrap:wrap">
                  <div>
                    <strong>{dupItem.title}</strong>
                    <div class="setting-sub">{resolveSourceName(dupItem.sourceId, dupItem.contentType)} · {dupItem.chaptersRead}/{dupItem.chaptersTotal}</div>
                  </div>
                  <div style="display:flex;gap:6px">
                    <button type="button" class="btn btn-tonal btn-sm" onclick={() => { showDuplicatesModal = false; startMigrateForWork(dupItem); }}>Migrar</button>
                    <button type="button" class="btn btn-danger btn-sm" onclick={async () => {
                      await invoke('remove_library_item', { stableId: dupItem.stableId }).catch(() => {});
                      libraryItems = await invoke<LibraryItem[]>('list_library', { contentType: null });
                      openDuplicatesScan();
                    }}>Remover</button>
                  </div>
                </div>
              {/each}
            </div>
          {/each}
        {/if}
      </div>
    </div>
  {/if}

  {#if migrateTarget && migrateSourceWork}
    <div class="modal-backdrop" role="dialog" aria-modal="true" onclick={() => (migrateTarget = null)}>
      <div class="modal-card" style="width:min(480px,92vw);display:flex;flex-direction:column;gap:12px" onclick={(e) => e.stopPropagation()}>
        <div class="modal-head">
          <h3 style="margin:0">Confirmar migração</h3>
          <button type="button" class="icon-btn" aria-label="Fechar" onclick={() => (migrateTarget = null)}><Icon name="close" size={18} /></button>
        </div>
        <div class="setting-sub">Migrar <strong>{migrateSourceWork.title}</strong> → <strong>{migrateTarget.item.title}</strong> ({migrateTarget.sourceName})</div>
        <label style="display:flex;gap:8px;align-items:center"><input type="checkbox" bind:checked={migrateOpts.progress} /> Preservar progresso de capítulos</label>
        <label style="display:flex;gap:8px;align-items:center"><input type="checkbox" bind:checked={migrateOpts.history} /> Preservar histórico</label>
        <label style="display:flex;gap:8px;align-items:center"><input type="checkbox" bind:checked={migrateOpts.category} /> Preservar categoria ({(migrateSourceWork.category || 'Default') === 'Default' ? 'Padrão' : migrateSourceWork.category})</label>
        <label style="display:flex;gap:8px;align-items:center"><input type="checkbox" bind:checked={migrateOpts.trackers} /> Preservar trackers vinculados</label>
        <label style="display:flex;gap:8px;align-items:center"><input type="checkbox" bind:checked={migrateOpts.keepOldCopy} /> Manter cópia na fonte original</label>
        <div style="display:flex;gap:8px;justify-content:flex-end">
          <button type="button" class="btn btn-ghost" onclick={() => (migrateTarget = null)}>Cancelar</button>
          <button type="button" class="btn btn-primary" onclick={confirmMigrateWork}>Migrar agora</button>
        </div>
      </div>
    </div>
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

  <!-- Modal: Library Settings (1:1 Android LibrarySettingsDialog) -->
  <LibrarySettingsSheet
    open={showLibSettings}
    filters={libFilters}
    sortBy={libSortMode}
    sortAsc={libSortAsc}
    displayMode={libDisplayMode}
    gridColumns={libGridColumns}
    overlays={libOverlays}
    tabs={{ categoryTabs: libShowCategoryTabs, categoryNumberOfItems: libShowItemCount }}
    onClose={() => (showLibSettings = false)}
    onFilterChange={(next) => { libFilters = next; saveSetting('library.filters', next); }}
    onSortChange={(sb, asc) => { libSortMode = sb; libSortAsc = asc; saveSetting('library.sortMode', sb); saveSetting('library.sortAsc', asc); }}
    onRandomRefresh={() => { libRandomSeed = (libRandomSeed + 1) | 0; }}
    onDisplayModeChange={(m) => { libDisplayMode = m; saveSetting('library.displayMode', m); }}
    onGridColumnsChange={(c) => { libGridColumns = c; saveSetting('library.gridColumns', c); }}
    onOverlaysChange={(next) => { libOverlays = next; libShowUnreadBadge = next.unreadBadge; saveSetting('library.overlays', next); saveSetting('library.showUnreadBadge', next.unreadBadge); }}
    onTabsChange={(next) => { libShowCategoryTabs = next.categoryTabs; libShowItemCount = next.categoryNumberOfItems; saveSetting('library.showCategoryTabs', next.categoryTabs); saveSetting('library.showItemCount', next.categoryNumberOfItems); }}
    onResetFilters={() => {
      libFilters = { downloaded: 'DISABLED', unread: 'DISABLED', started: 'DISABLED', bookmarked: 'DISABLED', completed: 'DISABLED', tracked: 'DISABLED' };
      saveSetting('library.filters', libFilters);
    }}
  />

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
    <TrackerModal
      workKey={`${activeSourceId || 'local'}:${selectedWork.url || selectedWork.title}`}
      workTitle={selectedWork.title}
      {mediaTab}
      totalUnits={workChapters.length}
      intervalLabel={computedUpdateIntervalLabel}
      onClose={() => (showTrackerModal = false)}
      onNotify={(m, k) => notify(m, k === 'err' ? 'err' : 'ok')}
    />
  {/if}

  {#if toastMsg}
    <div class="toast {toastKind}" role="status">
      <Icon name={toastKind === 'ok' ? 'check' : 'alert'} size={18} />
      <span>{toastMsg}</span>
      <button class="icon-btn" style="width:24px;height:24px" onclick={() => (toastMsg = '')}><Icon name="close" size={14} /></button>
    </div>
  {/if}
</div>
