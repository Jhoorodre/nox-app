<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { onMount } from 'svelte';
  import Icon from './Icon.svelte';
  import NoxSelect from './ui/NoxSelect.svelte';
  import ChapterDownloadButton from './ChapterDownloadButton.svelte';
  import { downloadStore } from '../lib/downloadStore.svelte';
  import type { ExternalRepo, LibraryItem } from '../lib/types';

  interface StremioCatalog {
    type: string;
    id: string;
    name: string;
    supports_search?: boolean;
    extra_supported?: string[];
  }

  interface InstalledPluginItem {
    id: string;
    repoId: string;
    format: string;
    internalName: string;
    name: string;
    version: string;
    pluginClass: string;
    providerNames: string[];
    language: string;
    description: string;
    enabled: boolean;
    sourceId: number;
  }

  interface UnifiedProvider {
    id: string;
    name: string;
    format: 'Stremio' | 'CloudStream' | 'Nuvio JS';
    url?: string;
    plugin?: InstalledPluginItem;
    repo?: ExternalRepo;
  }

  let {
    externalRepos,
    animeOnly = false,
    initialAddonId = '',
    filterLangs = ['*'],
    hiddenIds = [],
    sortMode = 'name_asc',
    filterFormats = ['Stremio', 'CloudStream', 'Nuvio JS'],
    onOpenAddonsStore,
    onOpenFilter,
    onResetFilter,
    onPlayStream,
    onAddToLibrary,
    onNotify,
  }: {
    externalRepos: ExternalRepo[];
    animeOnly?: boolean;
    initialAddonId?: string;
    filterLangs?: string[];
    hiddenIds?: string[];
    sortMode?: string;
    filterFormats?: string[];
    onOpenAddonsStore: () => void;
    onOpenFilter?: () => void;
    onResetFilter?: () => void;
    onPlayStream: (
      url: string,
      title: string,
      opts?: Array<{ url: string; quality?: string; headers?: Record<string, string> }>,
      subtitles?: string[],
      headers?: Record<string, string>,
      meta?: { infoHash?: string }
    ) => void;
    onAddToLibrary: (item: LibraryItem) => Promise<void>;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  } = $props();

  let installedPlugins = $state<InstalledPluginItem[]>([]);
  let torrentPolicy = $state<{ p2pEnabled?: boolean; privacyAcknowledged?: boolean } | null>(null);

  const allInstalledRepos = $derived(externalRepos);
  const allActiveBeforeFilter = $derived.by<UnifiedProvider[]>(() => {
    const out: UnifiedProvider[] = [];
    for (const r of externalRepos) {
      if (r.enabled && r.format === 'Stremio') {
        out.push({ id: r.id, name: r.name, format: 'Stremio', url: r.url, repo: r });
      }
    }
    for (const p of installedPlugins) {
      if (p.enabled && (p.format === 'CloudStream' || p.format === 'Nuvio JS')) {
        out.push({ id: p.id, name: p.name, format: p.format as 'CloudStream' | 'Nuvio JS', plugin: p });
      }
    }
    return out;
  });

  const activeProviders = $derived.by<UnifiedProvider[]>(() => {
    const normLang = (s: string) => {
      const c = (s || 'all').trim().toLowerCase().replace('_', '-');
      if (c === 'pt-br') return 'pt-BR';
      if (c === 'pt-pt' || c === 'pt') return 'pt';
      return c || 'all';
    };
    const matchLang = (raw: string) => {
      if (!filterLangs || filterLangs.includes('*')) return true;
      const eff = filterLangs.filter((x) => x !== '__multi_off__');
      if (eff.length === 0) return false;
      const multiOff = filterLangs.includes('__multi_off__');
      const c = normLang(raw);
      if (eff.map(normLang).includes(c)) {
        if (c === 'all' && multiOff) return false;
        return true;
      }
      return false;
    };
    const out = allActiveBeforeFilter.filter((p) => {
      if (hiddenIds.includes(p.id)) return false;
      if (filterFormats.length > 0 && !filterFormats.includes(p.format)) return false;
      if (!matchLang(p.plugin?.language || 'all')) return false;
      return true;
    });
    if (sortMode === 'name_desc') return [...out].sort((a, b) => b.name.localeCompare(a.name));
    if (sortMode === 'lang_asc') return [...out].sort((a, b) => (a.plugin?.language || 'all').localeCompare(b.plugin?.language || 'all') || a.name.localeCompare(b.name));
    return [...out].sort((a, b) => a.name.localeCompare(b.name));
  });

  // Distinguish all states including filtered_out (Adendo 05 AD5-01)
  const emptyStateKind = $derived.by<'none_added' | 'repos_only' | 'all_disabled' | 'filtered_out' | 'ready'>(() => {
    if (activeProviders.length > 0) return 'ready';
    if (allActiveBeforeFilter.length > 0) return 'filtered_out';
    const hasAnyInstalledPlugin = installedPlugins.length > 0;
    const hasAnyStremio = externalRepos.some((r) => r.format === 'Stremio');
    const hasAnyRepo = externalRepos.some((r) => r.format === 'CloudStream' || r.format === 'Nuvio JS');
    if (hasAnyStremio || hasAnyInstalledPlugin) return 'all_disabled';
    if (hasAnyRepo) return 'repos_only';
    if (allInstalledRepos.length === 0) return 'none_added';
    return 'none_added';
  });

  let selectedProviderId = $state('');
  let catalogs = $state<StremioCatalog[]>([]);
  let selectedCatKey = $state('');
  let searchQuery = $state('');
  let nuvioTmdbId = $state('550');
  let nuvioMediaType = $state<'movie' | 'tv'>('movie');
  let nuvioSeason = $state(1);
  let nuvioEpisode = $state(1);
  let catalogSkip = $state(0);
  let catalogHasMore = $state(false);
  let loading = $state(false);
  let loadError = $state('');
  let items = $state<any[]>([]);
  let selectedMeta = $state<any | null>(null);
  let selectedVideo = $state<any | null>(null);
  let streams = $state<any[]>([]);
  let loadingStreams = $state(false);
  let debridProviders = $state<Array<{ id: string; displayName: string; configured: boolean }>>([]);

  const activeProvider = $derived(activeProviders.find((p) => p.id === selectedProviderId) ?? null);
  const catalogOptions = $derived(catalogs.map((c) => ({ value: `${c.type}::${c.id}`, label: `${c.name || c.id} (${c.type})` })));

  async function refreshPlugins() {
    const [pl, tp] = await Promise.all([
      invoke<InstalledPluginItem[]>('list_installed_external_plugins').catch(() => []),
      invoke<{ p2pEnabled?: boolean; privacyAcknowledged?: boolean }>('torrent_get_policy').catch(() => null),
    ]);
    installedPlugins = Array.isArray(pl) ? pl : [];
    torrentPolicy = tp;
  }

  onMount(() => {
    void refreshPlugins();
  });

  $effect(() => {
    if (initialAddonId && activeProviders.some((a) => a.id === initialAddonId)) {
      if (selectedProviderId !== initialAddonId) {
        void selectProvider(initialAddonId);
      }
    } else if (!selectedProviderId && activeProviders.length > 0) {
      void selectProvider(activeProviders[0].id);
    }
  });

  async function selectProvider(pid: string) {
    const prov = activeProviders.find((a) => a.id === pid);
    if (!prov) return;
    selectedProviderId = pid;
    items = [];
    selectedMeta = null;
    selectedVideo = null;
    streams = [];
    loadError = '';
    catalogSkip = 0;
    catalogHasMore = false;
    catalogs = [];
    if (prov.format === 'Stremio' && prov.url) {
      loading = true;
      try {
        const m = await invoke<any>('stremio_manifest', { manifestUrl: prov.url });
        const rawCats: StremioCatalog[] = Array.isArray(m?.catalogs) ? m.catalogs : [];
        catalogs = animeOnly
          ? rawCats.filter((c) => /anime/i.test(c.type) || /anime/i.test(c.id) || /anime/i.test(c.name))
          : rawCats;
        if (catalogs.length > 0) {
          const first = catalogs[0];
          selectedCatKey = `${first.type}::${first.id}`;
          await fetchStremioCatalog(prov.url, first.type, first.id, '', 0, false);
        } else {
          selectedCatKey = '';
        }
      } catch (e) {
        loadError = typeof e === 'string' ? e : 'Erro carregando manifesto do addon.';
        onNotify(loadError, 'err');
      } finally {
        loading = false;
      }
    } else if (prov.format === 'CloudStream' && prov.plugin) {
      await loadCloudStreamHome(prov.plugin, 1);
    }
  }

  async function fetchStremioCatalog(url: string, type: string, catalogId: string, q: string, skip: number, append: boolean) {
    loading = true;
    loadError = '';
    if (!append) {
      selectedMeta = null;
      selectedVideo = null;
      streams = [];
    }
    try {
      const res = await invoke<any[]>('stremio_catalog', {
        manifestUrl: url,
        contentType: type,
        catalogId,
        searchQuery: q.trim() || null,
        skip: skip > 0 ? skip : null,
      });
      const list = Array.isArray(res) ? res : [];
      items = append ? [...items, ...list.filter((n) => !items.some((e) => e.id === n.id))] : list;
      catalogSkip = skip;
      const cat = catalogs.find((c) => `${c.type}::${c.id}` === `${type}::${catalogId}`);
      const supportsSkip = Array.isArray(cat?.extra_supported) && cat!.extra_supported!.some((x) => x.toLowerCase() === 'skip');
      catalogHasMore = supportsSkip && list.length >= 20;
    } catch (e) {
      if (!append) items = [];
      loadError = typeof e === 'string' ? e : 'Erro ao consultar catálogo.';
      onNotify(loadError, 'err');
    } finally {
      loading = false;
    }
  }

  async function loadCloudStreamHome(plugin: InstalledPluginItem, page: number) {
    loading = true;
    loadError = '';
    try {
      const origin = `cs3:${plugin.pluginClass}`;
      const providerName = plugin.providerNames?.[0] || plugin.name;
      const res = await invoke<any>('cs3_home', { origin, provider: providerName, page });
      items = Array.isArray(res?.items) ? res.items : [];
      catalogHasMore = Boolean(res?.hasNextPage);
    } catch (e) {
      loadError = typeof e === 'string' ? e : 'Erro ao carregar catálogo do plugin CloudStream.';
    } finally {
      loading = false;
    }
  }

  async function runSearch() {
    const prov = activeProvider;
    if (!prov) return;
    if (prov.format === 'Stremio' && prov.url) {
      const [tp, cid] = selectedCatKey.split('::');
      if (tp && cid) await fetchStremioCatalog(prov.url, tp, cid, searchQuery, 0, false);
    } else if (prov.format === 'CloudStream' && prov.plugin) {
      loading = true;
      loadError = '';
      selectedMeta = null;
      streams = [];
      try {
        const origin = `cs3:${prov.plugin.pluginClass}`;
        const providerName = prov.plugin.providerNames?.[0] || prov.plugin.name;
        const res = searchQuery.trim()
          ? await invoke<any>('cs3_search', { origin, provider: providerName, query: searchQuery.trim() })
          : await invoke<any>('cs3_home', { origin, provider: providerName, page: 1 });
        items = Array.isArray(res?.items) ? res.items : [];
      } catch (e) {
        loadError = typeof e === 'string' ? e : 'Erro pesquisando no plugin CloudStream.';
      } finally {
        loading = false;
      }
    } else if (prov.format === 'Nuvio JS' && prov.plugin) {
      await runNuvioStreams(prov.plugin);
    }
  }

  async function runNuvioStreams(plugin: InstalledPluginItem) {
    loadingStreams = true;
    loadError = '';
    streams = [];
    selectedMeta = {
      id: `tmdb:${nuvioTmdbId}`,
      type: nuvioMediaType,
      name: `TMDB ${nuvioTmdbId}${nuvioMediaType === 'tv' ? ` (T${nuvioSeason}E${nuvioEpisode})` : ''}`,
      description: `Executado via ${plugin.name} (Nuvio JS isolado)`,
      videos: [],
    };
    try {
      const out = await invoke<any>('nuvio_execute_plugin', {
        pluginId: plugin.id,
        tmdbId: nuvioTmdbId.trim(),
        mediaType: nuvioMediaType,
        season: nuvioMediaType === 'tv' ? Number(nuvioSeason) : null,
        episode: nuvioMediaType === 'tv' ? Number(nuvioEpisode) : null,
      });
      const arr = Array.isArray(out) ? out : Array.isArray(out?.streams) ? out.streams : [];
      streams = arr.map((s: any) => ({
        name: s.name || plugin.name,
        title: s.title || s.quality || s.description || 'Stream',
        url: s.url || '',
        headers: s.headers || {},
        subtitles: Array.isArray(s.subtitles) ? s.subtitles : [],
        info_hash: s.infoHash || s.info_hash || null,
      }));
    } catch (e) {
      loadError = typeof e === 'string' ? e : 'Erro executando plugin Nuvio JS.';
      onNotify(loadError, 'err');
    } finally {
      loadingStreams = false;
    }
  }

  async function openItem(it: any) {
    const prov = activeProvider;
    if (!prov) return;
    loading = true;
    loadError = '';
    selectedVideo = null;
    streams = [];
    try {
      if (prov.format === 'Stremio' && prov.url) {
        const meta = await invoke<any>('stremio_meta', {
          manifestUrl: prov.url,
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
      } else if (prov.format === 'CloudStream' && prov.plugin) {
        const origin = `cs3:${prov.plugin.pluginClass}`;
        const providerName = prov.plugin.providerNames?.[0] || prov.plugin.name;
        const det = await invoke<any>('cs3_load_details', { origin, provider: providerName, url: it.url });
        selectedMeta = {
          id: det.url,
          type: det.type || 'Anime',
          name: det.name || it.name,
          poster: det.posterUrl || it.posterUrl || '',
          description: det.plot || '',
          videos: (det.episodes || []).map((ep: any) => ({
            id: ep.data,
            title: ep.name || `Episódio ${ep.episode}`,
            season: ep.season || 1,
            episode: ep.episode || 1,
          })),
        };
      }
    } catch (e) {
      loadError = typeof e === 'string' ? e : 'Erro ao carregar detalhes.';
      onNotify(loadError, 'err');
    } finally {
      loading = false;
    }
  }

  async function loadStreamsForVideo(vid: any) {
    const prov = activeProvider;
    if (!prov || !selectedMeta) return;
    selectedVideo = vid;
    loadingStreams = true;
    streams = [];
    try {
      if (prov.format === 'Stremio' && prov.url) {
        const [res, aggSubs] = await Promise.all([
          invoke<any[]>('stremio_streams', {
            manifestUrl: prov.url,
            contentType: selectedMeta.type || 'movie',
            videoId: vid.id,
          }),
          invoke<any[]>('stremio_aggregate_subtitles', {
            contentType: selectedMeta.type || 'movie',
            videoId: vid.id,
          }).catch(() => []),
        ]);
        const list = Array.isArray(res) ? res : [];
        streams = list.map((s) => ({
          ...s,
          subtitles: [...(Array.isArray(s.subtitles) ? s.subtitles : []), ...(Array.isArray(aggSubs) ? aggSubs : [])],
        }));
      } else if (prov.format === 'CloudStream' && prov.plugin) {
        const origin = `cs3:${prov.plugin.pluginClass}`;
        const providerName = prov.plugin.providerNames?.[0] || prov.plugin.name;
        const res = await invoke<any>('cs3_extract_links', { origin, provider: providerName, data: vid.id });
        const subs = Array.isArray(res?.subtitles) ? res.subtitles : [];
        streams = (res?.links || []).map((l: any) => ({
          name: l.source || providerName,
          title: l.name || (l.quality ? `${l.quality}p` : 'Stream'),
          url: l.url,
          headers: l.referer ? { Referer: l.referer } : {},
          subtitles: subs,
        }));
      }
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao buscar fontes de reprodução.', 'err');
    } finally {
      loadingStreams = false;
    }
  }

  function isStreamDownloadable(s: any): boolean {
    return Boolean(s?.url && /^https?:\/\//i.test(s.url) && !s.is_torrent_info_hash && !s.yt_id && !s.external_url);
  }

  async function enqueueStreamDownload(s: any) {
    if (!isStreamDownloadable(s)) return;
    const prov = activeProvider;
    const workTitle = selectedMeta?.name || 'Streaming';
    const itemName = selectedVideo?.title || s.name || s.title || 'Vídeo';
    const subUrls = Array.isArray(s.subtitles) ? s.subtitles.map((t: any) => t?.url).filter(Boolean) : [];
    try {
      await downloadStore.enqueue({
        mediaType: 'streaming',
        pkgName: '',
        sourceId: prov?.id || 'streaming',
        sourceName: prov?.name || 'Streaming',
        workTitle,
        itemName,
        itemUrl: s.url,
        directUrl: s.url,
        headers: s.headers || {},
        subtitleUrls: subUrls,
      });
      onNotify(`Download iniciado: ${itemName}`);
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao iniciar download de streaming.', 'err');
    }
  }

  async function playStreamEntry(s: any) {
    const title = selectedVideo?.title
      ? `${selectedMeta?.name || ''} — ${selectedVideo.title}`
      : (selectedMeta?.name || 'Streaming');
    const subs = Array.isArray(s.subtitles)
      ? s.subtitles.map((x: any) => String(x?.url || '').trim()).filter(Boolean)
      : [];
    const reqHeaders: Record<string, string> = s.headers || {};

    if (s.url && !s.is_torrent_info_hash && !s.info_hash) {
      const httpOpts = streams
        .filter((x) => x.url && !x.is_torrent_info_hash && !x.info_hash)
        .map((x) => ({ url: x.url, quality: x.title || x.name || undefined, headers: x.headers || {} }));
      onPlayStream(s.url, title, httpOpts, subs, reqHeaders);
      return;
    }
    if (s.info_hash || s.is_torrent_info_hash) {
      const configured = debridProviders.find((d) => d.configured);
      if (configured && s.info_hash) {
        try {
          const resolved = await invoke<{ url?: string }>('debrid_resolve_magnet', {
            providerId: configured.id,
            magnet: `magnet:?xt=urn:btih:${s.info_hash}`,
            season: selectedVideo?.season ?? null,
            episode: selectedVideo?.episode ?? null,
          });
          if (resolved?.url) {
            onPlayStream(resolved.url, title, [], subs, reqHeaders);
            return;
          }
        } catch (e) {
          onNotify(typeof e === 'string' ? e : 'Falha ao resolver via Debrid.', 'err');
          return;
        }
      }
      if (torrentPolicy?.p2pEnabled && torrentPolicy?.privacyAcknowledged && s.info_hash) {
        try {
          const st = await invoke<{ localHttpUrl: string; infoHash: string }>('torrent_start_stream', {
            request: {
              infoHash: s.info_hash,
              fileIdx: s.file_idx ?? null,
              displayName: title,
              trackers: [],
            },
          });
          if (st?.localHttpUrl) {
            onPlayStream(st.localHttpUrl, title, [], subs, {}, { infoHash: st.infoHash });
            return;
          }
        } catch (e) {
          onNotify(typeof e === 'string' ? e : 'Falha iniciando reprodução P2P.', 'err');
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
    const prov = activeProvider;
    const idKey = `${targetType}:${prov?.id || 'addon'}:${selectedMeta.id}`;
    await onAddToLibrary({
      stableId: idKey,
      contentType: targetType,
      sourceId: 0,
      url: `stremio://${prov?.id || 'addon'}/${selectedMeta.type || 'movie'}/${selectedMeta.id}`,
      title: selectedMeta.name || selectedMeta.id,
      author: prov?.name || null,
      coverUrl: selectedMeta.poster || null,
      category: 'Default',
      favorite: true,
      chaptersRead: 0,
      chaptersTotal: Array.isArray(selectedMeta.videos) ? selectedMeta.videos.length : 1,
      updatedAt: new Date().toISOString(),
    });
  }
</script>

<div class="streaming-view" data-testid={animeOnly ? 'anime-addons-strip' : 'streaming-view'}>
  {#if emptyStateKind !== 'ready'}
    {#if !animeOnly}
      <div class="empty-state" style="padding:40px 16px" data-state={emptyStateKind}>
        <div class="empty-icon-ring"><Icon name="streaming" size={32} /></div>
        {#if emptyStateKind === 'filtered_out'}
          <h3>Nenhuma fonte corresponde aos filtros ativos</h3>
          <p style="max-width:480px">
            Seus addons e plugins continuam instalados. Ajuste os filtros de idioma/formato/visibilidade ou restaure os padrões.
          </p>
          <div style="display:flex;gap:8px;flex-wrap:wrap;justify-content:center">
            {#if onOpenFilter}
              <button type="button" class="btn btn-primary" onclick={onOpenFilter}>Abrir filtros</button>
            {/if}
            {#if onResetFilter}
              <button type="button" class="btn btn-tonal" onclick={onResetFilter}>Restaurar padrões</button>
            {/if}
          </div>
        {:else if emptyStateKind === 'repos_only'}
          <h3>Repositório adicionado, mas nenhum plugin instalado</h3>
          <p style="max-width:480px">
            Você já adicionou um repositório CloudStream ou Nuvio JS. Abra-o na aba <strong>Addons e Plugins</strong> e instale os plugins desejados.
          </p>
        {:else if emptyStateKind === 'all_disabled'}
          <h3>Addons instalados estão desativados</h3>
          <p style="max-width:480px">
            Reative seus addons ou plugins na loja <strong>Addons e Plugins</strong> para exibir catálogos e streams aqui.
          </p>
        {:else}
          <h3>Nenhum addon de Streaming instalado</h3>
          <p style="max-width:480px">
            Adicione manifestos Stremio, plugins Nuvio JS ou CloudStream na loja independente <strong>Addons e Plugins</strong>.
          </p>
        {/if}
        <button type="button" class="btn btn-primary" onclick={onOpenAddonsStore}>
          <Icon name="addon" size={16} />
          <span>Abrir Addons e Plugins</span>
        </button>
      </div>
    {/if}
  {:else}
    <div class="surface-card" style="padding:12px 14px;display:flex;flex-direction:column;gap:10px">
      <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
        <span style="font-weight:700;font-size:0.88rem">Fontes de Streaming</span>
        {#each activeProviders as prov (prov.id)}
          <button
            type="button"
            class="chip"
            class:active={selectedProviderId === prov.id}
            onclick={() => selectProvider(prov.id)}
          >
            {prov.name} <span style="opacity:0.65;font-size:0.7rem">({prov.format})</span>
          </button>
        {/each}
        <button type="button" class="btn btn-ghost btn-sm" style="margin-inline-start:auto" onclick={onOpenAddonsStore}>
          Gerenciar addons
        </button>
      </div>

      {#if activeProvider?.format === 'Stremio' && catalogs.length > 0}
        <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
          <NoxSelect
            value={selectedCatKey}
            options={catalogOptions}
            ariaLabel="Catálogo Stremio"
            minWidth="190px"
            onchange={(v) => {
              selectedCatKey = v;
              const [tp, cid] = String(v).split('::');
              if (activeProvider?.url && tp && cid) void fetchStremioCatalog(activeProvider.url, tp, cid, searchQuery, 0, false);
            }}
          />
          <input
            type="text"
            class="nox-input"
            style="flex:1;min-width:180px"
            placeholder="Buscar no catálogo..."
            bind:value={searchQuery}
            onkeydown={(e) => e.key === 'Enter' && runSearch()}
          />
          <button type="button" class="btn btn-tonal btn-sm" disabled={loading} onclick={runSearch}>Buscar</button>
        </div>
      {:else if activeProvider?.format === 'CloudStream'}
        <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
          <input
            type="text"
            class="nox-input"
            style="flex:1;min-width:180px"
            placeholder="Buscar no plugin CloudStream..."
            bind:value={searchQuery}
            onkeydown={(e) => e.key === 'Enter' && runSearch()}
          />
          <button type="button" class="btn btn-tonal btn-sm" disabled={loading} onclick={runSearch}>Buscar</button>
        </div>
      {:else if activeProvider?.format === 'Nuvio JS'}
        <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
          <input type="text" class="nox-input" style="width:120px" placeholder="TMDB ID" bind:value={nuvioTmdbId} />
          <NoxSelect
            value={nuvioMediaType}
            options={[{ value: 'movie', label: 'Filme' }, { value: 'tv', label: 'Série/Anime' }]}
            minWidth="120px"
            onchange={(v) => (nuvioMediaType = v)}
          />
          {#if nuvioMediaType === 'tv'}
            <input type="number" min="1" class="nox-input" style="width:74px" bind:value={nuvioSeason} aria-label="Temporada" />
            <input type="number" min="1" class="nox-input" style="width:74px" bind:value={nuvioEpisode} aria-label="Episódio" />
          {/if}
          <button type="button" class="btn btn-primary btn-sm" disabled={loadingStreams} onclick={runSearch}>
            {loadingStreams ? 'Extraindo...' : 'Buscar streams'}
          </button>
        </div>
      {/if}
    </div>

    {#if loadError}
      <div class="surface-card" style="padding:14px 16px;border-color:rgba(239,68,68,0.45);display:flex;justify-content:space-between;align-items:center;gap:12px">
        <div style="font-size:0.86rem;color:#fca5a5">{loadError}</div>
        <button type="button" class="btn btn-tonal btn-sm" onclick={runSearch}>Tentar novamente</button>
      </div>
    {/if}

    {#if loading}
      <div style="padding:24px;text-align:center;color:var(--text-dim);font-size:0.88rem">Carregando catálogo...</div>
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
          <div style="font-size:0.84rem;color:var(--text-dim)">Buscando streams...</div>
        {:else if streams.length === 0}
          <div style="font-size:0.84rem;color:var(--text-dim)">Nenhum stream retornado para este título.</div>
        {:else}
          <div style="display:flex;flex-direction:column;gap:6px">
            {#each streams as s, i (i)}
              {@const downloadable = isStreamDownloadable(s)}
              {@const dlItem = downloadable ? downloadStore.getForItem('streaming', activeProvider?.id || 'streaming', selectedMeta?.name || 'Streaming', selectedVideo?.title || s.name || s.title || 'Vídeo', s.url) : null}
              <div class="surface-card" style="padding:10px 12px;display:flex;justify-content:space-between;align-items:center;gap:10px">
                <button
                  type="button"
                  style="all:unset;min-width:0;flex:1;cursor:pointer;display:flex;flex-direction:column;gap:2px"
                  onclick={() => playStreamEntry(s)}
                >
                  <div style="font-weight:650;font-size:0.88rem">{s.name || 'Fonte'}</div>
                  {#if s.title}
                    <div style="font-size:0.78rem;color:var(--text-muted);white-space:pre-wrap;word-break:break-word">{s.title}</div>
                  {/if}
                  {#if s.filename || s.video_size || s.info_hash || s.subtitles?.length}
                    <div style="font-size:0.72rem;color:var(--text-dim);margin-top:2px">
                      {[
                        s.filename || null,
                        s.video_size ? `${(s.video_size / (1024 * 1024 * 1024)).toFixed(2)} GB` : null,
                        s.subtitles?.length ? `${s.subtitles.length} legenda(s)` : null,
                        s.info_hash ? 'Magnet/P2P' : null,
                      ].filter(Boolean).join(' · ')}
                    </div>
                  {/if}
                </button>
                {#if downloadable}
                  <ChapterDownloadButton
                    state={dlItem}
                    label="Baixar stream"
                    onStart={() => void enqueueStreamDownload(s)}
                    onPause={() => dlItem && void downloadStore.pause(dlItem.id)}
                    onResume={() => dlItem && void downloadStore.resume(dlItem.id)}
                    onCancel={() => dlItem && void downloadStore.cancel(dlItem.id)}
                    onRetry={() => dlItem && void downloadStore.retry(dlItem.id)}
                  />
                {/if}
                <button type="button" class="icon-btn" aria-label="Reproduzir" onclick={() => playStreamEntry(s)}>
                  <Icon name="play" size={18} />
                </button>
              </div>
            {/each}
          </div>
        {/if}
      </div>
    {:else if items.length > 0}
      <div class="ext-grid" style="grid-template-columns:repeat(auto-fill,minmax(160px,1fr))">
        {#each items as it (it.id || it.url)}
          <button
            type="button"
            class="surface-card"
            style="padding:8px;display:flex;flex-direction:column;gap:6px;text-align:start;cursor:pointer"
            onclick={() => openItem(it)}
          >
            {#if it.poster || it.posterUrl}
              <img src={it.poster || it.posterUrl} alt={it.name} loading="lazy" style="width:100%;aspect-ratio:2/3;object-fit:cover;border-radius:8px" />
            {:else}
              <div style="width:100%;aspect-ratio:2/3;border-radius:8px;background:rgba(139,92,246,0.1);display:flex;align-items:center;justify-content:center">
                <Icon name="streaming" size={26} />
              </div>
            {/if}
            <div style="font-size:0.82rem;font-weight:600;line-height:1.25">{it.name}</div>
          </button>
        {/each}
      </div>
      {#if catalogHasMore && activeProvider?.format === 'Stremio' && activeProvider.url}
        <div style="text-align:center;margin-top:8px">
          <button type="button" class="btn btn-tonal btn-sm" onclick={() => {
            const [tp, cid] = selectedCatKey.split('::');
            if (activeProvider?.url && tp && cid) void fetchStremioCatalog(activeProvider.url, tp, cid, searchQuery, catalogSkip + 20, true);
          }}>
            Carregar mais
          </button>
        </div>
      {/if}
    {:else if !loadError}
      <div class="empty-state" style="padding:28px 16px">
        <h3>Nenhum resultado</h3>
        <p>Tente outro termo de pesquisa ou selecione outro catálogo.</p>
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
