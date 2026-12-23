<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type { SourcePrefItem } from '../lib/types';
  import { toFriendlyError, type FriendlyError } from '../lib/errors';
  import Icon from './Icon.svelte';
  import StatusState from './StatusState.svelte';

  interface Props {
    pkgName: string;
    sourceId: string;
    sourceName: string;
    baseUrl: string;
    onClose: () => void;
    onNotify: (msg: string, kind?: 'ok' | 'err' | 'info') => void;
  }

  let { pkgName, sourceId, sourceName, baseUrl, onClose, onNotify }: Props = $props();

  let loading = $state(true);
  let saving = $state(false);
  let err = $state<FriendlyError | null>(null);
  let configurable = $state(false);
  let effectiveUrl = $state('');
  let prefs = $state<SourcePrefItem[]>([]);
  let editDrafts = $state<Record<string, string>>({});
  let webviewOpen = $state(false);

  async function loadPrefs() {
    loading = true;
    err = null;
    try {
      const res = await invoke<{ configurable: boolean; baseUrl: string; preferences: SourcePrefItem[] }>(
        'get_source_preferences',
        { pkgName, sourceId }
      );
      configurable = res.configurable;
      effectiveUrl = res.baseUrl || baseUrl;
      prefs = res.preferences || [];
      const drafts: Record<string, string> = {};
      for (const p of prefs) {
        if (p.type === 'edit_text') {
          drafts[p.key] = typeof p.value === 'string' ? p.value : '';
        }
      }
      editDrafts = drafts;
    } catch (e) {
      err = toFriendlyError(e);
    } finally {
      loading = false;
    }
  }

  $effect(() => {
    loadPrefs();
  });

  async function savePref(p: SourcePrefItem, value: any) {
    saving = true;
    try {
      await invoke('set_source_preference', {
        pkgName,
        sourceId,
        key: p.key,
        prefType: p.type,
        value,
      });
      if (p.type === 'edit_text' && p.isPassword) {
        p.hasValue = Boolean(value);
        p.summary = value ? '••••••••' : '';
        editDrafts[p.key] = '';
      } else {
        p.value = value;
      }
      onNotify(`Preferência "${p.title}" salva.`, 'ok');
    } catch (e) {
      const fe = toFriendlyError(e);
      onNotify(fe.message, 'err');
    } finally {
      saving = false;
    }
  }

  async function openWebView() {
    const target = effectiveUrl || baseUrl;
    if (!target) {
      onNotify('URL base indisponível para esta fonte.', 'err');
      return;
    }
    try {
      await invoke('open_source_webview', {
        sourceId,
        url: target,
        title: sourceName,
        userAgent: null,
      });
      webviewOpen = true;
      onNotify('WebView aberta. Faça login e clique em "Sincronizar sessão".', 'info');
    } catch (e) {
      onNotify(toFriendlyError(e).message, 'err');
    }
  }

  async function syncCookies() {
    const target = effectiveUrl || baseUrl;
    try {
      const r = await invoke<{ ok: boolean; collected: number; stored: number }>('sync_webview_cookies', {
        pkgName,
        sourceId,
        url: target,
      });
      onNotify(`Sessão sincronizada (${r.stored} cookie(s) atualizados).`, 'ok');
    } catch (e) {
      onNotify(toFriendlyError(e).message, 'err');
    }
  }

  async function clearCookies() {
    const target = effectiveUrl || baseUrl;
    try {
      await invoke('clear_source_cookies', { pkgName, sourceId, url: target });
      webviewOpen = false;
      onNotify('Cookies e sessão da fonte limpos.', 'ok');
    } catch (e) {
      onNotify(toFriendlyError(e).message, 'err');
    }
  }
</script>

<div class="modal-backdrop" role="dialog" aria-modal="true" aria-label={`Configurações de ${sourceName}`}>
  <div class="modal-card source-prefs-modal">
    <div class="modal-header">
      <div>
        <h3>{sourceName}</h3>
        <div class="modal-sub">{effectiveUrl || baseUrl || pkgName}</div>
      </div>
      <button type="button" class="icon-btn" onclick={onClose} aria-label="Fechar">
        <Icon name="close" size={20} />
      </button>
    </div>

    <div class="wv-panel">
      <div class="wv-info">
        <Icon name="globe" size={20} />
        <div>
          <strong>WebView e Sessão</strong>
          <div class="wv-sub">Faça login no site oficial ou valide verificações de acesso com sessão isolada.</div>
        </div>
      </div>
      <div class="wv-actions">
        <button type="button" class="btn btn-primary btn-sm" onclick={openWebView}>
          <Icon name="globe" size={15} /> Abrir WebView
        </button>
        <button type="button" class="btn btn-tonal btn-sm" onclick={syncCookies}>
          <Icon name="refresh" size={15} /> Sincronizar sessão
        </button>
        <button type="button" class="btn btn-ghost btn-sm" onclick={clearCookies}>
          Limpar cookies
        </button>
      </div>
      {#if webviewOpen}
        <div class="wv-controls-row">
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => invoke('source_webview_action', { sourceId, action: 'back', url: null }).catch(() => {})}>← Voltar</button>
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => invoke('source_webview_action', { sourceId, action: 'forward', url: null }).catch(() => {})}>Avançar →</button>
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => invoke('source_webview_action', { sourceId, action: 'reload', url: null }).catch(() => {})}>Recarregar</button>
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => { invoke('source_webview_action', { sourceId, action: 'close', url: null }).catch(() => {}); webviewOpen = false; }}>Fechar WebView</button>
        </div>
      {/if}
    </div>

    <div class="prefs-body">
      {#if loading}
        <StatusState mode="loading" title="Carregando configurações da fonte..." />
      {:else if err}
        <StatusState mode="error" error={err} onRetry={loadPrefs} onOpenWebView={openWebView} />
      {:else if !configurable || prefs.length === 0}
        <StatusState mode="empty" icon="settings" title="Sem preferências adicionais" message="Esta fonte não expõe opções extras de configuração além da sessão WebView." />
      {:else}
        <div class="prefs-list">
          {#each prefs as p (p.key)}
            <div class="pref-card">
              <div class="pref-meta">
                <span class="pref-label">{p.title}</span>
                {#if p.summary}
                  <span class="pref-desc">{p.summary}</span>
                {/if}
              </div>

              {#if p.type === 'switch' || p.type === 'checkbox'}
                <label class="nox-switch">
                  <input
                    type="checkbox"
                    checked={Boolean(p.value)}
                    disabled={saving}
                    onchange={(e) => savePref(p, (e.currentTarget as HTMLInputElement).checked)}
                  />
                  <span class="slider"></span>
                </label>
              {:else if p.type === 'edit_text'}
                <div class="pref-inline-input">
                  <input
                    type={p.isPassword ? 'password' : 'text'}
                    class="nox-input"
                    placeholder={p.isPassword && p.hasValue ? 'Senha salva (digite para alterar)' : p.title}
                    bind:value={editDrafts[p.key]}
                    disabled={saving}
                  />
                  <button
                    type="button"
                    class="btn btn-primary btn-sm"
                    disabled={saving}
                    onclick={() => savePref(p, editDrafts[p.key] ?? '')}
                  >
                    Salvar
                  </button>
                </div>
              {:else if p.type === 'list'}
                <select
                  class="nox-select"
                  value={p.value ?? p.defaultValue ?? ''}
                  disabled={saving}
                  onchange={(e) => savePref(p, (e.currentTarget as HTMLSelectElement).value)}
                >
                  {#each p.entryValues ?? [] as val, i}
                    <option value={val}>{(p.entries ?? [])[i] ?? val}</option>
                  {/each}
                </select>
              {/if}
            </div>
          {/each}
        </div>
      {/if}
    </div>
  </div>
</div>

<style>
  .source-prefs-modal {
    width: min(680px, 94vw);
    max-height: 86vh;
    display: flex;
    flex-direction: column;
    gap: 14px;
  }
  .modal-header {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 12px;
  }
  .modal-header h3 {
    margin: 0;
    font-size: 1.25rem;
  }
  .modal-sub {
    font-size: 0.84rem;
    color: var(--text-dim);
    margin-top: 2px;
  }
  .wv-panel {
    background: var(--surface-high);
    border: 1px solid rgba(147, 51, 234, 0.3);
    border-radius: 16px;
    padding: 14px 16px;
    display: flex;
    flex-direction: column;
    gap: 12px;
  }
  .wv-info {
    display: flex;
    align-items: center;
    gap: 12px;
    color: var(--text);
  }
  .wv-sub {
    font-size: 0.84rem;
    color: var(--text-dim);
    margin-top: 2px;
  }
  .wv-actions,
  .wv-controls-row {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
  }
  .prefs-body {
    overflow-y: auto;
    padding-right: 4px;
  }
  .prefs-list {
    display: flex;
    flex-direction: column;
    gap: 10px;
  }
  .pref-card {
    background: var(--surface-container);
    border: 1px solid var(--outline-variant);
    border-radius: 14px;
    padding: 14px 16px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    flex-wrap: wrap;
  }
  .pref-meta {
    display: flex;
    flex-direction: column;
    gap: 3px;
    min-width: 180px;
    flex: 1;
  }
  .pref-label {
    font-size: 0.96rem;
    font-weight: 600;
    color: var(--text);
  }
  .pref-desc {
    font-size: 0.82rem;
    color: var(--text-dim);
  }
  .pref-inline-input {
    display: flex;
    gap: 8px;
    align-items: center;
    flex: 1;
    min-width: 240px;
  }
  .pref-inline-input .nox-input {
    flex: 1;
  }
</style>
