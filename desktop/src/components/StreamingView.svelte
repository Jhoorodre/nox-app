<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import Icon from './Icon.svelte';
  import type { ExternalRepo, LibraryItem } from '../lib/types';

  interface StremioCatalog {
    type: string;
    id: string;
    name: string;
    supports_search?: boolean;
  }

  let {
    externalRepos,
    animeOnly = false,
    initialAddonId = '',
    onOpenAddonsStore,
    onPlayStream,
    onAddToLibrary,
    onNotify,
  }: {
    externalRepos: ExternalRepo[];
    animeOnly?: boolean;
    initialAddonId?: string;
    onOpenAddonsStore: () => void;
    onPlayStream: (url: string, title: string, opts?: Array<{ url: string; quality?: string }>, subtitles?: string[]) => void;
    onAddToLibrary: (item: LibraryItem) => Promise<void>;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  } = $props();

  const activeAddons = $derived(externalRepos.filter((r) => r.enabled && r.format === 'Stremio'));

  let selectedAddonId = $state('');
  let catalogs = $state<StremioCatalog[]>([]);
  let selectedCatKey = $state('');
  let searchQuery = $state('');
  let loading = $state(false);
  let items = $state<any[]>([]);
  let selectedMeta = $state<any | null>(null);
  let selectedVideo = $state<any | null>(null);
  let streams = $state<any[]>([]);
  let loadingStreams = $state(false);
  let debridProviders = $state<Array<{ id: string; displayName: string; configured: boolean }>>([]);

  $effect(() => {
    if (initialAddonId && activeAddons.some((a) => a.id === initialAddonId)) {
      if (selectedAddonId !== initialAddonId) {
        selectedAddonId = initialAddonId;
        loadAddonManifest(initialAddonId);
      }
    }
  });

  async function loadAddonManifest(addonId: string) {
    const repo = activeAddons.find((a) => a.id === addonId);
    if (!repo) return;
    selectedAddonId = addonId;
    items = [];
    selectedMeta = null;
    selectedVideo = null;
    streams = [];
    loading = true;
    try {
      const m = await invoke<any>('stremio_manifest', { manifestUrl: repo.url });
      const rawCats: StremioCatalog[] = Array.isArray(m?.catalogs) ? m.catalogs : [];
      catalogs = animeOnly
        ? rawCats.filter((c) => /anime/i.test(c.type) || /anime/i.test(c.id) || /anime/i.test(c.name))
        : rawCats;
      if (catalogs.length > 0) {
        const first = catalogs[0];
        selectedCatKey = `${first.type}::${first.id}`;
        await fetchCatalog(repo, first.type, first.id, '');
      } else {
        selectedCatKey = '';
      }
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro carregando catálogo do addon.', 'err');
    } finally {
      loading = false;
    }
  }

  async function fetchCatalog(repo: ExternalRepo, type: string, catalogId: string, q: string) {
    loading = true;
    selectedMeta = null;
    selectedVideo = null;
    streams = [];
    try {
      const res = await invoke<any[]>('stremio_catalog', {
        manifestUrl: repo.url,
        contentType: type,
        catalogId,
        searchQuery: q.trim() || null,
      });
      items = Array.isArray(res) ? res : [];
    } catch (e) {
      items = [];
      onNotify(typeof e === 'string' ? e : 'Erro ao consultar catálogo.', 'err');
    } finally {
      loading = false;
    }
  }

  async function openItem(it: any) {
    const repo = activeAddons.find((a) => a.id === selectedAddonId);
    if (!repo) return;
    loading = true;
    selectedVideo = null;
    streams = [];
    try {
      const meta = await invoke<any>('stremio_meta', {
        manifestUrl: repo.url,
        contentType: it.type || selectedCatKey.split('::')[0] || 'movie',
        itemId: it.id,
      });
      selectedMeta = meta;
      if (debridProviders.length === 0) {
        invoke<any[]>('debrid_list_providers')
          .then((list) => (debridProviders = list.filter((x) => x.configured)))
          .catch(() => {});
      }
      if (!meta?.videos?.length) {
        await loadStreamsForVideo({ id: meta?.id || it.id, title: meta?.name || it.name || '' });
      }
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao carregar detalhes.', 'err');
    } finally {
      loading = false;
    }
  }

  async function loadStreamsForVideo(vid: any) {
    const repo = activeAddons.find((a) => a.id === selectedAddonId);
    if (!repo || !selectedMeta) return;
    selectedVideo = vid;
    loadingStreams = true;
    streams = [];
    try {
      const res = await invoke<any[]>('stremio_streams', {
        manifestUrl: repo.url,
        contentType: selectedMeta.type || 'movie',
        videoId: vid.id,
      });
      streams = Array.isArray(res) ? res : [];
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao buscar fontes de reprodução.', 'err');
    } finally {
      loadingStreams = false;
    }
  }

  async function playStreamEntry(s: any) {
    const title = selectedVideo?.title
      ? `${selectedMeta?.name || ''} — ${selectedVideo.title}`
      : (selectedMeta?.name || 'Streaming');
    if (s.url && !s.is_torrent_info_hash && !s.info_hash) {
      const httpOpts = streams
        .filter((x) => x.url && !x.is_torrent_info_hash && !x.info_hash)
        .map((x) => ({ url: x.url, quality: x.title || x.name || undefined }));
      onPlayStream(s.url, title, httpOpts, []);
      return;
    }
    if (s.info_hash || s.is_torrent_info_hash) {
      const configured = debridProviders.find((d) => d.configured);
      if (configured && s.info_hash) {
        try {
          const magnet = `magnet:?xt=urn:btih:${s.info_hash}`;
          const resolved = await invoke<{ url?: string; filename?: string }>('debrid_resolve_magnet', {
            providerId: configured.id,
            magnet,
            season: selectedVideo?.season ?? null,
            episode: selectedVideo?.episode ?? null,
          });
          if (resolved?.url) {
            onPlayStream(resolved.url, title, [], []);
            return;
          }
        } catch (e) {
          onNotify(typeof e === 'string' ? e : 'Falha ao resolver via Debrid.', 'err');
          return;
        }
      }
      onNotify('Fonte P2P/torrent requer Debrid configurado ou ativação explícita de P2P nas configurações.', 'err');
    }
  }

  async function saveToLibrary() {
    if (!selectedMeta) return;
    const isAnimeType = animeOnly || /anime/i.test(String(selectedMeta.type || '')) || String(selectedMeta.id || '').startsWith('kitsu:');
    const targetType: 'anime' | 'streaming' = isAnimeType ? 'anime' : 'streaming';
    const repo = activeAddons.find((a) => a.id === selectedAddonId);
    const idKey = `${targetType}:${repo?.id || 'addon'}:${selectedMeta.id}`;
    await onAddToLibrary({
      stableId: idKey,
      contentType: targetType,
      sourceId: 0,
      url: `stremio://${repo?.id || 'addon'}/${selectedMeta.type || 'movie'}/${selectedMeta.id}`,
      title: selectedMeta.name || selectedMeta.id,
      author: selectedMeta.director?.[0] || repo?.name || null,
      coverUrl: selectedMeta.poster || null,
      originalCoverUrl: selectedMeta.poster || null,
      category: 'Default',
      favorite: true,
      chaptersRead: 0,
      chaptersTotal: Array.isArray(selectedMeta.videos) ? selectedMeta.videos.length : 1,
      updatedAt: new Date().toISOString(),
    });
  }
</script>

<div class="streaming-view" data-testid={animeOnly ? 'anime-addons-strip' : 'streaming-view'}>
  {#if activeAddons.length === 0}
    {#if !animeOnly}
      <div class="empty-state" style="padding:40px 16px">
        <div class="empty-icon-ring"><Icon name="streaming" size={32} /></div>
        <h3>Nenhum addon de Streaming instalado</h3>
        <p style="max-width:460px">
          Adicione manifestos Stremio, plugins Nuvio JS ou CloudStream na loja independente <strong>Addons e Plugins</strong>.
          Nenhum catálogo externo é carregado automaticamente.
        </p>
        <button type="button" class="btn btn-primary" onclick={onOpenAddonsStore}>
          <Icon name="addon" size={16} />
          <span>Abrir Addons e Plugins</span>
        </button>
      </div>
    {/if}
  {:else}
    <div class="surface-card" style="padding:12px 14px;display:flex;flex-direction:column;gap:10px">
      <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
        <span style="font-weight:700;font-size:0.88rem">{animeOnly ? 'Addons de Anime' : 'Streaming'}</span>
        {#each activeAddons as addon (addon.id)}
          <button
            type="button"
            class="chip"
            class:active={selectedAddonId === addon.id}
            onclick={() => loadAddonManifest(addon.id)}
          >
            {addon.name}
          </button>
        {/each}
        {#if !animeOnly}
          <button type="button" class="btn btn-ghost btn-sm" style="margin-inline-start:auto" onclick={onOpenAddonsStore}>
            Gerenciar addons
          </button>
        {/if}
      </div>

      {#if catalogs.length > 0}
        <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
          <select
            class="nox-input"
            style="width:auto;min-width:180px"
            bind:value={selectedCatKey}
            onchange={() => {
              const repo = activeAddons.find((a) => a.id === selectedAddonId);
              const [tp, cid] = selectedCatKey.split('::');
              if (repo && tp && cid) fetchCatalog(repo, tp, cid, searchQuery);
            }}
          >
            {#each catalogs as c}
              <option value="{c.type}::{c.id}">{c.name || c.id} ({c.type})</option>
            {/each}
          </select>
          <input
            type="text"
            class="nox-input"
            style="flex:1;min-width:180px"
            placeholder="Buscar no catálogo selecionado..."
            bind:value={searchQuery}
            onkeydown={(e) => {
              if (e.key === 'Enter') {
                const repo = activeAddons.find((a) => a.id === selectedAddonId);
                const [tp, cid] = selectedCatKey.split('::');
                if (repo && tp && cid) fetchCatalog(repo, tp, cid, searchQuery);
              }
            }}
          />
          <button
            type="button"
            class="btn btn-tonal btn-sm"
            disabled={loading}
            onclick={() => {
              const repo = activeAddons.find((a) => a.id === selectedAddonId);
              const [tp, cid] = selectedCatKey.split('::');
              if (repo && tp && cid) fetchCatalog(repo, tp, cid, searchQuery);
            }}
          >
            Buscar
          </button>
        </div>
      {/if}
    </div>

    {#if loading}
      <div style="padding:20px;text-align:center;color:var(--text-dim);font-size:0.88rem">Carregando...</div>
    {:else if selectedMeta}
      <div class="surface-card" style="padding:16px;display:flex;flex-direction:column;gap:12px">
        <div style="display:flex;gap:14px;flex-wrap:wrap;align-items:flex-start">
          {#if selectedMeta.poster}
            <img src={selectedMeta.poster} alt={selectedMeta.name} style="width:120px;border-radius:10px;object-fit:cover" />
          {/if}
          <div style="flex:1;min-width:220px;display:flex;flex-direction:column;gap:8px">
            <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap">
              <h3 style="margin:0;font-size:1.15rem">{selectedMeta.name}</h3>
              <div style="display:flex;gap:6px">
                <button type="button" class="btn btn-tonal btn-sm" onclick={saveToLibrary}>Adicionar à Biblioteca</button>
                <button type="button" class="btn btn-ghost btn-sm" onclick={() => { selectedMeta = null; streams = []; }}>Voltar</button>
              </div>
            </div>
            {#if selectedMeta.year || selectedMeta.type}
              <div style="font-size:0.78rem;color:var(--text-dim)">
                {selectedMeta.type || ''}{selectedMeta.year ? ` · ${selectedMeta.year}` : ''}
              </div>
            {/if}
            {#if selectedMeta.description}
              <p style="margin:0;font-size:0.86rem;color:var(--text-muted);line-height:1.45">{selectedMeta.description}</p>
            {/if}
          </div>
        </div>

        {#if selectedMeta.videos?.length}
          <div style="font-weight:650;font-size:0.88rem">Episódios ({selectedMeta.videos.length})</div>
          <div style="display:grid;grid-template-columns:repeat(auto-fill,minmax(220px,1fr));gap:6px;max-height:240px;overflow-y:auto">
            {#each selectedMeta.videos as v (v.id)}
              <button
                type="button"
                class="chip"
                class:active={selectedVideo?.id === v.id}
                style="justify-content:flex-start;text-align:start"
                onclick={() => loadStreamsForVideo(v)}
              >
                {v.season ? `T${v.season} ` : ''}{v.episode ? `E${v.episode} — ` : ''}{v.title || v.id}
              </button>
            {/each}
          </div>
        {/if}

        <div style="font-weight:650;font-size:0.88rem">Seletor de fontes</div>
        {#if loadingStreams}
          <div style="font-size:0.84rem;color:var(--text-dim)">Buscando fontes...</div>
        {:else if streams.length === 0}
          <div style="font-size:0.84rem;color:var(--text-dim)">Nenhuma fonte retornada pelo addon para este título.</div>
        {:else}
          <div style="display:flex;flex-direction:column;gap:6px">
            {#each streams as s, i (i)}
              <button
                type="button"
                class="surface-card"
                style="padding:10px 12px;display:flex;justify-content:space-between;align-items:center;gap:10px;text-align:start;cursor:pointer"
                onclick={() => playStreamEntry(s)}
              >
                <div style="min-width:0;flex:1">
                  <div style="font-weight:650;font-size:0.88rem">{s.name || 'Fonte'}</div>
                  {#if s.title}
                    <div style="font-size:0.78rem;color:var(--text-muted);white-space:pre-wrap;word-break:break-word">{s.title}</div>
                  {/if}
                  {#if s.filename || s.video_size || s.info_hash}
                    <div style="font-size:0.72rem;color:var(--text-dim);margin-top:2px">
                      {[
                        s.filename ? s.filename : null,
                        s.video_size ? `${(s.video_size / (1024 * 1024 * 1024)).toFixed(2)} GB` : null,
                        s.info_hash ? 'Magnet/P2P' : null,
                      ].filter(Boolean).join(' · ')}
                    </div>
                  {/if}
                </div>
                <Icon name="play" size={18} />
              </button>
            {/each}
          </div>
        {/if}
      </div>
    {:else if items.length > 0}
      <div class="ext-grid" style="grid-template-columns:repeat(auto-fill,minmax(160px,1fr))">
        {#each items as it (it.id)}
          <button
            type="button"
            class="surface-card"
            style="padding:8px;display:flex;flex-direction:column;gap:6px;text-align:start;cursor:pointer"
            onclick={() => openItem(it)}
          >
            {#if it.poster}
              <img src={it.poster} alt={it.name} loading="lazy" style="width:100%;aspect-ratio:2/3;object-fit:cover;border-radius:8px" />
            {:else}
              <div style="width:100%;aspect-ratio:2/3;border-radius:8px;background:rgba(139,92,246,0.1);display:flex;align-items:center;justify-content:center">
                <Icon name="streaming" size={26} />
              </div>
            {/if}
            <div style="font-size:0.82rem;font-weight:600;line-height:1.25">{it.name}</div>
          </button>
        {/each}
      </div>
    {/if}
  {/if}
</div>

<style>
  .streaming-view {
    display: flex;
    flex-direction: column;
    gap: 12px;
    max-width: 1120px;
    margin: 0 auto;
    width: 100%;
    padding-bottom: 120px;
  }
</style>
