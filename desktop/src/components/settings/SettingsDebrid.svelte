<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { onMount } from 'svelte';

  interface DebridProviderStatus {
    id: string;
    displayName: string;
    officialDocsUrl: string;
    supportsInstantCache: boolean;
    instantCacheNote: string;
    configured: boolean;
  }

  interface DebridAccountInfo {
    provider: string;
    connected: boolean;
    username: string;
    isPremium: boolean;
    expiresAt?: string | null;
    detail: string;
  }

  let {
    onNotify,
  }: {
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  } = $props();

  let providers = $state<DebridProviderStatus[]>([]);
  let loading = $state(true);
  let draftKeys = $state<Record<string, string>>({});
  let busy = $state<Record<string, boolean>>({});
  let accountInfo = $state<Record<string, DebridAccountInfo | null>>({});
  let lastError = $state<Record<string, string>>({});

  async function refresh() {
    loading = true;
    try {
      providers = await invoke<DebridProviderStatus[]>('debrid_list_providers');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao listar serviços Debrid.', 'err');
    } finally {
      loading = false;
    }
  }

  onMount(refresh);

  async function saveKey(p: DebridProviderStatus) {
    const raw = (draftKeys[p.id] || '').trim();
    if (!raw) {
      onNotify(`Informe a chave de API do ${p.displayName}.`, 'err');
      return;
    }
    busy = { ...busy, [p.id]: true };
    lastError = { ...lastError, [p.id]: '' };
    try {
      await invoke('debrid_save_key', { providerId: p.id, apiKey: raw });
      // Never retain plaintext secret in reactive state after saving to OS vault
      draftKeys = { ...draftKeys, [p.id]: '' };
      onNotify(`Credencial de ${p.displayName} salva no cofre seguro local.`);
      await refresh();
    } catch (e) {
      const msg = typeof e === 'string' ? e : 'Falha ao salvar chave segura.';
      lastError = { ...lastError, [p.id]: msg };
      onNotify(msg, 'err');
    } finally {
      busy = { ...busy, [p.id]: false };
    }
  }

  async function testConnection(p: DebridProviderStatus) {
    const override = (draftKeys[p.id] || '').trim();
    busy = { ...busy, [p.id]: true };
    lastError = { ...lastError, [p.id]: '' };
    try {
      const info = await invoke<DebridAccountInfo>('debrid_check_account', {
        providerId: p.id,
        apiKeyOverride: override || null,
        baseUrlOverride: null,
      });
      accountInfo = { ...accountInfo, [p.id]: info };
      onNotify(`${p.displayName}: conectado como ${info.username} (${info.isPremium ? 'Premium' : 'Gratuito'}).`);
    } catch (e) {
      accountInfo = { ...accountInfo, [p.id]: null };
      const msg = typeof e === 'string' ? e : 'Falha ao validar credencial.';
      lastError = { ...lastError, [p.id]: msg };
      onNotify(msg, 'err');
    } finally {
      busy = { ...busy, [p.id]: false };
    }
  }

  async function removeKey(p: DebridProviderStatus) {
    busy = { ...busy, [p.id]: true };
    lastError = { ...lastError, [p.id]: '' };
    try {
      await invoke('debrid_delete_key', { providerId: p.id });
      draftKeys = { ...draftKeys, [p.id]: '' };
      accountInfo = { ...accountInfo, [p.id]: null };
      onNotify(`Credencial de ${p.displayName} removida com segurança.`);
      await refresh();
    } catch (e) {
      const msg = typeof e === 'string' ? e : 'Erro ao remover credencial.';
      lastError = { ...lastError, [p.id]: msg };
      onNotify(msg, 'err');
    } finally {
      busy = { ...busy, [p.id]: false };
    }
  }

  function openDocs(url: string) {
    invoke('open_external_url', { url }).catch(() => {});
  }
</script>

<div class="surface-card settings-section-card" style="margin-bottom:14px">
  <div class="pref-copy">
    <span class="pref-title">Serviços Debrid opcionais</span>
    <span class="pref-sub">
      Todos os serviços começam desconectados por padrão. As chaves ficam armazenadas exclusivamente no cofre seguro local deste dispositivo (Credential Manager no Windows ou cofre AES-256-GCM com chave 0600 no Linux). Nunca são enviadas a addons externos nem incluídas em backups ou Nox Sync.
    </span>
  </div>
</div>

{#if loading}
  <div class="surface-card settings-section-card"><span class="pref-sub">Carregando provedores...</span></div>
{:else}
  <div class="debrid-list" style="display:flex;flex-direction:column;gap:12px;padding-bottom:120px">
    {#each providers as p (p.id)}
      {@const info = accountInfo[p.id]}
      {@const err = lastError[p.id]}
      <div class="surface-card settings-section-card" style="display:flex;flex-direction:column;gap:10px">
        <div class="pref-row" style="align-items:flex-start;gap:12px;flex-wrap:wrap">
          <div class="pref-copy" style="flex:1;min-width:220px">
            <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap">
              <span class="pref-title">{p.displayName}</span>
              <span class="chip" style="font-size:0.72rem;padding:2px 8px;pointer-events:none">
                {p.configured ? 'Conectado (local)' : 'Desconectado'}
              </span>
              <span class="chip" style="font-size:0.72rem;padding:2px 8px;pointer-events:none">
                {p.supportsInstantCache ? 'Cache instantâneo oficial' : 'Sem endpoint de cache'}
              </span>
            </div>
            <span class="pref-sub">{p.instantCacheNote}</span>
          </div>
          <button type="button" class="btn btn-tonal btn-sm" onclick={() => openDocs(p.officialDocsUrl)}>
            Docs oficiais
          </button>
        </div>

        <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
          <input
            type="password"
            autocomplete="off"
            spellcheck={false}
            class="nox-input"
            style="flex:1;min-width:220px"
            placeholder={p.configured ? 'Substituir chave de API salva...' : `Cole sua chave de API do ${p.displayName}`}
            value={draftKeys[p.id] || ''}
            oninput={(e) => { draftKeys = { ...draftKeys, [p.id]: (e.currentTarget as HTMLInputElement).value }; }}
            aria-label={`Chave de API ${p.displayName}`}
          />
          <button type="button" class="btn btn-primary btn-sm" disabled={busy[p.id]} onclick={() => saveKey(p)}>
            Salvar
          </button>
          <button
            type="button"
            class="btn btn-tonal btn-sm"
            disabled={busy[p.id] || (!p.configured && !(draftKeys[p.id] || '').trim())}
            onclick={() => testConnection(p)}
          >
            Testar
          </button>
          {#if p.configured}
            <button type="button" class="btn btn-danger btn-sm" disabled={busy[p.id]} onclick={() => removeKey(p)}>
              Desconectar
            </button>
          {/if}
        </div>

        {#if info}
          <span class="pref-sub" style="color:var(--accent-secondary, #86efac)">
            Conta verificada: {info.username} · {info.isPremium ? 'Premium' : 'Gratuito'}{info.expiresAt ? ` · Expira: ${info.expiresAt}` : ''}
          </span>
        {/if}
        {#if err}
          <span class="pref-sub" style="color:#f87171">{err}</span>
        {/if}
      </div>
    {/each}
  </div>
{/if}

<style>
  .debrid-list button:disabled {
    opacity: 0.72;
    color: var(--text-muted, #cbd5e1);
    border-color: rgba(255, 255, 255, 0.16);
  }
</style>
