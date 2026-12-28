<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { onMount } from 'svelte';
  import Icon from './Icon.svelte';
  import NoxSelect from './ui/NoxSelect.svelte';
  import type { ExternalRepo } from '../lib/types';

  interface RepoPluginItem {
    id: string;
    repoId: string;
    format: string;
    internalName: string;
    name: string;
    version: string;
    url: string;
    iconUrl: string;
    description: string;
    language: string;
    tvTypes: string[];
    authors: string[];
    fileHash: string;
    fileSize: number;
    status: number;
    isNsfw: boolean;
    sourceId: number;
  }

  interface InstalledPluginItem {
    id: string;
    repoId: string;
    format: string;
    internalName: string;
    name: string;
    version: string;
    sourceUrl: string;
    localPath: string;
    pluginClass: string;
    providerNames: string[];
    sha256: string;
    language: string;
    iconUrl: string;
    description: string;
    enabled: boolean;
    sourceId: number;
    installedAt: string;
  }

  let {
    externalRepos,
    onRefreshRepos,
    onExploreAddon,
    onNotify,
  }: {
    externalRepos: ExternalRepo[];
    onRefreshRepos: () => Promise<void>;
    onExploreAddon: (repo: ExternalRepo) => void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  } = $props();

  let storeTab = $state<'installed' | 'available' | 'repos' | 'updates'>('repos');
  let urlInput = $state('');
  let formatHint = $state<'' | 'stremio' | 'nuvio_js' | 'cloudstream'>('');
  let filterFormat = $state<'all' | 'Stremio' | 'Nuvio JS' | 'CloudStream'>('all');
  let searchQuery = $state('');
  let busy = $state(false);
  let installingId = $state('');
  let openRepo = $state<ExternalRepo | null>(null);
  let repoPlugins = $state<RepoPluginItem[]>([]);
  let allCachedPlugins = $state<RepoPluginItem[]>([]);
  let installedPlugins = $state<InstalledPluginItem[]>([]);
  let updatesList = $state<Array<{ id: string; repoId: string; name: string; format: string; installedVersion: string; availableVersion: string }>>([]);
  let loadingPlugins = $state(false);
  let checkingUpdates = $state(false);
  let updatingAll = $state(false);
  let cancelUpdateAll = false;
  let updateProgress = $state<{ phase: string; done: number; total: number; updated: number; failed: number } | null>(null);
  let inspectPath = $state('');
  let inspectResult = $state<any | null>(null);
  let manifestPreview = $state<any | null>(null);
  let torrentPolicy = $state<{ p2pEnabled?: boolean; enabled?: boolean; privacyAcknowledged?: boolean } | null>(null);

  const formatOptions = [
    { value: '', label: 'Detectar formato' },
    { value: 'stremio', label: 'Stremio HTTP' },
    { value: 'nuvio_js', label: 'Nuvio JS' },
    { value: 'cloudstream', label: 'CloudStream' },
  ];

  const pluralize = (n: number, singular: string, plural: string) => `${n} ${n === 1 ? singular : plural}`;

  function matchesFilters(name: string, format: string, desc = ''): boolean {
    if (filterFormat !== 'all' && format !== filterFormat) return false;
    const q = searchQuery.trim().toLowerCase();
    if (!q) return true;
    return name.toLowerCase().includes(q) || desc.toLowerCase().includes(q) || format.toLowerCase().includes(q);
  }

  const filteredRepos = $derived(externalRepos.filter((r) => matchesFilters(r.name, r.format, r.url)));
  const stremioInstalled = $derived(externalRepos.filter((r) => r.format === 'Stremio' && matchesFilters(r.name, r.format, r.url)));
  const filteredInstalledPlugins = $derived(installedPlugins.filter((p) => matchesFilters(p.name, p.format, p.description)));
  const filteredAvailablePlugins = $derived(
    (openRepo ? repoPlugins : allCachedPlugins).filter((p) => matchesFilters(p.name, p.format, p.description))
  );

  function isPluginInstalled(id: string): boolean {
    return installedPlugins.some((p) => p.id === id);
  }

  async function refreshAll() {
    await onRefreshRepos().catch(() => {});
    const [inst, cached, upds] = await Promise.all([
      invoke<InstalledPluginItem[]>('list_installed_external_plugins').catch(() => []),
      invoke<RepoPluginItem[]>('list_external_repo_plugins', { repoId: null, refresh: false }).catch(() => []),
      invoke<any[]>('check_external_plugin_updates').catch(() => []),
    ]);
    installedPlugins = Array.isArray(inst) ? inst : [];
    allCachedPlugins = Array.isArray(cached) ? cached : [];
    updatesList = Array.isArray(upds) ? upds : [];
    if (openRepo) {
      repoPlugins = allCachedPlugins.filter((p) => p.repoId === openRepo!.id);
    }
  }

  onMount(() => {
    void refreshAll();
    invoke<{ p2pEnabled?: boolean; enabled?: boolean; privacyAcknowledged?: boolean }>('torrent_get_policy')
      .then((p) => (torrentPolicy = p))
      .catch(() => {});
  });

  async function addAddon() {
    const trimmed = urlInput.trim();
    if (!trimmed) return;
    busy = true;
    try {
      const added = await invoke<ExternalRepo>('add_external_repo', {
        url: trimmed,
        forcedFormat: formatHint || null,
      });
      urlInput = '';
      await refreshAll();
      if (added.format === 'CloudStream' || added.format === 'Nuvio JS') {
        openRepo = added;
        storeTab = 'repos';
        await loadRepoDrilldown(added, false);
        onNotify(`Repositório adicionado: ${added.name} (${pluralize(added.itemCount, 'plugin', 'plugins')}).`);
      } else {
        storeTab = 'installed';
        onNotify(`Addon adicionado: ${added.name} (${added.format}).`);
      }
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Manifesto inválido ou recusado pela política de segurança.', 'err');
    } finally {
      busy = false;
    }
  }

  async function loadRepoDrilldown(repo: ExternalRepo, forceRefresh: boolean) {
    openRepo = repo;
    loadingPlugins = true;
    try {
      const list = await invoke<RepoPluginItem[]>('list_external_repo_plugins', {
        repoId: repo.id,
        refresh: forceRefresh,
      });
      repoPlugins = Array.isArray(list) ? list : [];
      if (forceRefresh) await refreshAll();
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Falha ao carregar lista de plugins do repositório.', 'err');
    } finally {
      loadingPlugins = false;
    }
  }

  async function checkUpdatesOnly() {
    if (checkingUpdates || updatingAll) return;
    checkingUpdates = true;
    try {
      const enabledRepos = externalRepos.filter((r) => r.enabled);
      let stremioRefreshed = 0;
      let repoRefreshed = 0;
      for (const r of enabledRepos) {
        try {
          if (r.format === 'Stremio') {
            await invoke('add_external_repo', { url: r.url, forcedFormat: 'stremio' });
            stremioRefreshed++;
          } else {
            await invoke('list_external_repo_plugins', { repoId: r.id, refresh: true });
            repoRefreshed++;
          }
        } catch {
          // Keep checking remaining repos/addons.
        }
      }
      await refreshAll();
      onNotify(
        `Verificação concluída: ${pluralize(stremioRefreshed, 'manifesto Stremio', 'manifestos Stremio')}, ` +
        `${pluralize(repoRefreshed, 'repositório', 'repositórios')}, ${pluralize(updatesList.length, 'atualização pendente', 'atualizações pendentes')}.`
      );
    } finally {
      checkingUpdates = false;
    }
  }

  async function updateAllStreaming() {
    if (updatingAll) return;
    updatingAll = true;
    cancelUpdateAll = false;
    try {
      const enabledRepos = externalRepos.filter((r) => r.enabled);
      const repoTotal = enabledRepos.length;
      let stremioUpdated = 0;
      let stremioFailed = 0;
      for (let i = 0; i < enabledRepos.length; i++) {
        if (cancelUpdateAll) break;
        const r = enabledRepos[i];
        updateProgress = {
          phase: r.format === 'Stremio' ? `Atualizando manifesto ${r.name}...` : `Atualizando índice ${r.name}...`,
          done: i,
          total: repoTotal,
          updated: stremioUpdated,
          failed: stremioFailed,
        };
        try {
          if (r.format === 'Stremio') {
            await invoke('add_external_repo', { url: r.url, forcedFormat: 'stremio' });
            stremioUpdated++;
          } else {
            await invoke('list_external_repo_plugins', { repoId: r.id, refresh: true });
          }
        } catch {
          if (r.format === 'Stremio') stremioFailed++;
        }
      }
      await refreshAll();
      const pending = [...updatesList];
      let pluginUpdated = 0;
      let pluginFailed = 0;
      const failedNames: string[] = [];
      for (let i = 0; i < pending.length; i++) {
        if (cancelUpdateAll) break;
        const u = pending[i];
        updateProgress = {
          phase: `Atualizando ${u.name} (v${u.installedVersion} → v${u.availableVersion})...`,
          done: i,
          total: pending.length,
          updated: pluginUpdated,
          failed: pluginFailed,
        };
        try {
          await invoke('install_external_plugin', { repoId: u.repoId, pluginId: u.id });
          pluginUpdated++;
        } catch {
          pluginFailed++;
          failedNames.push(u.name);
        }
      }
      await refreshAll();
      if (cancelUpdateAll) {
        onNotify(`Atualização cancelada: ${pluginUpdated} plugin(s) e ${stremioUpdated} manifesto(s) Stremio atualizados.`);
      } else {
        const failPart = failedNames.length > 0 ? ` Falhas: ${failedNames.join(', ')}.` : '';
        onNotify(
          `Concluído: ${pluginUpdated}/${pending.length} plugin(s) atualizado(s), ` +
          `${stremioUpdated} manifesto(s) Stremio atualizado(s), ${pluginFailed + stremioFailed} falha(s).${failPart}`,
          pluginFailed + stremioFailed > 0 ? 'err' : 'ok'
        );
      }
    } finally {
      updatingAll = false;
      updateProgress = null;
      cancelUpdateAll = false;
    }
  }

  async function installPlugin(p: RepoPluginItem) {
    installingId = p.id;
    try {
      const res = await invoke<InstalledPluginItem>('install_external_plugin', {
        repoId: p.repoId,
        pluginId: p.id,
      });
      await refreshAll();
      onNotify(`Plugin instalado: ${res.name} (v${res.version}).`);
    } catch (e) {
      onNotify(typeof e === 'string' ? e : `Falha instalando ${p.name}.`, 'err');
    } finally {
      installingId = '';
    }
  }

  async function togglePlugin(p: InstalledPluginItem) {
    try {
      await invoke('toggle_external_plugin', { id: p.id, enabled: !p.enabled });
      await refreshAll();
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Falha ao alternar plugin.', 'err');
    }
  }

  async function uninstallPlugin(id: string, label: string) {
    try {
      await invoke('uninstall_external_plugin', { id });
      await refreshAll();
      onNotify(`Plugin removido: ${label}.`);
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Falha ao remover plugin.', 'err');
    }
  }

  async function toggleAddon(repo: ExternalRepo) {
    try {
      await invoke('toggle_external_repo', { id: repo.id, enabled: !repo.enabled });
      await refreshAll();
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Falha ao alternar addon.', 'err');
    }
  }

  async function removeAddon(repo: ExternalRepo) {
    try {
      await invoke('remove_external_repo', { id: repo.id });
      if (openRepo?.id === repo.id) { openRepo = null; repoPlugins = []; }
      await refreshAll();
      onNotify(`Removido: ${repo.name}.`);
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Falha ao remover.', 'err');
    }
  }

  async function inspectManifest(repo: ExternalRepo) {
    if (repo.format !== 'Stremio') return;
    busy = true;
    try {
      manifestPreview = await invoke<any>('stremio_manifest', { manifestUrl: repo.url });
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao ler manifesto Stremio.', 'err');
    } finally {
      busy = false;
    }
  }

  async function inspectCs3Local() {
    const p = inspectPath.trim();
    if (!p) return;
    busy = true;
    inspectResult = null;
    try {
      inspectResult = await invoke<any>('inspect_cs3_file', { path: p });
      onNotify('Arquivo .cs3 validado localmente.');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Plugin .cs3 inválido ou bloqueado.', 'err');
    } finally {
      busy = false;
    }
  }
</script>

<div class="addons-store" data-testid="addons-plugins-store">
  <div class="surface-card" style="padding:16px;display:flex;flex-direction:column;gap:12px">
    <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:12px;flex-wrap:wrap">
      <div>
        <h3 style="margin:0;font-size:1rem;font-weight:700">Addons e Plugins</h3>
        <p style="margin:4px 0 0;font-size:0.82rem;color:var(--text-dim);max-width:680px;line-height:1.45">
          Loja dedicada para <strong>Stremio</strong>, <strong>Nuvio JS</strong> e <strong>CloudStream (.cs3)</strong>.
          Nenhum addon externo vem pré-instalado.
        </p>
      </div>
      <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap">
        <button type="button" class="btn btn-tonal btn-sm" disabled={checkingUpdates || updatingAll || externalRepos.length === 0} onclick={checkUpdatesOnly} data-testid="streaming-check-updates-btn">
          <Icon name="refresh" size={14} />
          <span>{checkingUpdates ? 'Verificando...' : 'Verificar atualizações'}</span>
        </button>
        <span class="chip" style="pointer-events:none;font-size:0.74rem">
          <Icon name="shield" size={13} />
          <span>P2P: {(torrentPolicy?.p2pEnabled ?? torrentPolicy?.enabled) ? 'Ativo (opt-in)' : 'Desativado por padrão'}</span>
        </span>
      </div>
    </div>

    <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
      <input
        type="text"
        class="nox-input"
        style="flex:1;min-width:240px"
        placeholder="https://.../manifest.json, stremio://... ou URL de repositório"
        bind:value={urlInput}
        onkeydown={(e) => e.key === 'Enter' && addAddon()}
      />
      <NoxSelect
        value={formatHint}
        options={formatOptions}
        ariaLabel="Formato do addon"
        minWidth="168px"
        onchange={(v) => (formatHint = v)}
      />
      <button type="button" class="btn btn-primary" disabled={busy || !urlInput.trim()} onclick={addAddon}>
        <Icon name="plus" size={15} />
        <span>{busy ? 'Validando...' : 'Adicionar'}</span>
      </button>
    </div>

    <div style="display:flex;justify-content:space-between;gap:10px;flex-wrap:wrap;align-items:center">
      <div style="display:flex;gap:6px;flex-wrap:wrap">
        <button type="button" class="chip" class:active={storeTab === 'installed'} onclick={() => { openRepo = null; storeTab = 'installed'; }}>
          Instalados ({stremioInstalled.length + installedPlugins.length})
        </button>
        <button type="button" class="chip" class:active={storeTab === 'available'} onclick={() => { openRepo = null; storeTab = 'available'; }}>
          Disponíveis ({allCachedPlugins.length})
        </button>
        <button type="button" class="chip" class:active={storeTab === 'repos'} onclick={() => { openRepo = null; storeTab = 'repos'; }}>
          Repositórios ({externalRepos.length})
        </button>
        <button type="button" class="chip" class:active={storeTab === 'updates'} onclick={() => { openRepo = null; storeTab = 'updates'; }}>
          Atualizações ({updatesList.length})
        </button>
      </div>
      <div style="display:flex;gap:6px;flex-wrap:wrap;align-items:center">
        <input
          type="text"
          class="nox-input"
          style="width:180px;height:32px;font-size:0.82rem"
          placeholder="Buscar addon/plugin..."
          bind:value={searchQuery}
        />
        {#each [['all', 'Todos'], ['Stremio', 'Stremio'], ['Nuvio JS', 'Nuvio JS'], ['CloudStream', 'CloudStream']] as [val, label]}
          <button type="button" class="chip" class:active={filterFormat === val} onclick={() => (filterFormat = val as any)}>{label}</button>
        {/each}
      </div>
    </div>
  </div>

  {#if openRepo && storeTab === 'repos'}
    <div class="surface-card" style="padding:14px 16px;display:flex;flex-direction:column;gap:12px" data-testid="repo-drilldown">
      <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
        <div style="display:flex;align-items:center;gap:10px;min-width:0">
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => { openRepo = null; repoPlugins = []; }}>
            <Icon name="back" size={16} /> <span>Voltar</span>
          </button>
          <div style="min-width:0">
            <div style="font-weight:700;font-size:0.98rem">{openRepo.name}</div>
            <div class="repo-url-ellipsis" title={openRepo.url}>{openRepo.url}</div>
          </div>
        </div>
        <button type="button" class="btn btn-tonal btn-sm" disabled={loadingPlugins} onclick={() => loadRepoDrilldown(openRepo!, true)}>
          <Icon name="refresh" size={14} /> <span>{loadingPlugins ? 'Atualizando...' : 'Atualizar lista'}</span>
        </button>
      </div>
      {#if loadingPlugins}
        <div style="padding:20px;text-align:center;color:var(--text-dim);font-size:0.86rem">Carregando plugins do repositório...</div>
      {:else if filteredAvailablePlugins.length === 0}
        <div style="padding:20px;text-align:center;color:var(--text-dim);font-size:0.86rem">Nenhum plugin encontrado neste repositório.</div>
      {:else}
        <div class="ext-grid">
          {#each filteredAvailablePlugins as p (p.id)}
            {@const inst = isPluginInstalled(p.id)}
            <div class="surface-card" style="padding:12px 14px;display:flex;flex-direction:column;gap:8px">
              <div style="display:flex;gap:10px;align-items:flex-start">
                {#if p.iconUrl}
                  <img src={p.iconUrl} alt="" style="width:36px;height:36px;border-radius:10px;object-fit:cover;flex-shrink:0;background:rgba(255,255,255,0.06)" loading="lazy" />
                {:else}
                  <div style="width:36px;height:36px;border-radius:10px;display:flex;align-items:center;justify-content:center;background:rgba(139,92,246,0.18);font-weight:700;flex-shrink:0">{(p.name || '?').slice(0, 1).toUpperCase()}</div>
                {/if}
                <div style="min-width:0;flex:1">
                  <div style="font-weight:700;font-size:0.92rem">{p.name}</div>
                  <div style="font-size:0.75rem;color:var(--text-dim)">{p.format} • {p.language} • v{p.version}</div>
                  {#if p.description}
                    <div style="font-size:0.78rem;color:var(--text-muted);margin-top:3px;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden">{p.description}</div>
                  {/if}
                </div>
              </div>
              <div style="display:flex;justify-content:flex-end;gap:6px">
                {#if inst}
                  <button type="button" class="btn btn-danger btn-sm" onclick={() => uninstallPlugin(p.id, p.name)}>Desinstalar</button>
                {:else}
                  <button type="button" class="btn btn-primary btn-sm" disabled={installingId === p.id} onclick={() => installPlugin(p)}>
                    {installingId === p.id ? 'Instalando...' : 'Instalar'}
                  </button>
                {/if}
              </div>
            </div>
          {/each}
        </div>
      {/if}
    </div>

  {:else if storeTab === 'installed'}
    {#if stremioInstalled.length === 0 && filteredInstalledPlugins.length === 0}
      <div class="empty-state" style="padding:28px 16px">
        <div class="empty-icon-ring"><Icon name="addon" size={28} /></div>
        <h3>Nenhum addon ou plugin instalado</h3>
        <p style="max-width:460px">Adicione um manifesto Stremio ou abra um repositório em <strong>Repositórios</strong> para instalar plugins.</p>
      </div>
    {:else}
      <div class="ext-grid">
        {#each stremioInstalled as repo (repo.id)}
          <div class="surface-card" style="padding:14px;display:flex;flex-direction:column;gap:10px">
            <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:10px">
              <div style="min-width:0;flex:1">
                <div style="font-weight:700;font-size:0.95rem">{repo.name}</div>
                <div style="font-size:0.76rem;color:var(--text-dim);margin-top:2px">
                  {repo.format} • {pluralize(repo.itemCount, 'catálogo', 'catálogos')}
                </div>
                <div class="repo-url-ellipsis" title={repo.url}>{repo.url}</div>
              </div>
              <button type="button" class="nox-switch" class:on={repo.enabled} aria-label="Ativar ou desativar {repo.name}" onclick={() => toggleAddon(repo)}></button>
            </div>
            <div style="display:flex;gap:6px;flex-wrap:wrap;justify-content:flex-end">
              <button type="button" class="btn btn-tonal btn-sm" onclick={() => inspectManifest(repo)}>Manifesto</button>
              {#if repo.enabled}
                <button type="button" class="btn btn-tonal btn-sm" onclick={() => onExploreAddon(repo)}>Explorar</button>
              {/if}
              <button type="button" class="btn btn-danger btn-sm" onclick={() => removeAddon(repo)}>Remover</button>
            </div>
          </div>
        {/each}
        {#each filteredInstalledPlugins as p (p.id)}
          <div class="surface-card" style="padding:14px;display:flex;flex-direction:column;gap:10px">
            <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:10px">
              <div style="min-width:0;flex:1">
                <div style="font-weight:700;font-size:0.95rem">{p.name}</div>
                <div style="font-size:0.76rem;color:var(--text-dim);margin-top:2px">{p.format} • {p.language} • v{p.version}</div>
                {#if p.description}
                  <div style="font-size:0.76rem;color:var(--text-muted);margin-top:3px">{p.description}</div>
                {/if}
              </div>
              <button type="button" class="nox-switch" class:on={p.enabled} aria-label="Ativar ou desativar {p.name}" onclick={() => togglePlugin(p)}></button>
            </div>
            <div style="display:flex;gap:6px;justify-content:flex-end">
              <button type="button" class="btn btn-danger btn-sm" onclick={() => uninstallPlugin(p.id, p.name)}>Desinstalar</button>
            </div>
          </div>
        {/each}
      </div>
    {/if}

  {:else if storeTab === 'available'}
    {#if filteredAvailablePlugins.length === 0}
      <div class="empty-state" style="padding:28px 16px">
        <div class="empty-icon-ring"><Icon name="search" size={28} /></div>
        <h3>Nenhum plugin disponível</h3>
        <p style="max-width:460px">Adicione um repositório CloudStream ou Nuvio JS acima para listar plugins disponíveis.</p>
      </div>
    {:else}
      <div class="ext-grid">
        {#each filteredAvailablePlugins as p (p.id)}
          {@const inst = isPluginInstalled(p.id)}
          <div class="surface-card" style="padding:12px 14px;display:flex;flex-direction:column;gap:8px">
            <div style="font-weight:700;font-size:0.92rem">{p.name}</div>
            <div style="font-size:0.75rem;color:var(--text-dim)">{p.format} • {p.language} • v{p.version}</div>
            {#if p.description}
              <div style="font-size:0.78rem;color:var(--text-muted)">{p.description}</div>
            {/if}
            <div style="display:flex;justify-content:flex-end">
              {#if inst}
                <button type="button" class="btn btn-danger btn-sm" onclick={() => uninstallPlugin(p.id, p.name)}>Desinstalar</button>
              {:else}
                <button type="button" class="btn btn-primary btn-sm" disabled={installingId === p.id} onclick={() => installPlugin(p)}>
                  {installingId === p.id ? 'Instalando...' : 'Instalar'}
                </button>
              {/if}
            </div>
          </div>
        {/each}
      </div>
    {/if}

  {:else if storeTab === 'repos'}
    {#if filteredRepos.length === 0}
      <div class="empty-state" style="padding:28px 16px">
        <div class="empty-icon-ring"><Icon name="addon" size={28} /></div>
        <h3>Nenhum repositório adicionado</h3>
        <p style="max-width:460px">Cole acima a URL HTTPS de um manifesto Stremio, repositório Nuvio JS ou CloudStream de sua confiança.</p>
      </div>
    {:else}
      <div class="ext-grid">
        {#each filteredRepos as repo (repo.id)}
          <div class="surface-card" style="padding:14px;display:flex;flex-direction:column;gap:10px">
            <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:10px">
              <div style="min-width:0;flex:1">
                <div style="font-weight:700;font-size:0.95rem">{repo.name}</div>
                <div style="font-size:0.76rem;color:var(--text-dim);margin-top:2px">
                  {repo.format} • {repo.format === 'Stremio' ? pluralize(repo.itemCount, 'catálogo', 'catálogos') : pluralize(repo.itemCount, 'plugin', 'plugins')}
                </div>
                <div class="repo-url-ellipsis" title={repo.url}>{repo.url}</div>
              </div>
              <button type="button" class="nox-switch" class:on={repo.enabled} aria-label="Ativar ou desativar {repo.name}" onclick={() => toggleAddon(repo)}></button>
            </div>
            <div style="display:flex;gap:6px;flex-wrap:wrap;justify-content:flex-end">
              {#if repo.format === 'CloudStream' || repo.format === 'Nuvio JS'}
                <button type="button" class="btn btn-primary btn-sm" onclick={() => loadRepoDrilldown(repo, false)}>Abrir repositório</button>
              {:else if repo.format === 'Stremio'}
                <button type="button" class="btn btn-tonal btn-sm" onclick={() => inspectManifest(repo)}>Manifesto</button>
                {#if repo.enabled}
                  <button type="button" class="btn btn-tonal btn-sm" onclick={() => onExploreAddon(repo)}>Explorar</button>
                {/if}
              {/if}
              <button type="button" class="btn btn-danger btn-sm" onclick={() => removeAddon(repo)}>Remover</button>
            </div>
          </div>
        {/each}
      </div>
    {/if}

  {:else if storeTab === 'updates'}
    <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap;margin-bottom:8px">
      <div style="font-size:0.84rem;color:var(--text-dim)">
        {#if updateProgress}
          {updateProgress.phase} ({updateProgress.done}/{updateProgress.total} • {updateProgress.updated} ok, {updateProgress.failed} falha)
        {:else}
          {pluralize(updatesList.length, 'plugin com atualização disponível', 'plugins com atualização disponível')}
        {/if}
      </div>
      <div style="display:flex;gap:8px;align-items:center">
        {#if updatingAll}
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => (cancelUpdateAll = true)} data-testid="streaming-cancel-update-all-btn">
            Cancelar
          </button>
        {:else}
          <button type="button" class="btn btn-primary btn-sm" disabled={checkingUpdates || (updatesList.length === 0 && externalRepos.length === 0)} onclick={updateAllStreaming} data-testid="streaming-update-all-btn">
            <Icon name="refresh" size={14} />
            <span>Atualizar tudo{updatesList.length > 0 ? ` (${updatesList.length})` : ''}</span>
          </button>
        {/if}
      </div>
    </div>
    {#if updatesList.length === 0}
      <div class="empty-state" style="padding:28px 16px">
        <h3>Tudo atualizado</h3>
        <p>Todos os plugins instalados estão na versão mais recente dos repositórios.</p>
      </div>
    {:else}
      <div class="ext-grid">
        {#each updatesList as u (u.id)}
          <div class="surface-card" style="padding:14px;display:flex;justify-content:space-between;align-items:center;gap:10px">
            <div>
              <div style="font-weight:700">{u.name}</div>
              <div style="font-size:0.78rem;color:var(--text-dim)">{u.format} • v{u.installedVersion} → v{u.availableVersion}</div>
            </div>
            <button type="button" class="btn btn-primary btn-sm" disabled={updatingAll || installingId === u.id} onclick={() => {
              const found = allCachedPlugins.find((x) => x.id === u.id);
              if (found) void installPlugin(found);
            }}>Atualizar</button>
          </div>
        {/each}
      </div>
    {/if}
  {/if}

  <!-- Collapsible Advanced / Developer section (closed by default, R9 §6) -->
  <details class="surface-card" style="padding:12px 16px">
    <summary style="cursor:pointer;font-weight:650;font-size:0.86rem;color:var(--text-dim)">
      Avançado / Desenvolvedor — Inspecionar plugin local CloudStream (.cs3)
    </summary>
    <div style="display:flex;flex-direction:column;gap:8px;margin-top:10px">
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <input
          type="text"
          class="nox-input"
          style="flex:1;min-width:220px"
          placeholder="/caminho/para/plugin.cs3"
          bind:value={inspectPath}
        />
        <button type="button" class="btn btn-tonal btn-sm" disabled={busy || !inspectPath.trim()} onclick={inspectCs3Local}>
          Validar .cs3
        </button>
      </div>
      {#if inspectResult}
        <div style="font-size:0.78rem;color:var(--text-muted);line-height:1.45">
          Classe: <code>{inspectResult.plugin_class_name || inspectResult.pluginClassName || '—'}</code> •
          Versão: {inspectResult.version ?? '—'} •
          Libs nativas (.so): {(inspectResult.has_native_libs || inspectResult.hasNativeLibs) ? 'Sim (BLOQUEADO)' : 'Não'}
        </div>
      {/if}
    </div>
  </details>

  {#if manifestPreview}
    <div class="modal-backdrop" role="dialog" aria-modal="true" tabindex="-1" onclick={(e) => { if (e.target === e.currentTarget) manifestPreview = null; }}>
      <div class="modal-card" style="max-width:560px;max-height:80vh;overflow-y:auto;gap:10px">
        <div class="modal-head">
          <h2 style="margin:0;font-size:1.05rem">{manifestPreview.name}</h2>
          <button type="button" class="icon-btn" onclick={() => (manifestPreview = null)}><Icon name="close" size={18} /></button>
        </div>
        <div style="font-size:0.8rem;color:var(--text-dim)">ID: {manifestPreview.id} • Versão: {manifestPreview.version}</div>
        {#if manifestPreview.description}
          <p style="margin:0;font-size:0.85rem;color:var(--text-muted)">{manifestPreview.description}</p>
        {/if}
        <div style="font-size:0.8rem"><strong>Tipos:</strong> {(manifestPreview.types || []).join(', ') || '—'}</div>
        <div style="font-size:0.8rem">
          <strong>Catálogos ({(manifestPreview.catalogs || []).length}):</strong>
          <ul style="margin:6px 0 0;padding-left:18px">
            {#each manifestPreview.catalogs || [] as cat}
              <li>{cat.name || cat.id} ({cat.type}){cat.supports_search ? ' • busca' : ''}</li>
            {/each}
          </ul>
        </div>
      </div>
    </div>
  {/if}
</div>

<style>
  .addons-store {
    display: flex;
    flex-direction: column;
    gap: 10px;
    max-width: 1120px;
    margin: 0 auto;
    width: 100%;
    padding-bottom: 8px;
  }
  .repo-url-ellipsis {
    font-size: 0.72rem;
    color: var(--text-dim);
    margin-top: 2px;
    opacity: 0.85;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    max-width: 100%;
  }
  .addons-store :global(.empty-state) {
    min-height: 0;
    padding: 18px 16px;
    gap: 6px;
  }
  .addons-store :global(.empty-icon-ring) {
    width: 52px;
    height: 52px;
    margin-bottom: 2px;
  }
  .addons-store button:disabled,
  .addons-store .btn-primary:disabled {
    opacity: 0.72;
    background: rgba(255, 255, 255, 0.08);
    color: var(--text-muted, #cbd5e1);
    border: 1px solid rgba(255, 255, 255, 0.16);
    box-shadow: none;
  }
</style>
