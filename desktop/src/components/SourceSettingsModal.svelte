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

  // Capture immutable snapshots so blur/unmount NEVER hits "null is not an object (evaluating 'e(zt).pkgName')"!
  const targetPkg = (() => pkgName)();
  const targetSrc = (() => sourceId)();
  const targetName = (() => sourceName)();
  const targetBaseUrl = (() => baseUrl)();

  let mounted = true;
  let loading = $state(true);
  let saving = $state(false);
  let err = $state<FriendlyError | null>(null);
  let configurable = $state(false);
  let effectiveUrl = $state('');
  let prefs = $state<SourcePrefItem[]>([]);
  let editDrafts = $state<Record<string, string>>({});
  let editDirty = $state<Record<string, boolean>>({});
  let showPasswords = $state<Record<string, boolean>>({});
  let editTimers: Record<string, number> = {};
  let saveState = $state<'idle' | 'saving' | 'saved' | 'error'>('idle');
  let webviewOpen = $state(false);
  let sessionSynced = $state(false);

  async function loadPrefs() {
    if (!targetPkg) {
      loading = false;
      configurable = false;
      return;
    }
    loading = true;
    err = null;
    try {
      const res = await invoke<{ configurable: boolean; baseUrl: string; preferences: SourcePrefItem[] }>(
        'get_source_preferences',
        { pkgName: targetPkg, sourceId: targetSrc }
      );
      if (!mounted) return;
      configurable = res.configurable;
      effectiveUrl = res.baseUrl || targetBaseUrl;
      prefs = res.preferences || [];
      const drafts: Record<string, string> = {};
      for (const p of prefs) {
        if (p.type === 'edit_text') {
          drafts[p.key] = p.isPassword ? '' : (typeof p.value === 'string' ? p.value : '');
        }
      }
      editDrafts = drafts;
    } catch (e) {
      if (mounted) err = toFriendlyError(e);
    } finally {
      if (mounted) loading = false;
    }
  }

  $effect(() => {
    mounted = true;
    loadPrefs();
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        e.stopPropagation();
        handleSafeClose();
      }
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => {
      mounted = false;
      window.removeEventListener('keydown', onKeyDown, true);
      for (const k of Object.keys(editTimers)) {
        clearTimeout(editTimers[k]);
        delete editTimers[k];
      }
    };
  });

  async function savePref(p: SourcePrefItem, value: any, silent = false) {
    if (!targetPkg) return;
    if (mounted) {
      saving = true;
      saveState = 'saving';
    }
    try {
      await invoke('set_source_preference', {
        pkgName: targetPkg,
        sourceId: targetSrc,
        key: p.key,
        prefType: p.type,
        value,
      });
      if (p.type === 'edit_text' && p.isPassword) {
        p.hasValue = Boolean(value);
        p.summary = value ? '••••••••' : p.summary;
      } else {
        p.value = value;
      }
      if (mounted) {
        editDirty = { ...editDirty, [p.key]: false };
        saveState = 'saved';
      }
      if (!silent) onNotify(`Preferência "${p.title}" salva automaticamente.`, 'ok');
    } catch (e) {
      if (mounted) saveState = 'error';
      const fe = toFriendlyError(e);
      onNotify(fe.message, 'err');
    } finally {
      if (mounted) saving = false;
    }
  }

  async function flushAllPending(): Promise<void> {
    const tasks: Promise<void>[] = [];
    for (const p of prefs) {
      if (p.type !== 'edit_text') continue;
      if (editTimers[p.key]) {
        clearTimeout(editTimers[p.key]);
        delete editTimers[p.key];
      }
      if (!editDirty[p.key]) continue;
      const val = editDrafts[p.key] ?? '';
      // Preserve existing password if user left field blank!
      if (p.isPassword && !val) continue;
      if (!p.isPassword && p.value === val) continue;
      tasks.push(savePref(p, val, true));
    }
    if (tasks.length > 0) {
      await Promise.allSettled(tasks);
    }
  }

  async function handleSafeClose() {
    await flushAllPending();
    onClose();
  }

  function scheduleTextAutoSave(p: SourcePrefItem, immediate = false) {
    editDirty = { ...editDirty, [p.key]: true };
    if (editTimers[p.key]) {
      clearTimeout(editTimers[p.key]);
      delete editTimers[p.key];
    }
    const run = () => {
      const val = editDrafts[p.key] ?? '';
      if (p.isPassword && !val) {
        if (mounted) editDirty = { ...editDirty, [p.key]: false };
        return;
      }
      if (p.value === val && !p.isPassword) {
        if (mounted) editDirty = { ...editDirty, [p.key]: false };
        return;
      }
      void savePref(p, val, true);
    };
    if (immediate) {
      run();
    } else {
      editTimers[p.key] = window.setTimeout(run, 750);
    }
  }

  async function openWebView() {
    const target = effectiveUrl || targetBaseUrl;
    if (!target) {
      onNotify('URL base indisponível para esta fonte.', 'err');
      return;
    }
    try {
      await invoke('open_source_webview', {
        sourceId: targetSrc,
        url: target,
        title: targetName,
        userAgent: null,
      });
      if (mounted) webviewOpen = true;
      onNotify('WebView aberta. Faça login e clique em "Sincronizar sessão".', 'info');
    } catch (e) {
      onNotify(toFriendlyError(e).message, 'err');
    }
  }

  async function syncCookies() {
    const target = effectiveUrl || targetBaseUrl;
    try {
      const r = await invoke<{ ok: boolean; collected: number; stored: number }>('sync_webview_cookies', {
        pkgName: targetPkg,
        sourceId: targetSrc,
        url: target,
      });
      if (mounted) sessionSynced = r.stored > 0;
      onNotify(`Sessão sincronizada (${r.stored} cookie(s) atualizados).`, 'ok');
    } catch (e) {
      onNotify(toFriendlyError(e).message, 'err');
    }
  }

  async function clearCookies() {
    const target = effectiveUrl || targetBaseUrl;
    try {
      await invoke('clear_source_cookies', { pkgName: targetPkg, sourceId: targetSrc, url: target });
      if (mounted) {
        webviewOpen = false;
        sessionSynced = false;
      }
      onNotify('Cookies e sessão da fonte limpos.', 'ok');
    } catch (e) {
      onNotify(toFriendlyError(e).message, 'err');
    }
  }
</script>

<!-- svelte-ignore a11y_click_events_have_key_events -->
<!-- svelte-ignore a11y_no_static_element_interactions -->
<div class="modal-backdrop" role="dialog" aria-modal="true" aria-label={`Configurações de ${targetName}`} onclick={(e) => { if (e.target === e.currentTarget) handleSafeClose(); }}>
  <div class="modal-card source-prefs-modal">
    <div class="modal-header">
      <div>
        <h3>{targetName}</h3>
        <div class="modal-sub">
          {effectiveUrl || targetBaseUrl || targetPkg}
          {#if saveState === 'saving'}
            <span class="save-badge saving">• Salvando...</span>
          {:else if saveState === 'saved'}
            <span class="save-badge saved">• Configurações salvas</span>
          {:else if saveState === 'error'}
            <span class="save-badge err">• Erro ao salvar</span>
          {/if}
        </div>
      </div>
      <button type="button" class="icon-btn" onclick={handleSafeClose} aria-label="Fechar">
        <Icon name="close" size={20} />
      </button>
    </div>

    <div class="wv-panel">
      <div class="wv-info">
        <Icon name="globe" size={20} />
        <div>
          <strong>WebView e Sessão</strong>
          <div class="wv-sub">
            {#if sessionSynced}
              Sessão web sincronizada com a extensão.
            {:else}
              Salvar credenciais não conclui automaticamente o login — abra a WebView ou verifique a sessão após preencher.
            {/if}
          </div>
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
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => invoke('source_webview_action', { sourceId: targetSrc, action: 'back', url: null }).catch(() => {})}>← Voltar</button>
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => invoke('source_webview_action', { sourceId: targetSrc, action: 'forward', url: null }).catch(() => {})}>Avançar →</button>
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => invoke('source_webview_action', { sourceId: targetSrc, action: 'reload', url: null }).catch(() => {})}>Recarregar</button>
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => { invoke('source_webview_action', { sourceId: targetSrc, action: 'close', url: null }).catch(() => {}); webviewOpen = false; }}>Fechar WebView</button>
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
                    type={p.isPassword && !showPasswords[p.key] ? 'password' : 'text'}
                    class="nox-input"
                    style="width:100%"
                    placeholder={p.isPassword && p.hasValue ? 'Senha salva (deixe vazio para manter)' : p.title}
                    bind:value={editDrafts[p.key]}
                    oninput={() => scheduleTextAutoSave(p, false)}
                    onblur={() => scheduleTextAutoSave(p, true)}
                    onkeydown={(e) => { if (e.key === 'Enter') { e.preventDefault(); scheduleTextAutoSave(p, true); } }}
                    autocomplete={p.isPassword ? 'current-password' : 'off'}
                  />
                  {#if p.isPassword}
                    <button
                      type="button"
                      class="icon-btn"
                      aria-label={showPasswords[p.key] ? 'Ocultar senha' : 'Mostrar senha'}
                      onclick={() => (showPasswords = { ...showPasswords, [p.key]: !showPasswords[p.key] })}
                    >
                      <Icon name={showPasswords[p.key] ? 'eyeOff' : 'eye'} size={16} />
                    </button>
                  {/if}
                </div>
              {:else if p.type === 'multi_select'}
                <div style="display:flex;flex-wrap:wrap;gap:6px;width:100%">
                  {#each p.entryValues ?? [] as val, i}
                    {@const arr = Array.isArray(p.value) ? p.value : []}
                    {@const checked = arr.includes(val)}
                    <button
                      type="button"
                      class="btn btn-sm {checked ? 'btn-primary' : 'btn-ghost'}"
                      onclick={() => {
                        const next = checked ? arr.filter((x: string) => x !== val) : [...arr, val];
                        savePref(p, next);
                      }}
                    >{(p.entries ?? [])[i] ?? val}</button>
                  {/each}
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
    <div style="display:flex;justify-content:flex-end;gap:8px;padding-top:4px;border-top:1px solid var(--outline-variant)">
      <span style="font-size:0.78rem;color:var(--text-dim);margin-right:auto;align-self:center">Alterações são salvas automaticamente ao digitar, sair do campo (Tab/clique) ou fechar.</span>
      <button type="button" class="btn btn-primary btn-sm" onclick={handleSafeClose}>Concluir</button>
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
  .modal-header { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; }
  .modal-header h3 { margin: 0; font-size: 1.25rem; }
  .modal-sub { font-size: 0.84rem; color: var(--text-dim); margin-top: 2px; display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
  .save-badge { font-weight: 700; font-size: 0.78rem; }
  .save-badge.saving { color: var(--accent); }
  .save-badge.saved { color: #4ade80; }
  .save-badge.err { color: #f87171; }
  .wv-panel { background: var(--surface-high); border: 1px solid rgba(147, 51, 234, 0.3); border-radius: 16px; padding: 14px 16px; display: flex; flex-direction: column; gap: 12px; }
  .wv-info { display: flex; align-items: center; gap: 12px; color: var(--text); }
  .wv-sub { font-size: 0.84rem; color: var(--text-dim); margin-top: 2px; }
  .wv-actions, .wv-controls-row { display: flex; flex-wrap: wrap; gap: 8px; }
  .prefs-body { overflow-y: auto; padding-right: 4px; }
  .prefs-list { display: flex; flex-direction: column; gap: 10px; }
  .pref-card { background: var(--surface-container); border: 1px solid var(--outline-variant); border-radius: 14px; padding: 14px 16px; display: flex; align-items: center; justify-content: space-between; gap: 16px; flex-wrap: wrap; }
  .pref-meta { display: flex; flex-direction: column; gap: 3px; min-width: 180px; flex: 1; }
  .pref-label { font-size: 0.96rem; font-weight: 600; color: var(--text); }
  .pref-desc { font-size: 0.82rem; color: var(--text-dim); }
  .pref-inline-input { display: flex; gap: 8px; align-items: center; flex: 1; min-width: 240px; }
  .pref-inline-input .nox-input { flex: 1; }
</style>
