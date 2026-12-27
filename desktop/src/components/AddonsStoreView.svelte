<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { onMount } from 'svelte';
  import Icon from './Icon.svelte';
  import type { ExternalRepo } from '../lib/types';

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

  let urlInput = $state('');
  let formatHint = $state<'' | 'stremio' | 'nuvio_js' | 'cloudstream'>('');
  let filterFormat = $state<'all' | 'Stremio' | 'Nuvio JS' | 'CloudStream'>('all');
  let busy = $state(false);
  let inspectPath = $state('');
  let inspectResult = $state<any | null>(null);
  let manifestPreview = $state<any | null>(null);
  let torrentPolicy = $state<{ p2pEnabled?: boolean; enabled?: boolean; privacyAcknowledged?: boolean } | null>(null);

  const filtered = $derived(
    externalRepos.filter((r) => filterFormat === 'all' || r.format === filterFormat)
  );

  $effect(() => {
    invoke<{ p2pEnabled?: boolean; enabled?: boolean; privacyAcknowledged?: boolean }>('torrent_get_policy')
      .then((p) => (torrentPolicy = p))
      .catch(() => {});
  });

  onMount(() => {
    void onRefreshRepos().catch(() => {});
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
      await onRefreshRepos();
      onNotify(`Addon adicionado: ${added.name} (${added.format}).`);
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Manifesto inválido ou recusado pela política de segurança.', 'err');
    } finally {
      busy = false;
    }
  }

  async function toggleAddon(repo: ExternalRepo) {
    try {
      await invoke('toggle_external_repo', { id: repo.id, enabled: !repo.enabled });
      await onRefreshRepos();
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Falha ao alternar addon.', 'err');
    }
  }

  async function removeAddon(repo: ExternalRepo) {
    try {
      await invoke('remove_external_repo', { id: repo.id });
      await onRefreshRepos();
      onNotify(`Addon removido: ${repo.name}.`);
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Falha ao remover addon.', 'err');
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
  <div class="surface-card" style="padding:14px 16px;display:flex;flex-direction:column;gap:10px">
    <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:12px;flex-wrap:wrap">
      <div>
        <h3 style="margin:0;font-size:1rem;font-weight:700">Addons e Plugins</h3>
        <p style="margin:4px 0 0;font-size:0.82rem;color:var(--text-dim);max-width:680px;line-height:1.45">
          Loja independente para ecossistemas <strong>Stremio</strong>, <strong>Nuvio JS</strong> e <strong>CloudStream (.cs3)</strong>.
          Nenhum addon externo vem pré-instalado. URLs são verificadas em HTTPS, deduplicadas e executadas com isolamento.
        </p>
      </div>
      <span class="chip" style="pointer-events:none;font-size:0.74rem">
        <Icon name="shield" size={13} />
        <span>P2P: {(torrentPolicy?.p2pEnabled ?? torrentPolicy?.enabled) ? 'Ativo (com consentimento)' : 'Desativado por padrão'}</span>
      </span>
    </div>

    <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
      <input
        type="text"
        class="nox-input"
        style="flex:1;min-width:240px"
        placeholder="https://.../manifest.json, stremio://... ou URL de repositório Nuvio/CloudStream"
        bind:value={urlInput}
        onkeydown={(e) => e.key === 'Enter' && addAddon()}
      />
      <select class="nox-input" style="width:auto;min-width:150px" bind:value={formatHint} aria-label="Formato do addon">
        <option value="">Detectar formato</option>
        <option value="stremio">Stremio HTTP</option>
        <option value="nuvio_js">Nuvio JS</option>
        <option value="cloudstream">CloudStream</option>
      </select>
      <button type="button" class="btn btn-primary" disabled={busy || !urlInput.trim()} onclick={addAddon}>
        <Icon name="plus" size={15} />
        <span>{busy ? 'Validando...' : 'Adicionar'}</span>
      </button>
    </div>

    <div style="display:flex;gap:6px;flex-wrap:wrap">
      {#each [['all', 'Todos'], ['Stremio', 'Stremio'], ['Nuvio JS', 'Nuvio JS'], ['CloudStream', 'CloudStream']] as [val, label]}
        <button
          type="button"
          class="chip"
          class:active={filterFormat === val}
          onclick={() => (filterFormat = val as any)}
        >
          {label}
        </button>
      {/each}
    </div>
  </div>

  {#if filtered.length === 0}
    <div class="empty-state" style="padding:36px 16px">
      <div class="empty-icon-ring"><Icon name="addon" size={30} /></div>
      <h3>Nenhum addon instalado</h3>
      <p style="max-width:460px">
        Cole acima a URL HTTPS de um manifesto Stremio, repositório Nuvio JS ou repositório CloudStream de sua confiança.
        Suas extensões tradicionais de Mangá, Anime e Light Novel continuam na aba <strong>Extensões</strong>.
      </p>
    </div>
  {:else}
    <div class="ext-grid">
      {#each filtered as repo (repo.id)}
        <div class="surface-card" style="padding:14px;display:flex;flex-direction:column;gap:10px">
          <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:10px">
            <div style="min-width:0;flex:1">
              <div style="font-weight:700;font-size:0.95rem;word-break:break-word">{repo.name}</div>
              <div style="font-size:0.76rem;color:var(--text-dim);margin-top:2px">
                {repo.format} • {repo.itemCount} {repo.format === 'Stremio' ? 'catálogos' : 'itens'}
              </div>
              <div style="font-size:0.72rem;color:var(--text-dim);margin-top:2px;word-break:break-all;opacity:0.8">
                {repo.url}
              </div>
            </div>
            <button
              type="button"
              class="nox-switch"
              class:on={repo.enabled}
              aria-label="Ativar ou desativar {repo.name}"
              onclick={() => toggleAddon(repo)}
            ></button>
          </div>
          <div style="display:flex;gap:6px;flex-wrap:wrap;justify-content:flex-end">
            {#if repo.format === 'Stremio'}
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

  <div class="surface-card" style="padding:12px 16px;display:flex;flex-direction:column;gap:8px">
    <div style="font-weight:650;font-size:0.88rem">Inspecionar plugin local CloudStream (.cs3)</div>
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

  {#if manifestPreview}
    <div class="modal-backdrop" role="dialog" aria-modal="true" tabindex="-1" onclick={(e) => { if (e.target === e.currentTarget) manifestPreview = null; }}>
      <div class="modal-card" style="max-width:560px;max-height:80vh;overflow-y:auto;gap:10px">
        <div class="modal-head">
          <h2 style="margin:0;font-size:1.05rem">{manifestPreview.name}</h2>
          <button type="button" class="icon-btn" onclick={() => (manifestPreview = null)}><Icon name="close" size={18} /></button>
        </div>
        <div style="font-size:0.8rem;color:var(--text-dim)">
          ID: {manifestPreview.id} • Versão: {manifestPreview.version}
        </div>
        {#if manifestPreview.description}
          <p style="margin:0;font-size:0.85rem;color:var(--text-muted)">{manifestPreview.description}</p>
        {/if}
        <div style="font-size:0.8rem">
          <strong>Tipos:</strong> {(manifestPreview.types || []).join(', ') || '—'}
        </div>
        <div style="font-size:0.8rem">
          <strong>Recursos:</strong> {(manifestPreview.resources || []).join(', ') || '—'}
        </div>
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
  .addons-store :global(.empty-state) {
    min-height: 0;
    padding: 14px 16px;
    gap: 6px;
  }
  .addons-store :global(.empty-icon-ring) {
    width: 52px;
    height: 52px;
    margin-bottom: 2px;
  }
  .addons-store :global(.empty-state h3) {
    font-size: 17px;
  }
  .addons-store :global(.empty-state p) {
    font-size: 0.85rem;
    line-height: 1.4;
  }
  .addons-store .nox-input {
    text-overflow: ellipsis;
  }
  @media (max-height: 520px) {
    .addons-store {
      gap: 10px;
    }
    .addons-store > .surface-card {
      padding: 12px !important;
      gap: 8px !important;
    }
  }
  .addons-store button:disabled,
  .addons-store .btn-primary:disabled {
    opacity: 0.78;
    background: rgba(255, 255, 255, 0.08);
    color: var(--text-muted, #cbd5e1);
    border: 1px solid rgba(255, 255, 255, 0.16);
    box-shadow: none;
  }
</style>
