<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { LOCALES, LOCALE_LIST, type LocaleCode } from './i18n';

  type NavTab = 'library' | 'browse' | 'local' | 'sync' | 'translation' | 'player' | 'more';
  type LayoutStyle = 'Nox' | 'Yōkai' | 'Tadami' | 'Komikku' | 'Mihon';
  type ThemeMode = 'obsidian' | 'amoled' | 'light';
  type MediaTab = 'manga' | 'anime' | 'novel';

  interface RepoSource { id: string; name: string; lang: string; baseUrl: string; }
  interface RepoExtension {
    name: string; pkgName: string; apkName: string; apkUrl: string;
    lang: string; versionName: string; versionCode: number; nsfw: number; sources: RepoSource[];
  }
  interface RepoCatalog { repoUrl: string; name: string; format: string; extensions: RepoExtension[]; }
  interface InstalledExt { pkgName: string; name: string; versionName: string; trustOrigin: string; sources: RepoSource[]; }
  interface LibraryItem {
    stableId: string; contentType: string; sourceId: number; url: string; title: string;
    author?: string; coverUrl?: string; category: string; favorite: boolean; chaptersRead: number; chaptersTotal: number;
  }
  interface ExternalRepo { id: string; name: string; format: string; url: string; enabled: boolean; itemCount: number; }
  interface LocalItem { id: string; title: string; kind: string; path: string; format: string; sizeBytes: number; }
  interface SyncOverview {
    deviceId: string; fingerprintShort: string; lanIps: string[]; pairingCode: string;
    pairingExpiresAtMs: number; qrUri: string; pendingOutbox: number; totalXp: number;
    listenPort: number; trustedPeers: { deviceId: string; displayName: string; platform: string; lastHost: string; lastPort: number; revoked: boolean }[];
  }

  let activeTab = $state<NavTab>('library');
  let mediaTab = $state<MediaTab>('manga');
  let layout = $state<LayoutStyle>('Nox');
  let theme = $state<ThemeMode>('obsidian');
  let locale = $state<LocaleCode>('pt-BR');
  let sidebarCollapsed = $state(false);
  let motionPaused = $state(false);
  let statusMsg = $state('');
  let errorMsg = $state('');
  let busy = $state(false);

  // Library state
  let libraryItems = $state<LibraryItem[]>([]);
  let libFilter = $state('');
  let skipDupe = $state(true);

  // Browse / Extensions state (preserves full Marco 1 proof flow)
  let repoUrl = $state('');
  let catalog = $state<RepoCatalog | null>(null);
  let installed = $state<InstalledExt[]>([]);
  let extSearch = $state('');
  let extBatchLang = $state('all');
  let showNsfw = $state(false);
  let externalUrl = $state('');
  let externalFormat = $state('');
  let externalRepos = $state<ExternalRepo[]>([]);

  // Manga reader state
  let activeExtPkg = $state('');
  let activeSourceId = $state('');
  let mangaQuery = $state('');
  let searchResults = $state<any[]>([]);
  let coverCache = $state<Record<string, string>>({});
  let selectedManga = $state<any | null>(null);
  let chapters = $state<any[]>([]);
  let activeChapter = $state<any | null>(null);
  let pages = $state<any[]>([]);
  let pageIdx = $state(0);
  let pageImgData = $state('');
  let readerMode = $state<'paginated' | 'double' | 'webtoon'>('paginated');
  let readerBrightness = $state(100);
  let readerContrast = $state(100);

  // Local folder
  let localItems = $state<LocalItem[]>([]);

  // Nox Sync
  let syncInfo = $state<SyncOverview | null>(null);
  let lanPeers = $state<any[]>([]);

  // Translation & OCR (Ponto 5 & 6)
  let sampleLangText = $state('Bom dia! Você está pronto para nossa aventura hoje? Não podemos deixar os amigos esperando.');
  let targetLangCode = $state('pt-BR');
  let langVerdict = $state<any | null>(null);
  let aiProviders = $state<any[]>([]);

  // Player
  let playerCaps = $state<any | null>(null);
  let mediaInput = $state('');

  // Auto-Update & Bridge info
  let bridgeInfo = $state<any | null>(null);
  let appInfo = $state<any | null>(null);
  let updateManifestUrl = $state('');
  let updateResult = $state<any | null>(null);
  let telegramInfo = $state<any | null>(null);

  const t = $derived(LOCALES[locale]);
  const isRtl = $derived(t.dir === 'rtl');

  const filteredLibrary = $derived(
    libraryItems
      .filter((it) => it.contentType === mediaTab)
      .filter((it) => !libFilter.trim() || it.title.toLowerCase().includes(libFilter.toLowerCase()))
  );

  const filteredCatalog = $derived(
    (catalog?.extensions ?? [])
      .filter((e) => showNsfw || e.nsfw === 0)
      .filter((e) => extBatchLang === 'all' || e.lang === extBatchLang)
      .filter((e) => !extSearch.trim() || e.name.toLowerCase().includes(extSearch.toLowerCase()))
      .slice(0, 80)
  );

  const availableLangs = $derived(
    Array.from(new Set((catalog?.extensions ?? []).map((e) => e.lang))).sort()
  );

  // Cosmic white snowflakes (paused on hidden tab or prefers-reduced-motion)
  const flakes = Array.from({ length: 28 }, (_, i) => ({
    x: (i * 37) % 100,
    delay: (i * 0.7) % 14,
    dur: 11 + (i % 7) * 2,
    size: 1.5 + (i % 3) * 0.9,
  }));

  $effect(() => {
    const onVis = () => { motionPaused = document.hidden; };
    document.addEventListener('visibilitychange', onVis);
    const mq = window.matchMedia?.('(prefers-reduced-motion: reduce)');
    if (mq?.matches) motionPaused = true;
    return () => document.removeEventListener('visibilitychange', onVis);
  });

  $effect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (activeChapter && pages.length > 0) {
        if (e.key === 'ArrowRight' || e.key === ' ') { e.preventDefault(); nextPage(); }
        if (e.key === 'ArrowLeft') { e.preventDefault(); prevPage(); }
        if (e.key === 'Escape') { activeChapter = null; pages = []; pageImgData = ''; }
      }
      if (e.ctrlKey && e.key >= '1' && e.key <= '7') {
        const tabs: NavTab[] = ['library', 'browse', 'local', 'sync', 'translation', 'player', 'more'];
        activeTab = tabs[Number(e.key) - 1];
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  });

  $effect(() => {
    // Load initial real state once on mount
    Promise.allSettled([
      invoke<InstalledExt[]>('list_installed_extensions').then((v) => (installed = v)),
      invoke<LibraryItem[]>('list_library', { contentType: null }).then((v) => (libraryItems = v)),
      invoke<ExternalRepo[]>('list_external_repos').then((v) => (externalRepos = v)),
      invoke<LocalItem[]>('scan_local_folder', { customPath: null }).then((v) => (localItems = v)),
      invoke<any>('get_bridge_status').then((v) => (bridgeInfo = v)),
      invoke<any>('get_app_info').then((v) => (appInfo = v)),
      invoke<any>('get_player_capabilities').then((v) => (playerCaps = v)),
      invoke<any[]>('list_ai_providers').then((v) => (aiProviders = v)),
      invoke<any>('telegram_status').then((v) => (telegramInfo = v)),
      invoke<SyncOverview>('nox_sync_overview').then((v) => (syncInfo = v)),
    ]);
  });

  function setError(err: unknown) {
    errorMsg = typeof err === 'string' ? err : JSON.stringify(err);
    statusMsg = '';
  }

  async function loadRepo() {
    if (!repoUrl.trim()) return;
    busy = true; errorMsg = '';
    try {
      catalog = await invoke<RepoCatalog>('add_or_fetch_repo', { url: repoUrl.trim() });
      statusMsg = `${catalog.name} (${catalog.extensions.length})`;
    } catch (e) { setError(e); } finally { busy = false; }
  }

  async function installExt(ext: RepoExtension) {
    if (!catalog) return;
    busy = true; errorMsg = '';
    try {
      const rec = await invoke<InstalledExt>('install_extension', { repoUrl: catalog.repoUrl, entry: ext });
      installed = await invoke<InstalledExt[]>('list_installed_extensions');
      activeExtPkg = rec.pkgName;
      activeSourceId = rec.sources[0]?.id ?? '';
      statusMsg = `${rec.name} installed (strict JDK 21 verified)`;
    } catch (e) { setError(e); } finally { busy = false; }
  }

  async function addExtRepoOptionC() {
    if (!externalUrl.trim()) return;
    busy = true; errorMsg = '';
    try {
      const added = await invoke<ExternalRepo>('add_external_repo', {
        url: externalUrl.trim(),
        forcedFormat: externalFormat || null,
      });
      externalRepos = await invoke<ExternalRepo[]>('list_external_repos');
      externalUrl = '';
      statusMsg = `${added.format}: ${added.name} (${added.itemCount})`;
    } catch (e) { setError(e); } finally { busy = false; }
  }

  async function doToggleExtRepo(id: string, enabled: boolean) {
    await invoke('toggle_external_repo', { id, enabled });
    externalRepos = await invoke<ExternalRepo[]>('list_external_repos');
  }

  async function doRemoveExtRepo(id: string) {
    await invoke('remove_external_repo', { id });
    externalRepos = await invoke<ExternalRepo[]>('list_external_repos');
  }

  async function runMangaSearch() {
    if (!activeExtPkg || !activeSourceId) return;
    busy = true; errorMsg = '';
    try {
      const res: any = await invoke('search_manga', {
        pkgName: activeExtPkg, sourceId: activeSourceId, query: mangaQuery, page: 1,
      });
      searchResults = res?.mangas ?? [];
      for (const m of searchResults.slice(0, 10)) {
        if (m.thumbnailUrl && !coverCache[m.thumbnailUrl]) {
          invoke<any>('fetch_cover_image', { pkgName: activeExtPkg, sourceId: activeSourceId, url: m.thumbnailUrl })
            .then((img) => { if (img?.dataBase64) coverCache = { ...coverCache, [m.thumbnailUrl]: `data:${img.mime};base64,${img.dataBase64}` }; })
            .catch(() => {});
        }
      }
    } catch (e) { setError(e); } finally { busy = false; }
  }

  async function openManga(m: any) {
    selectedManga = m; busy = true; errorMsg = '';
    try {
      chapters = await invoke<any[]>('get_chapter_list', { pkgName: activeExtPkg, sourceId: activeSourceId, mangaUrl: m.url });
    } catch (e) { setError(e); } finally { busy = false; }
  }

  async function openChapter(ch: any) {
    activeChapter = ch; pageIdx = 0; busy = true; errorMsg = '';
    try {
      pages = await invoke<any[]>('get_page_list', { pkgName: activeExtPkg, sourceId: activeSourceId, chapterUrl: ch.url });
      if (pages.length > 0) await loadPage(0);
    } catch (e) { setError(e); } finally { busy = false; }
  }

  async function loadPage(i: number) {
    const p = pages[i];
    if (!p) return;
    pageIdx = i;
    const img: any = await invoke('fetch_page_image', { pkgName: activeExtPkg, sourceId: activeSourceId, page: p });
    pageImgData = `data:${img.mime};base64,${img.dataBase64}`;
  }
  async function nextPage() { if (pageIdx + 1 < pages.length) await loadPage(pageIdx + 1); }
  async function prevPage() { if (pageIdx > 0) await loadPage(pageIdx - 1); }

  async function testSmartLang() {
    langVerdict = await invoke('detect_language_smart', { sampleText: sampleLangText, targetLang: targetLangCode });
  }

  async function refreshSync() {
    syncInfo = await invoke<SyncOverview>('nox_sync_overview');
  }
  async function renewPairingCode() {
    syncInfo = await invoke<SyncOverview>('nox_sync_renew_code');
  }
  async function scanSyncLan() {
    busy = true;
    try { lanPeers = await invoke<any[]>('nox_sync_scan_lan'); } catch (e) { setError(e); } finally { busy = false; }
  }

  async function checkUpdates() {
    if (!updateManifestUrl.trim()) return;
    busy = true; errorMsg = '';
    try {
      updateResult = await invoke('check_for_updates', { manifestUrl: updateManifestUrl.trim(), allowPrerelease: false });
    } catch (e) { setError(e); } finally { busy = false; }
  }

  async function playMpv() {
    if (!mediaInput.trim()) return;
    try {
      const sock = await invoke<string>('play_with_mpv', {
        req: { source: mediaInput.trim(), title: 'Project Nox Playback', startSeconds: 0, speed: 1.0, subtitlePaths: [], headers: {}, hwAccel: true },
      });
      statusMsg = `mpv launched (${sock})`;
    } catch (e) { setError(e); }
  }

  async function refreshLocal() {
    localItems = await invoke<LocalItem[]>('scan_local_folder', { customPath: null });
  }
</script>

<div class="app theme-{theme} layout-{layout.toLowerCase()}" dir={isRtl ? 'rtl' : 'ltr'}>
  <!-- Cosmic white-flake background (pauses when hidden / reduced motion) -->
  {#if theme !== 'light'}
    <div class="cosmic-bg" class:paused={motionPaused} aria-hidden="true">
      {#each flakes as f}
        <span
          class="flake"
          style="left:{f.x}%;width:{f.size}px;height:{f.size}px;animation-delay:-{f.delay}s;animation-duration:{f.dur}s"
        ></span>
      {/each}
    </div>
  {/if}

  <aside class="sidebar" class:collapsed={sidebarCollapsed}>
    <div class="brand">
      <button class="collapse-btn" onclick={() => (sidebarCollapsed = !sidebarCollapsed)} title="Toggle sidebar">
        {sidebarCollapsed ? '»' : '«'}
      </button>
      {#if !sidebarCollapsed}
        <span class="brand-name">Project Nox</span>
        <span class="ver-pill">v{appInfo?.version ?? '0.4.1'}</span>
      {/if}
    </div>

    <nav>
      <button class:active={activeTab === 'library'} onclick={() => (activeTab = 'library')}>📚 {#if !sidebarCollapsed}{t.library}{/if}</button>
      <button class:active={activeTab === 'browse'} onclick={() => (activeTab = 'browse')}>🧭 {#if !sidebarCollapsed}{t.browse}{/if}</button>
      <button class:active={activeTab === 'local'} onclick={() => (activeTab = 'local')}>📂 {#if !sidebarCollapsed}{t.localFolder}{/if}</button>
      <button class:active={activeTab === 'sync'} onclick={() => { activeTab = 'sync'; refreshSync(); }}>🔄 {#if !sidebarCollapsed}{t.sync}{/if}</button>
      <button class:active={activeTab === 'translation'} onclick={() => (activeTab = 'translation')}>🌐 {#if !sidebarCollapsed}{t.translation}{/if}</button>
      <button class:active={activeTab === 'player'} onclick={() => (activeTab = 'player')}>🎬 {#if !sidebarCollapsed}{t.playerTitle}{/if}</button>
      <button class:active={activeTab === 'more'} onclick={() => (activeTab = 'more')}>⚙️ {#if !sidebarCollapsed}{t.more}{/if}</button>
    </nav>
  </aside>

  <main class="main">
    <header class="topbar">
      <div class="media-switch">
        <button class:selected={mediaTab === 'manga'} onclick={() => (mediaTab = 'manga')}>{t.manga}</button>
        <button class:selected={mediaTab === 'anime'} onclick={() => (mediaTab = 'anime')}>{t.anime}</button>
        <button class:selected={mediaTab === 'novel'} onclick={() => (mediaTab = 'novel')}>{t.novel}</button>
      </div>
      <div class="topbar-meta">
        <span class="badge-strict">JDK 21 Strict Verifier</span>
        <span class="badge-layout">{layout}</span>
      </div>
    </header>

    {#if errorMsg}
      <div class="banner error">{errorMsg} <button onclick={() => (errorMsg = '')}>×</button></div>
    {/if}
    {#if statusMsg}
      <div class="banner ok">{statusMsg} <button onclick={() => (statusMsg = '')}>×</button></div>
    {/if}

    <section class="content">
      {#if activeChapter}
        <div class="reader">
          <div class="reader-bar">
            <button onclick={() => { activeChapter = null; pages = []; pageImgData = ''; }}>← Esc</button>
            <span>{activeChapter.name} ({pageIdx + 1}/{pages.length})</span>
            <select bind:value={readerMode}>
              <option value="paginated">Paginated</option>
              <option value="double">Double</option>
              <option value="webtoon">Webtoon</option>
            </select>
            <label>B <input type="range" min="50" max="150" bind:value={readerBrightness} /></label>
            <label>C <input type="range" min="50" max="150" bind:value={readerContrast} /></label>
            <button onclick={prevPage} disabled={pageIdx <= 0}>◀</button>
            <button onclick={nextPage} disabled={pageIdx + 1 >= pages.length}>▶</button>
          </div>
          {#if pageImgData}
            <img
              class="page-img"
              src={pageImgData}
              alt="Page {pageIdx + 1}"
              style="filter: brightness({readerBrightness}%) contrast({readerContrast}%)"
            />
          {/if}
        </div>
      {:else if activeTab === 'library'}
        <div class="row-gap">
          <input class="input" placeholder={t.search} bind:value={libFilter} />
          <label class="chk"><input type="checkbox" bind:checked={skipDupe} /> skipDupe</label>
        </div>
        {#if filteredLibrary.length === 0}
          <div class="empty">{t.noItems}</div>
        {:else}
          <div class="grid">
            {#each filteredLibrary as item (item.stableId)}
              <div class="card">
                <div class="card-title">{item.title}</div>
                <div class="card-sub">{item.category} • {item.chaptersRead}/{item.chaptersTotal}</div>
              </div>
            {/each}
          </div>
        {/if}

      {:else if activeTab === 'browse'}
        <h2>{t.extensions}</h2>
        <div class="row-gap">
          <input class="input grow" placeholder="https://.../index.min.json or index.pb" bind:value={repoUrl} />
          <button class="btn primary" onclick={loadRepo} disabled={busy}>{t.addRepo}</button>
        </div>
        {#if catalog}
          <div class="row-gap">
            <input class="input" placeholder={t.search} bind:value={extSearch} />
            <select bind:value={extBatchLang}>
              <option value="all">All ({catalog.extensions.length})</option>
              {#each availableLangs as l}<option value={l}>{l}</option>{/each}
            </select>
            <label class="chk"><input type="checkbox" bind:checked={showNsfw} /> +18</label>
          </div>
          <div class="list">
            {#each filteredCatalog as ext (ext.pkgName)}
              <div class="list-row">
                <div><strong>{ext.name}</strong> <span class="muted">{ext.lang} • v{ext.versionName}</span></div>
                <button class="btn" onclick={() => installExt(ext)} disabled={busy}>Install</button>
              </div>
            {/each}
          </div>
        {/if}

        {#if installed.length > 0}
          <h3>Installed ({installed.length})</h3>
          <div class="row-gap">
            <select bind:value={activeExtPkg} onchange={() => { activeSourceId = installed.find((i) => i.pkgName === activeExtPkg)?.sources[0]?.id ?? ''; }}>
              {#each installed as i}<option value={i.pkgName}>{i.name} (v{i.versionName})</option>{/each}
            </select>
            <input class="input grow" placeholder="Search title..." bind:value={mangaQuery} />
            <button class="btn primary" onclick={runMangaSearch} disabled={busy}>{t.search}</button>
          </div>
          <div class="grid">
            {#each searchResults as m}
              <button class="card manga-card" onclick={() => openManga(m)}>
                {#if coverCache[m.thumbnailUrl]}<img src={coverCache[m.thumbnailUrl]} alt={m.title} />{/if}
                <div class="card-title">{m.title}</div>
              </button>
            {/each}
          </div>
          {#if selectedManga}
            <div class="detail-box">
              <h3>{selectedManga.title}</h3>
              <p class="muted">{selectedManga.author ?? ''}</p>
              <div class="list">
                {#each chapters as ch}
                  <div class="list-row">
                    <span>{ch.name}</span>
                    <button class="btn" onclick={() => openChapter(ch)}>Read</button>
                  </div>
                {/each}
              </div>
            </div>
          {/if}
        {/if}

        <hr />
        <h2>{t.externalRepos}</h2>
        <div class="row-gap">
          <input class="input grow" placeholder="Stremio manifest.json, Nuvio JS, CloudStream repo.json..." bind:value={externalUrl} />
          <select bind:value={externalFormat}>
            <option value="">Auto</option>
            <option value="stremio">Stremio</option>
            <option value="nuvio_js">Nuvio JS</option>
            <option value="cloudstream">CloudStream</option>
            <option value="aniyomi">Aniyomi</option>
          </select>
          <button class="btn primary" onclick={addExtRepoOptionC} disabled={busy}>{t.addRepo}</button>
        </div>
        <div class="list">
          {#each externalRepos as r (r.id)}
            <div class="list-row">
              <div><strong>{r.name}</strong> <span class="pill">{r.format}</span> <span class="muted">({r.itemCount})</span></div>
              <div class="row-gap">
                <input type="checkbox" checked={r.enabled} onchange={(e) => doToggleExtRepo(r.id, (e.target as HTMLInputElement).checked)} />
                <button class="btn danger" onclick={() => doRemoveExtRepo(r.id)}>×</button>
              </div>
            </div>
          {/each}
        </div>

      {:else if activeTab === 'local'}
        <div class="row-gap">
          <h2>{t.localFolder}</h2>
          <button class="btn" onclick={refreshLocal}>↻</button>
        </div>
        <p class="muted">CBZ/CBR/ZIP • MP4/MKV/WEBM • EPUB/TXT/HTML/PDF (ZIP Slip, zip-bomb &amp; script protected)</p>
        {#if localItems.length === 0}
          <div class="empty">{t.noItems}</div>
        {:else}
          <div class="list">
            {#each localItems as it (it.id)}
              <div class="list-row">
                <div><strong>{it.title}</strong> <span class="pill">{it.kind}</span> <span class="muted">.{it.format}</span></div>
                <span class="muted">{(it.sizeBytes / 1024).toFixed(1)} KB</span>
              </div>
            {/each}
          </div>
        {/if}

      {:else if activeTab === 'sync'}
        <h2>{t.sync}</h2>
        {#if syncInfo}
          <div class="card-panel">
            <div><strong>ID:</strong> {syncInfo.deviceId} • <strong>FP:</strong> {syncInfo.fingerprintShort} • <strong>Port:</strong> {syncInfo.listenPort}</div>
            <div class="pair-code">{syncInfo.pairingCode}</div>
            <div class="muted">LAN IPs: {syncInfo.lanIps.join(', ') || '127.0.0.1'} • Outbox: {syncInfo.pendingOutbox} • XP: {syncInfo.totalXp}</div>
            <div class="row-gap">
              <button class="btn primary" onclick={renewPairingCode}>{t.renewCode}</button>
              <button class="btn" onclick={scanSyncLan} disabled={busy}>{t.scanLan}</button>
            </div>
          </div>
          {#if lanPeers.length > 0}
            <h3>LAN Peers ({lanPeers.length})</h3>
            {#each lanPeers as p}
              <div class="list-row"><span>{p.displayName} ({p.platform}) — {p.host}:{p.port}</span></div>
            {/each}
          {/if}
        {/if}

      {:else if activeTab === 'translation'}
        <h2>{t.translation}</h2>
        <div class="card-panel">
          <textarea class="input" rows="3" bind:value={sampleLangText}></textarea>
          <div class="row-gap">
            <select bind:value={targetLangCode}>
              <option value="pt-BR">Português (BR)</option>
              <option value="en">English</option>
              <option value="es">Español</option>
              <option value="ja">日本語</option>
              <option value="ko">한국어</option>
            </select>
            <button class="btn primary" onclick={testSmartLang}>Test Language Detection</button>
          </div>
          {#if langVerdict}
            <div class="banner ok">
              detected={langVerdict.detectedLang} • conf={langVerdict.confidence.toFixed(2)} •
              <strong>{langVerdict.decision === 'SKIPPED_SAME_LANGUAGE' ? t.skippedSameLang : langVerdict.decision}</strong>
            </div>
          {/if}
        </div>
        <h3>AI Providers</h3>
        <div class="list">
          {#each aiProviders as p}
            <div class="list-row">
              <div><strong>{p.name}</strong> <span class="muted">{p.status}</span></div>
              <span class="pill">{p.authModes.join(' / ')}</span>
            </div>
          {/each}
        </div>

      {:else if activeTab === 'player'}
        <h2>{t.playerTitle}</h2>
        <div class="card-panel">
          <div>mpv: <strong>{playerCaps?.mpvAvailable ? 'OK' : 'Missing'}</strong> • hwdec: <code>{playerCaps?.preferredHwdec}</code></div>
          <div class="row-gap">
            <input class="input grow" placeholder="/path/to/episode.mp4 or https://..." bind:value={mediaInput} />
            <button class="btn primary" onclick={playMpv}>▶ Play</button>
          </div>
        </div>

      {:else if activeTab === 'more'}
        <h2>{t.settings}</h2>
        <div class="card-panel row-gap">
          <label>{t.layout}:
            <select bind:value={layout}>
              <option>Nox</option><option>Yōkai</option><option>Tadami</option><option>Komikku</option><option>Mihon</option>
            </select>
          </label>
          <label>{t.theme}:
            <select bind:value={theme}>
              <option value="obsidian">Obsidian Purple</option>
              <option value="amoled">AMOLED #000000</option>
              <option value="light">Light</option>
            </select>
          </label>
          <label>{t.language}:
            <select bind:value={locale}>
              {#each LOCALE_LIST as lc}<option value={lc}>{lc}</option>{/each}
            </select>
          </label>
        </div>

        <div class="card-panel">
          <h3>{t.checkUpdates}</h3>
          <div class="row-gap">
            <input class="input grow" placeholder="https://.../latest.json (Ed25519 + SHA-256 verified)" bind:value={updateManifestUrl} />
            <button class="btn primary" onclick={checkUpdates} disabled={busy}>{t.checkUpdates}</button>
          </div>
          {#if updateResult}
            <div class="muted">{updateResult.status}</div>
          {/if}
        </div>

        <div class="card-panel">
          <div><strong>Sandbox:</strong> {bridgeInfo?.sandboxAvailable ? 'Bubblewrap OK' : 'Unavailable'} — {bridgeInfo?.sandboxDetail}</div>
          <div><strong>Telegram:</strong> {telegramInfo?.status} — {telegramInfo?.message}</div>
          <div>
            <a class="support-link" href="https://livepix.gg/projectnox" target="_blank" rel="noopener noreferrer">
              💜 {t.support} (LivePix)
            </a>
          </div>
        </div>
      {/if}
    </section>
  </main>
</div>

<style>
  :global(body) { margin: 0; font-family: system-ui, -apple-system, sans-serif; background: #0d0a14; color: #f5f3ff; }
  .app { display: flex; min-height: 100vh; position: relative; overflow: hidden; }
  .theme-obsidian { --bg: #0d0a14; --panel: #191326; --border: #2e2445; --fg: #f5f3ff; --muted: #a79bc0; --accent: #facc15; --purple: #7c3aed; }
  .theme-amoled { --bg: #000000; --panel: #0f0a1a; --border: #281b44; --fg: #ffffff; --muted: #a89fc2; --accent: #facc15; --purple: #9333ea; }
  .theme-light { --bg: #f8f7fc; --panel: #ffffff; --border: #dcd5eb; --fg: #1f1635; --muted: #5b4d78; --accent: #ca8a04; --purple: #6d28d9; }
  .app { background: var(--bg); color: var(--fg); }

  .cosmic-bg { position: fixed; inset: 0; pointer-events: none; z-index: 0; overflow: hidden; }
  .cosmic-bg.paused .flake { animation-play-state: paused; }
  .flake { position: absolute; top: -10px; border-radius: 50%; background: #ffffff; opacity: 0.55; animation: fall linear infinite; }
  @keyframes fall { from { transform: translateY(-10px); } to { transform: translateY(105vh); } }

  .sidebar { width: 230px; background: color-mix(in srgb, var(--panel) 88%, transparent); border-inline-end: 1px solid var(--border); padding: 14px; display: flex; flex-direction: column; gap: 12px; z-index: 2; transition: width 0.18s ease; }
  .sidebar.collapsed { width: 64px; }
  .brand { display: flex; align-items: center; gap: 8px; font-weight: 700; }
  .brand-name { flex: 1; }
  .ver-pill { font-size: 11px; padding: 2px 6px; border-radius: 6px; background: rgba(250, 204, 21, 0.18); color: var(--accent); }
  .collapse-btn { background: transparent; color: var(--fg); border: 1px solid var(--border); border-radius: 6px; cursor: pointer; padding: 2px 8px; }
  nav { display: flex; flex-direction: column; gap: 4px; }
  nav button { text-align: start; background: transparent; border: none; color: var(--muted); padding: 10px 12px; border-radius: 10px; cursor: pointer; font-size: 14px; }
  nav button:hover, nav button.active { background: color-mix(in srgb, var(--purple) 28%, transparent); color: var(--fg); }
  nav button.active { border-inline-start: 3px solid var(--accent); font-weight: 600; }

  .main { flex: 1; display: flex; flex-direction: column; z-index: 1; min-width: 0; }
  .topbar { display: flex; justify-content: space-between; align-items: center; padding: 12px 20px; border-bottom: 1px solid var(--border); background: transparent; }
  .media-switch { display: flex; gap: 8px; }
  .media-switch button { background: transparent; border: 1px solid var(--border); color: var(--muted); padding: 6px 14px; border-radius: 999px; cursor: pointer; }
  .media-switch button.selected { background: var(--purple); color: #fff; border-color: var(--accent); }
  .topbar-meta { display: flex; gap: 8px; font-size: 12px; }
  .badge-strict { background: rgba(16, 185, 129, 0.18); color: #34d399; padding: 4px 8px; border-radius: 6px; }
  .badge-layout { background: rgba(250, 204, 21, 0.15); color: var(--accent); padding: 4px 8px; border-radius: 6px; }

  .content { padding: 20px; overflow-y: auto; flex: 1; display: flex; flex-direction: column; gap: 14px; }
  .row-gap { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
  .grow { flex: 1; min-width: 240px; }
  .input { background: var(--panel); border: 1px solid var(--border); color: var(--fg); padding: 8px 12px; border-radius: 8px; font-size: 14px; }
  .btn { background: var(--panel); border: 1px solid var(--border); color: var(--fg); padding: 8px 14px; border-radius: 8px; cursor: pointer; }
  .btn.primary { background: var(--accent); color: #000; border-color: var(--accent); font-weight: 600; }
  .btn.danger { color: #f87171; }
  .card-panel { background: var(--panel); border: 1px solid var(--border); border-radius: 12px; padding: 14px; display: flex; flex-direction: column; gap: 10px; }
  .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(170px, 1fr)); gap: 12px; }
  .card { background: var(--panel); border: 1px solid var(--border); border-radius: 12px; padding: 10px; text-align: start; color: var(--fg); }
  .manga-card { cursor: pointer; }
  .manga-card img { width: 100%; aspect-ratio: 2/3; object-fit: cover; border-radius: 8px; margin-bottom: 6px; }
  .card-title { font-weight: 600; font-size: 14px; }
  .card-sub, .muted { color: var(--muted); font-size: 12px; }
  .list { display: flex; flex-direction: column; gap: 6px; }
  .list-row { display: flex; justify-content: space-between; align-items: center; padding: 10px 12px; background: var(--panel); border: 1px solid var(--border); border-radius: 10px; }
  .pill { font-size: 11px; padding: 2px 6px; border-radius: 5px; background: rgba(250, 204, 21, 0.16); color: var(--accent); margin-inline-start: 6px; }
  .pair-code { font-size: 32px; font-weight: 800; letter-spacing: 6px; color: var(--accent); }
  .banner { margin: 8px 20px 0; padding: 10px 14px; border-radius: 10px; display: flex; justify-content: space-between; align-items: center; }
  .banner.ok { background: rgba(250, 204, 21, 0.15); border: 1px solid var(--accent); }
  .banner.error { background: rgba(239, 68, 68, 0.18); border: 1px solid #ef4444; }
  .banner button { background: transparent; border: none; color: inherit; cursor: pointer; font-size: 16px; }
  .reader { display: flex; flex-direction: column; gap: 10px; align-items: center; }
  .reader-bar { width: 100%; display: flex; gap: 10px; align-items: center; background: var(--panel); padding: 8px 12px; border-radius: 10px; flex-wrap: wrap; }
  .page-img { max-width: 100%; max-height: 78vh; border-radius: 6px; }
  .empty { padding: 48px; text-align: center; color: var(--muted); }
  .support-link { color: var(--accent); text-decoration: none; font-weight: 600; }
  .layout-tadami .card-panel, .layout-tadami .card { border-radius: 18px; }
  .layout-mihon .sidebar { border-inline-end-width: 2px; }
</style>
