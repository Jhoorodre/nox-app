<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { onMount, onDestroy } from 'svelte';

  interface RepoSource {
    id: string;
    name: string;
    lang: string;
    baseUrl: string;
  }

  interface RepoExtension {
    name: string;
    pkgName: string;
    apkUrl: string;
    versionName: string;
    versionCode: number;
    lang: string;
    isNsfw: boolean;
    sources: RepoSource[];
  }

  interface RepoCatalog {
    repoUrl: string;
    name: string;
    format: string;
    signingKey: string;
    extensionCount: number;
    extensions: RepoExtension[];
  }

  interface InstalledExtension {
    pkgName: string;
    name: string;
    versionName: string;
    versionCode: number;
    apkSha256: string;
    trustOrigin: string;
    repoUrl: string;
    sources: RepoSource[];
    installedAt: string;
  }

  interface MangaItem {
    url: string;
    title: string;
    thumbnailUrl: string;
    author: string;
    artist: string;
    description: string;
    genre: string;
    status: number;
  }

  interface ChapterItem {
    url: string;
    name: string;
    chapterNumber: number;
    dateUpload: number;
    scanlator: string;
  }

  interface PageItem {
    index: number;
    url: string;
    imageUrl: string;
  }

  interface PageImagePayload {
    mime: string;
    size: number;
    imageUrl: string;
    dataBase64: string;
  }

  interface BridgeStatus {
    sandboxAvailable: boolean;
    sandboxDetail: string;
    activeWorkers: Array<{ originHash: string; pid: number | null; alive: boolean }>;
    jrePath: string;
    bridgeJarPath: string;
  }

  type View = 'catalog' | 'installed' | 'search' | 'details' | 'reader' | 'status';

  let view = $state<View>('catalog');
  let repoUrl = $state('');
  let catalog = $state<RepoCatalog | null>(null);
  let catalogFilter = $state('');
  let installed = $state<InstalledExtension[]>([]);
  let bridgeStatus = $state<BridgeStatus | null>(null);

  let selectedExt = $state<InstalledExtension | null>(null);
  let selectedSourceId = $state('');
  let searchQuery = $state('');
  let searchResults = $state<MangaItem[]>([]);
  let selectedManga = $state<MangaItem | null>(null);
  let chapters = $state<ChapterItem[]>([]);
  let selectedChapter = $state<ChapterItem | null>(null);
  let pages = $state<PageItem[]>([]);
  let currentPageIndex = $state(0);
  let currentImageSrc = $state('');
  let currentImageMeta = $state('');
  let coverCache = $state<Record<string, string>>({});

  async function resolveCover(url: string) {
    if (!url || coverCache[url] || !selectedExt || !selectedSourceId) return;
    try {
      const img = await invoke<PageImagePayload>('fetch_cover_image', {
        pkgName: selectedExt.pkgName,
        sourceId: selectedSourceId,
        url,
      });
      coverCache = { ...coverCache, [url]: `data:${img.mime};base64,${img.dataBase64}` };
    } catch {
      // Keep direct URL fallback silent if proxy fails
    }
  }

  $effect(() => {
    if (view === 'search' && searchResults.length > 0) {
      for (const m of searchResults.slice(0, 12)) {
        if (m.thumbnailUrl) void resolveCover(m.thumbnailUrl);
      }
    } else if (view === 'details' && selectedManga?.thumbnailUrl) {
      void resolveCover(selectedManga.thumbnailUrl);
    }
  });

  let busy = $state(false);
  let busyLabel = $state('');
  let errorMsg = $state('');
  let infoMsg = $state('');

  const filteredExtensions = $derived.by(() => {
    if (!catalog) return [];
    const q = catalogFilter.trim().toLowerCase();
    if (!q) return catalog.extensions.slice(0, 60);
    return catalog.extensions
      .filter(
        (e) =>
          e.name.toLowerCase().includes(q) ||
          e.pkgName.toLowerCase().includes(q) ||
          e.lang.toLowerCase().includes(q),
      )
      .slice(0, 60);
  });

  function formatErr(e: unknown): string {
    return typeof e === 'string' ? e : e instanceof Error ? e.message : JSON.stringify(e);
  }

  async function refreshInstalled() {
    installed = await invoke<InstalledExtension[]>('list_installed_extensions');
  }

  async function refreshStatus() {
    bridgeStatus = await invoke<BridgeStatus>('get_bridge_status');
  }

  async function loadCatalog() {
    errorMsg = '';
    infoMsg = '';
    if (!repoUrl.trim()) {
      errorMsg = 'Informe a URL do catálogo (index.min.json ou index.pb).';
      return;
    }
    busy = true;
    busyLabel = 'Carregando catálogo...';
    try {
      const res = await invoke<RepoCatalog>('add_or_fetch_repo', { url: repoUrl.trim() });
      catalog = res;
      infoMsg = `Catálogo carregado: ${res.name} (${res.format}, ${res.extensionCount} extensões).`;
    } catch (e) {
      errorMsg = formatErr(e);
    } finally {
      busy = false;
      busyLabel = '';
    }
  }

  async function installExt(ext: RepoExtension) {
    if (!catalog) return;
    errorMsg = '';
    infoMsg = '';
    busy = true;
    busyLabel = `Baixando e convertendo ${ext.name} (offline sandbox)...`;
    try {
      const inst = await invoke<InstalledExtension>('install_extension', {
        repoUrl: catalog.repoUrl,
        entry: ext,
      });
      await refreshInstalled();
      await refreshStatus();
      infoMsg = `Instalada: ${inst.name} v${inst.versionName} • SHA-256 ${inst.apkSha256.slice(0, 12)}… • ${inst.sources.length} fonte(s).`;
      openInstalledExt(inst);
    } catch (e) {
      errorMsg = formatErr(e);
    } finally {
      busy = false;
      busyLabel = '';
    }
  }

  async function removeExt(pkgName: string) {
    errorMsg = '';
    try {
      await invoke('remove_extension', { pkgName });
      await refreshInstalled();
      if (selectedExt?.pkgName === pkgName) {
        selectedExt = null;
        view = 'installed';
      }
      infoMsg = `Extensão removida: ${pkgName}`;
    } catch (e) {
      errorMsg = formatErr(e);
    }
  }

  function openInstalledExt(ext: InstalledExtension) {
    selectedExt = ext;
    const preferred = ext.sources.find((s) => s.lang === 'en') ?? ext.sources.find((s) => s.lang === 'pt-BR') ?? ext.sources[0];
    selectedSourceId = preferred?.id ?? '';
    searchResults = [];
    view = 'search';
  }

  async function runSearch() {
    if (!selectedExt || !selectedSourceId) return;
    errorMsg = '';
    busy = true;
    busyLabel = 'Buscando obras na extensão...';
    try {
      const res = await invoke<{ mangas: MangaItem[]; hasNextPage: boolean }>('search_manga', {
        pkgName: selectedExt.pkgName,
        sourceId: selectedSourceId,
        query: searchQuery.trim(),
        page: 1,
      });
      searchResults = res.mangas;
      await refreshStatus();
      if (res.mangas.length === 0) infoMsg = 'Nenhuma obra encontrada para esta consulta.';
    } catch (e) {
      errorMsg = formatErr(e);
    } finally {
      busy = false;
      busyLabel = '';
    }
  }

  async function openManga(manga: MangaItem) {
    if (!selectedExt || !selectedSourceId) return;
    errorMsg = '';
    selectedManga = manga;
    chapters = [];
    view = 'details';
    busy = true;
    busyLabel = 'Carregando detalhes e capítulos...';
    try {
      const [details, chRes] = await Promise.all([
        invoke<MangaItem>('get_manga_details', {
          pkgName: selectedExt.pkgName,
          sourceId: selectedSourceId,
          mangaUrl: manga.url,
          title: manga.title,
        }),
        invoke<{ chapters: ChapterItem[] }>('get_chapter_list', {
          pkgName: selectedExt.pkgName,
          sourceId: selectedSourceId,
          mangaUrl: manga.url,
          title: manga.title,
        }),
      ]);
      selectedManga = details;
      chapters = chRes.chapters;
    } catch (e) {
      errorMsg = formatErr(e);
    } finally {
      busy = false;
      busyLabel = '';
    }
  }

  async function openChapter(ch: ChapterItem) {
    if (!selectedExt || !selectedSourceId) return;
    errorMsg = '';
    selectedChapter = ch;
    pages = [];
    currentPageIndex = 0;
    currentImageSrc = '';
    currentImageMeta = '';
    view = 'reader';
    busy = true;
    busyLabel = 'Obtendo lista de páginas...';
    try {
      const res = await invoke<{ pages: PageItem[] }>('get_page_list', {
        pkgName: selectedExt.pkgName,
        sourceId: selectedSourceId,
        chapterUrl: ch.url,
        chapterName: ch.name,
      });
      pages = res.pages;
      if (pages.length === 0) {
        errorMsg = 'O capítulo não retornou páginas.';
        return;
      }
      await loadPage(0);
    } catch (e) {
      errorMsg = formatErr(e);
    } finally {
      busy = false;
      busyLabel = '';
    }
  }

  async function loadPage(idx: number) {
    if (!selectedExt || !selectedSourceId || idx < 0 || idx >= pages.length) return;
    errorMsg = '';
    busy = true;
    busyLabel = `Baixando página ${idx + 1}/${pages.length}...`;
    try {
      const p = pages[idx];
      const img = await invoke<PageImagePayload>('fetch_page_image', {
        pkgName: selectedExt.pkgName,
        sourceId: selectedSourceId,
        page: p,
      });
      currentPageIndex = idx;
      currentImageSrc = `data:${img.mime};base64,${img.dataBase64}`;
      currentImageMeta = `${img.mime} • ${(img.size / 1024).toFixed(1)} KiB`;
    } catch (e) {
      errorMsg = formatErr(e);
    } finally {
      busy = false;
      busyLabel = '';
    }
  }

  function handleKeydown(e: KeyboardEvent) {
    if (view !== 'reader') return;
    if (e.key === 'ArrowRight' && currentPageIndex < pages.length - 1) {
      e.preventDefault();
      void loadPage(currentPageIndex + 1);
    } else if (e.key === 'ArrowLeft' && currentPageIndex > 0) {
      e.preventDefault();
      void loadPage(currentPageIndex - 1);
    } else if (e.key === 'Escape') {
      e.preventDefault();
      view = 'details';
    }
  }

  onMount(async () => {
    window.addEventListener('keydown', handleKeydown);
    await Promise.all([refreshInstalled(), refreshStatus()]);
    if (installed.length > 0) view = 'installed';
  });

  onDestroy(() => {
    window.removeEventListener('keydown', handleKeydown);
  });
</script>

<div class="app-shell">
  <aside class="sidebar" aria-label="Navegação principal">
    <div class="brand">
      <div class="brand-title">Project Nox</div>
      <div class="brand-sub">Desktop • Prova Vertical M1</div>
    </div>

    <button class="nav-btn" class:active={view === 'catalog'} onclick={() => (view = 'catalog')} data-testid="nav-catalog">
      <span>Catálogo</span>
      {#if catalog}<span class="badge">{catalog.extensionCount}</span>{/if}
    </button>
    <button class="nav-btn" class:active={view === 'installed'} onclick={() => { view = 'installed'; void refreshInstalled(); }} data-testid="nav-installed">
      <span>Instaladas</span>
      <span class="badge">{installed.length}</span>
    </button>
    <button class="nav-btn" class:active={view === 'search'} disabled={!selectedExt} onclick={() => (view = 'search')} data-testid="nav-search">
      <span>Busca</span>
    </button>
    <button class="nav-btn" class:active={view === 'details'} disabled={!selectedManga} onclick={() => (view = 'details')} data-testid="nav-details">
      <span>Detalhes</span>
    </button>
    <button class="nav-btn" class:active={view === 'reader'} disabled={!selectedChapter} onclick={() => (view = 'reader')} data-testid="nav-reader">
      <span>Leitor</span>
    </button>
    <button class="nav-btn" class:active={view === 'status'} onclick={() => { view = 'status'; void refreshStatus(); }} data-testid="nav-status">
      <span>Diagnóstico</span>
    </button>

    <div class="sidebar-status" data-testid="sidebar-status">
      <div>
        <span class="dot" class:on={bridgeStatus?.sandboxAvailable} class:off={!bridgeStatus?.sandboxAvailable}></span>
        Sandbox: {bridgeStatus?.sandboxAvailable ? 'Ativa (bwrap)' : 'Bloqueada'}
      </div>
      <div class="meta">Workers JVM ativos: {bridgeStatus?.activeWorkers.length ?? 0}</div>
      {#if busy}<div class="meta" style="color: var(--accent-yellow);">{busyLabel}</div>{/if}
    </div>
  </aside>

  <main class="main-area">
    {#if errorMsg}
      <div class="banner-err" role="alert" data-testid="error-banner">
        <span>{errorMsg}</span>
        <button onclick={() => (errorMsg = '')}>Fechar</button>
      </div>
    {/if}
    {#if infoMsg}
      <div class="banner-ok" data-testid="info-banner">{infoMsg}</div>
    {/if}

    {#if view === 'catalog'}
      <section class="panel" style="flex: 1;">
        <h2 style="margin: 0; font-size: 16px;">Adicionar repositório de extensões (Mangá)</h2>
        <div class="row">
          <input
            type="url"
            placeholder="Cole URL de index.min.json ou index.pb"
            bind:value={repoUrl}
            onkeydown={(e) => e.key === 'Enter' && loadCatalog()}
            data-testid="repo-url-input"
          />
          <button class="primary" disabled={busy} onclick={loadCatalog} data-testid="load-repo-btn">Carregar</button>
        </div>

        {#if catalog}
          <div class="row" style="justify-content: space-between;">
            <span class="meta" data-testid="catalog-summary">
              {catalog.name} • Formato: <strong>{catalog.format}</strong> • {catalog.extensionCount} extensões
            </span>
            <input
              style="max-width: 280px;"
              placeholder="Filtrar extensão..."
              bind:value={catalogFilter}
              data-testid="catalog-filter-input"
            />
          </div>
          <div class="scroll-y">
            <div class="ext-grid">
              {#each filteredExtensions as ext (ext.pkgName)}
                <article class="ext-card" data-testid="catalog-ext-card">
                  <div class="row" style="justify-content: space-between;">
                    <strong>{ext.name}</strong>
                    <span class="badge">{ext.lang} • v{ext.versionName}</span>
                  </div>
                  <div class="meta">{ext.pkgName}</div>
                  <div class="meta">{ext.sources.length} fonte(s) • {ext.isNsfw ? '+18' : 'SFW'}</div>
                  <button
                    class="primary"
                    disabled={busy}
                    onclick={() => installExt(ext)}
                    data-testid={`install-${ext.pkgName}`}
                  >
                    Instalar APK
                  </button>
                </article>
              {/each}
            </div>
          </div>
        {:else}
          <p class="meta">Instalação limpa: nenhum repositório pré-imposto. Cole a URL oficial ou local de teste.</p>
        {/if}
      </section>
    {:else if view === 'installed'}
      <section class="panel" style="flex: 1;">
        <h2 style="margin: 0; font-size: 16px;">Extensões instaladas (SQLite persistente)</h2>
        <div class="scroll-y">
          {#if installed.length === 0}
            <p class="meta">Nenhuma extensão instalada ainda. Vá para Catálogo.</p>
          {:else}
            <div class="ext-grid">
              {#each installed as ext (ext.pkgName)}
                <article class="ext-card" data-testid={`installed-${ext.pkgName}`}>
                  <div class="row" style="justify-content: space-between;">
                    <strong>{ext.name}</strong>
                    <span class="badge">v{ext.versionName}</span>
                  </div>
                  <div class="meta">{ext.pkgName}</div>
                  <div class="meta">SHA-256: {ext.apkSha256.slice(0, 16)}…</div>
                  <div class="meta">Fontes: {ext.sources.length}</div>
                  <div class="row">
                    <button class="primary" onclick={() => openInstalledExt(ext)}>Abrir</button>
                    <button class="danger" onclick={() => removeExt(ext.pkgName)}>Remover</button>
                  </div>
                </article>
              {/each}
            </div>
          {/if}
        </div>
      </section>
    {:else if view === 'search' && selectedExt}
      <section class="panel" style="flex: 1;">
        <div class="row" style="justify-content: space-between;">
          <h2 style="margin: 0; font-size: 16px;">{selectedExt.name} — Busca</h2>
          <select bind:value={selectedSourceId} style="background: var(--bg-void); border: 1px solid var(--border); border-radius: 8px; padding: 6px 10px;" data-testid="source-select">
            {#each selectedExt.sources as s (s.id)}
              <option value={s.id}>{s.name} ({s.lang}) — {s.id}</option>
            {/each}
          </select>
        </div>
        <div class="row">
          <input
            placeholder="Buscar obra (vazio = populares)..."
            bind:value={searchQuery}
            onkeydown={(e) => e.key === 'Enter' && runSearch()}
            data-testid="search-input"
          />
          <button class="primary" disabled={busy} onclick={runSearch} data-testid="search-btn">Buscar</button>
        </div>
        <div class="scroll-y">
          <div class="manga-grid">
            {#each searchResults as m (m.url)}
              <button class="manga-card" onclick={() => openManga(m)} data-testid="manga-card">
                {#if m.thumbnailUrl}
                  <img class="manga-cover" src={coverCache[m.thumbnailUrl] ?? m.thumbnailUrl} alt={m.title} loading="lazy" />
                {/if}
                <strong style="font-size: 13px;">{m.title}</strong>
                <span class="meta">{m.url}</span>
              </button>
            {/each}
          </div>
        </div>
      </section>
    {:else if view === 'details' && selectedManga}
      <section class="panel" style="flex: 1;">
        <div class="row" style="justify-content: space-between;">
          <h2 style="margin: 0; font-size: 18px;" data-testid="details-title">{selectedManga.title}</h2>
          <button onclick={() => (view = 'search')}>Voltar</button>
        </div>
        <div class="details-layout">
          <div style="display: flex; flex-direction: column; gap: 8px; overflow-y: auto;">
            {#if selectedManga.thumbnailUrl}
              <img class="manga-cover" src={coverCache[selectedManga.thumbnailUrl] ?? selectedManga.thumbnailUrl} alt={selectedManga.title} />
            {/if}
            <div class="meta"><strong>Autor:</strong> {selectedManga.author || '—'}</div>
            <div class="meta"><strong>Gêneros:</strong> {selectedManga.genre || '—'}</div>
            <div class="meta" style="line-height: 1.45;">{selectedManga.description || ''}</div>
          </div>
          <div class="chapter-list" data-testid="chapter-list">
            <div class="meta">{chapters.length} capítulo(s)</div>
            {#each chapters as ch (ch.url)}
              <button class="chapter-row" onclick={() => openChapter(ch)} data-testid="chapter-row">
                <span>{ch.name}</span>
                <span class="meta">{ch.scanlator}</span>
              </button>
            {/each}
          </div>
        </div>
      </section>
    {:else if view === 'reader' && selectedChapter}
      <section class="reader-view">
        <div class="reader-bar">
          <div>
            <strong>{selectedManga?.title}</strong>
            <div class="meta">{selectedChapter.name}</div>
          </div>
          <div class="row">
            <button disabled={busy || currentPageIndex <= 0} onclick={() => loadPage(currentPageIndex - 1)} data-testid="prev-page-btn">Anterior</button>
            <span class="badge" data-testid="page-indicator">Página {pages.length ? currentPageIndex + 1 : 0} / {pages.length}</span>
            <button class="primary" disabled={busy || currentPageIndex >= pages.length - 1} onclick={() => loadPage(currentPageIndex + 1)} data-testid="next-page-btn">Próxima</button>
            <button onclick={() => (view = 'details')}>Fechar (Esc)</button>
          </div>
        </div>
        <div class="reader-stage">
          {#if currentImageSrc}
            <img src={currentImageSrc} alt={`Página ${currentPageIndex + 1}`} data-testid="reader-image" />
          {:else}
            <span class="meta">{busy ? busyLabel : 'Sem imagem carregada.'}</span>
          {/if}
        </div>
        <div class="meta" style="text-align: center;" data-testid="reader-meta">
          {currentImageMeta} • Atalhos: ← / → / Esc
        </div>
      </section>
    {:else if view === 'status'}
      <section class="panel" style="flex: 1;">
        <h2 style="margin: 0; font-size: 16px;">Diagnóstico do Runtime & Sandbox</h2>
        <div class="meta"><strong>Sandbox:</strong> {bridgeStatus?.sandboxAvailable ? 'Ativa' : 'Bloqueada'} — {bridgeStatus?.sandboxDetail}</div>
        <div class="meta"><strong>JRE embutido:</strong> {bridgeStatus?.jrePath}</div>
        <div class="meta"><strong>Bridge JAR:</strong> {bridgeStatus?.bridgeJarPath}</div>
        <div class="meta"><strong>Workers ativos:</strong></div>
        <ul>
          {#each bridgeStatus?.activeWorkers ?? [] as w}
            <li class="meta">origin={w.originHash} • pid={w.pid ?? '—'} • alive={w.alive}</li>
          {/each}
        </ul>
      </section>
    {/if}
  </main>
</div>
