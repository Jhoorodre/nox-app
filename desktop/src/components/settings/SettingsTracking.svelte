<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { listen } from '@tauri-apps/api/event';
  import { onMount } from 'svelte';
  import type { TrackerAccountDto } from '../../lib/types';
  import NoxSelect from '../ui/NoxSelect.svelte';

  interface CatalogItem {
    id: string;
    name: string;
    desc: string;
    mediaTypes: string[];
    authKind: string;
    oauthHint: string;
  }

  let {
    trackerAccounts,
    trackerServices = [],
    onReloadTrackers,
    onNotify,
  }: {
    trackerAccounts: TrackerAccountDto[];
    trackerServices?: Array<{ id: string; name: string; desc: string }>;
    onReloadTrackers: () => Promise<void> | void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  } = $props();

  let catalog = $state<CatalogItem[]>([]);
  let oauthPending = $state<{ id: string; name: string; instructions: string; authorizeUrl: string; rawInput: string } | null>(null);
  let credModal = $state<{ id: string; name: string; username: string; password: string } | null>(null);
  let tokenModal = $state<{ id: string; name: string; username: string; token: string } | null>(null);
  let busy = $state(false);
  let prefs = $state<Record<string, any>>({
    'track.autoUpdateOnMarkRead': 'ALWAYS',
    'track.autoSyncProgressFromTrackers': true,
    'track.autoUpdateMangaSync': true,
    'track.anilistScoreType': 'POINT_10',
    'track.mangabakaScoreType': 'STEP_1',
    'track.ranobedbSyncList': true,
    'track.ranobedbMarkRead': true,
    'track.novellistSyncList': true,
    'track.novellistMarkRead': true,
    'track.novelupdatesSyncList': true,
    'track.novelupdatesMarkRead': true,
    'track.novelupdatesUseCustomList': false,
    'track.novelupdatesCustomListMapping': '{}',
  });

  let nuMappingDraft = $state('{}');
  let nuMappingError = $state('');

  const ANILIST_SCORE_TYPES = new Set(['POINT_10', 'POINT_10_DECIMAL', 'POINT_100', 'POINT_5', 'POINT_3']);
  const MANGABAKA_SCORE_TYPES = new Set(['STEP_1', 'STEP_0_5', 'PERCENT']);

  const displayServices = $derived(
    catalog.length > 0
      ? catalog
      : trackerServices.map((s) => ({ ...s, mediaTypes: [], authKind: 'token', oauthHint: '' }))
  );

  function normalizeNuMappingJson(raw: unknown): { ok: true; value: string } | { ok: false; error: string } {
    let parsed: unknown = raw;
    if (typeof raw === 'string') {
      const trimmed = raw.trim() || '{}';
      try {
        parsed = JSON.parse(trimmed);
      } catch {
        return { ok: false, error: 'JSON inválido no mapeamento do NovelUpdates.' };
      }
    }
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return { ok: false, error: 'O mapeamento do NovelUpdates deve ser um objeto JSON (ex.: {"0": "1"}).'};
    }
    const normalized: Record<string, string> = {};
    for (const [k, v] of Object.entries(parsed as Record<string, unknown>)) {
      const key = k.trim();
      const val = typeof v === 'number' && Number.isInteger(v) ? String(v) : typeof v === 'string' ? v.trim() : '';
      if (!key || !/^\d+$/.test(val)) {
        return { ok: false, error: `Entrada inválida para "${key || '?'}": informe um ID numérico de lista.` };
      }
      normalized[key] = val;
    }
    return { ok: true, value: JSON.stringify(normalized) };
  }

  onMount(() => {
    invoke<CatalogItem[]>('tracker_list_catalog').then((c) => (catalog = c)).catch(() => {});
    invoke<Record<string, string>>('get_all_app_settings')
      .then((all) => {
        const next = { ...prefs };
        for (const k of Object.keys(next)) {
          if (all[k] !== undefined) {
            try {
              next[k] = JSON.parse(all[k]);
            } catch {
              if (typeof next[k] === 'string') next[k] = all[k];
            }
          }
        }
        if (!ANILIST_SCORE_TYPES.has(String(next['track.anilistScoreType']))) {
          next['track.anilistScoreType'] = 'POINT_10';
        }
        if (!MANGABAKA_SCORE_TYPES.has(String(next['track.mangabakaScoreType']))) {
          next['track.mangabakaScoreType'] = 'STEP_1';
        }
        const checkedNu = normalizeNuMappingJson(next['track.novelupdatesCustomListMapping']);
        next['track.novelupdatesCustomListMapping'] = checkedNu.ok ? checkedNu.value : '{}';
        prefs = next;
        nuMappingDraft = String(next['track.novelupdatesCustomListMapping']);
      })
      .catch(() => {});

    let unlisten: (() => void) | undefined;
    listen<any>('tracker-auth-updated', async (ev) => {
      const a = ev.payload;
      oauthPending = null;
      await onReloadTrackers();
      onNotify(`${a?.serviceName || 'Rastreador'} conectado${a?.username ? ` como ${a.username}` : ''}!`, 'ok');
    }).then((fn) => (unlisten = fn)).catch(() => {});

    return () => { unlisten?.(); };
  });

  async function save(key: string, val: any): Promise<boolean> {
    if (key === 'track.anilistScoreType' && !ANILIST_SCORE_TYPES.has(String(val))) {
      onNotify('Tipo de pontuação AniList inválido.', 'err');
      return false;
    }
    if (key === 'track.mangabakaScoreType' && !MANGABAKA_SCORE_TYPES.has(String(val))) {
      onNotify('Tipo de pontuação MangaBaka inválido.', 'err');
      return false;
    }
    const prev = prefs[key];
    prefs = { ...prefs, [key]: val };
    try {
      await invoke('set_app_setting', { key, valueJson: JSON.stringify(val) });
      window.dispatchEvent(new CustomEvent('nox-tracking-pref-changed', { detail: { key, value: val } }));
      return true;
    } catch (e) {
      prefs = { ...prefs, [key]: prev };
      onNotify(typeof e === 'string' ? e : 'Erro salvando preferência de rastreamento.', 'err');
      return false;
    }
  }

  async function saveNuCustomListMapping() {
    const res = normalizeNuMappingJson(nuMappingDraft);
    if (!res.ok) {
      nuMappingError = res.error;
      onNotify(res.error, 'err');
      return;
    }
    nuMappingError = '';
    nuMappingDraft = res.value;
    await save('track.novelupdatesCustomListMapping', res.value);
  }

  function trackerFor(id: string) {
    return trackerAccounts.find((a) => a.serviceId === id);
  }

  async function startConnect(svc: CatalogItem) {
    if (svc.id === 'anilist' || svc.id === 'mal') {
      busy = true;
      try {
        await invoke<any>('tracker_start_webview_oauth', { serviceId: svc.id });
        onNotify(`Janela de login de ${svc.name} aberta. Ao autorizar, a conexão será concluída automaticamente!`, 'ok');
      } catch {
        try {
          const res = await invoke<any>('tracker_start_oauth', { serviceId: svc.id });
          oauthPending = {
            id: svc.id,
            name: svc.name,
            instructions: res.instructions,
            authorizeUrl: res.authorizeUrl,
            rawInput: '',
          };
          onNotify(`Navegador aberto para conectar ${svc.name}.`, 'ok');
        } catch (e) {
          onNotify(typeof e === 'string' ? e : 'Falha iniciando OAuth.', 'err');
        }
      } finally {
        busy = false;
      }
      return;
    }
    if (svc.id === 'kitsu' || svc.id === 'mangaupdates') {
      credModal = { id: svc.id, name: svc.name, username: '', password: '' };
      return;
    }
    tokenModal = { id: svc.id, name: svc.name, username: '', token: '' };
  }
</script>

<div class="surface-card settings-section-card">
  <p class="setting-sub" style="margin:0">
    Conecte suas contas para sincronizar progresso automaticamente. Tokens e credenciais ficam cifrados apenas neste dispositivo.
  </p>

  {#each displayServices as svc (svc.id)}
    {@const acc = trackerFor(svc.id)}
    <div class="chapter-row">
      <div>
        <strong>{svc.name}</strong>
        <div class="setting-sub">
          {svc.desc}{svc.oauthHint ? ` • ${svc.oauthHint}` : ''}{acc?.connected ? ` • Conectado${acc.username ? ` como ${acc.username}` : ''}` : ' • AUTH_REQUIRED (não conectado)'}
        </div>
      </div>
      <div style="display:flex;gap:6px;flex-wrap:wrap">
        {#if acc?.connected}
          <button type="button" class="btn btn-danger btn-sm" onclick={async () => {
            await invoke('disconnect_tracker_account', { serviceId: svc.id });
            await onReloadTrackers();
            onNotify(`${svc.name} desconectado.`);
          }}>Desconectar</button>
        {:else}
          <button type="button" class="btn btn-primary btn-sm" disabled={busy} onclick={() => startConnect(svc)}>
            {svc.id === 'anilist' || svc.id === 'mal' ? 'Conectar pelo navegador' : 'Conectar'}
          </button>
        {/if}
      </div>
    </div>
  {/each}

  {#if oauthPending}
    <div class="surface-card" style="padding:14px;border-color:var(--accent);display:flex;flex-direction:column;gap:10px">
      <strong>Autorizando {oauthPending.name} pelo navegador</strong>
      <div class="setting-sub">{oauthPending.instructions}</div>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button type="button" class="btn btn-tonal btn-sm" onclick={() => invoke('open_external_url', { url: oauthPending!.authorizeUrl }).catch(() => {})}>
          Abrir navegador novamente
        </button>
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => { navigator.clipboard?.writeText(oauthPending!.authorizeUrl); onNotify('Link copiado!', 'ok'); }}>
          Copiar link
        </button>
      </div>
      <input class="nox-input" placeholder="Ou cole aqui a URL de retorno (#access_token=...) ou token" bind:value={oauthPending.rawInput} />
      <div style="display:flex;gap:8px;justify-content:flex-end">
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (oauthPending = null)}>Fechar</button>
        <button type="button" class="btn btn-accent btn-sm" disabled={busy || !oauthPending.rawInput.trim()} onclick={async () => {
          if (!oauthPending) return;
          busy = true;
          try {
            const res = await invoke<any>('tracker_complete_token', {
              serviceId: oauthPending.id,
              serviceName: oauthPending.name,
              rawInput: oauthPending.rawInput,
              usernameHint: null,
            });
            onNotify(`${res.serviceName} conectado${res.username ? ` como ${res.username}` : ''}!`, 'ok');
            oauthPending = null;
            await onReloadTrackers();
          } catch (e) {
            onNotify(typeof e === 'string' ? e : 'Token inválido.', 'err');
          } finally { busy = false; }
        }}>Validar e conectar</button>
      </div>
    </div>
  {/if}

  {#if credModal}
    <div class="surface-card" style="padding:14px;border-color:var(--accent);display:flex;flex-direction:column;gap:10px">
      <strong>Entrar em {credModal.name}</strong>
      <input class="nox-input" placeholder="E-mail ou usuário" bind:value={credModal.username} />
      <input class="nox-input" type="password" placeholder="Senha" bind:value={credModal.password} />
      <div style="display:flex;gap:8px;justify-content:flex-end">
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (credModal = null)}>Cancelar</button>
        <button type="button" class="btn btn-accent btn-sm" disabled={busy} onclick={async () => {
          if (!credModal) return;
          busy = true;
          try {
            const res = await invoke<any>('tracker_login_credentials', {
              serviceId: credModal.id,
              username: credModal.username,
              password: credModal.password,
            });
            onNotify(`${res.serviceName} conectado como ${res.username}!`, 'ok');
            credModal = null;
            await onReloadTrackers();
          } catch (e) {
            onNotify(typeof e === 'string' ? e : 'Falha no login.', 'err');
          } finally { busy = false; }
        }}>Entrar</button>
      </div>
    </div>
  {/if}

  {#if tokenModal}
    <div class="surface-card" style="padding:14px;border-color:var(--accent);display:flex;flex-direction:column;gap:10px">
      <strong>Conectar {tokenModal.name}</strong>
      <input class="nox-input" placeholder="Usuário / perfil / URL do servidor" bind:value={tokenModal.username} />
      <input class="nox-input" type="password" placeholder="Token OAuth / API key" bind:value={tokenModal.token} />
      <div style="display:flex;gap:8px;justify-content:flex-end">
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (tokenModal = null)}>Cancelar</button>
        <button type="button" class="btn btn-accent btn-sm" disabled={busy || !tokenModal.username.trim() || !tokenModal.token.trim()} onclick={async () => {
          if (!tokenModal) return;
          const user = tokenModal.username.trim();
          const tok = tokenModal.token.trim();
          if (!user || !tok) {
            onNotify('Informe usuário/URL e token válido (AUTH_REQUIRED).', 'err');
            return;
          }
          busy = true;
          try {
            await invoke('save_tracker_account', {
              serviceId: tokenModal.id,
              serviceName: tokenModal.name,
              username: user,
              token: tok,
            });
            onNotify(`${tokenModal.name}: credencial salva localmente (validação remota pendente).`, 'ok');
            tokenModal = null;
            await onReloadTrackers();
          } catch (e) {
            onNotify(typeof e === 'string' ? e : 'Erro ao salvar credencial do rastreador.', 'err');
          } finally { busy = false; }
        }}>Salvar</button>
      </div>
    </div>
  {/if}

  <div class="pref-divider"></div>
  <div style="font-weight:700">Sincronização automática e notas</div>

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Atualizar ao marcar como lido</span></div>
    <NoxSelect
      value={prefs['track.autoUpdateOnMarkRead']}
      options={[{ value: 'ALWAYS', label: 'Sempre' }, { value: 'ASK', label: 'Perguntar' }, { value: 'NEVER', label: 'Nunca' }]}
      onchange={(v) => save('track.autoUpdateOnMarkRead', String(v))}
    />
  </div>
  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Tipo de pontuação AniList</span></div>
    <NoxSelect
      value={prefs['track.anilistScoreType']}
      options={[
        { value: 'POINT_10', label: '0–10' },
        { value: 'POINT_10_DECIMAL', label: '0.0–10.0' },
        { value: 'POINT_100', label: '0–100' },
        { value: 'POINT_5', label: '5 estrelas' },
        { value: 'POINT_3', label: 'Carinhas (3)' },
      ]}
      onchange={(v) => save('track.anilistScoreType', String(v))}
    />
  </div>
  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Tipo de pontuação MangaBaka</span></div>
    <NoxSelect
      value={prefs['track.mangabakaScoreType']}
      options={[
        { value: 'STEP_1', label: 'Passo 1' },
        { value: 'STEP_0_5', label: 'Passo 0.5' },
        { value: 'PERCENT', label: 'Porcentagem' },
      ]}
      onchange={(v) => save('track.mangabakaScoreType', String(v))}
    />
  </div>

  {#each [
    ['track.autoSyncProgressFromTrackers', 'Importar progresso automaticamente dos rastreadores'],
    ['track.autoUpdateMangaSync', 'Sincronizar progresso após ler capítulo'],
    ['track.ranobedbSyncList', 'RanobeDB (novels): sincronizar lista'],
    ['track.ranobedbMarkRead', 'RanobeDB (novels): marcar capítulos lidos'],
    ['track.novellistSyncList', 'NovelList (novels): sincronizar lista'],
    ['track.novellistMarkRead', 'NovelList (novels): marcar capítulos lidos'],
    ['track.novelupdatesSyncList', 'NovelUpdates (novels): sincronizar lista'],
    ['track.novelupdatesMarkRead', 'NovelUpdates (novels): marcar capítulos lidos'],
    ['track.novelupdatesUseCustomList', 'NovelUpdates: mapeamento personalizado de listas'],
  ] as [key, label]}
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">{label}</span></div>
      <button type="button" aria-label={label} class="nox-switch" class:on={prefs[key]} onclick={() => save(key, !prefs[key])}></button>
    </div>
  {/each}

  {#if prefs['track.novelupdatesUseCustomList']}
    <label style="font-size:13px;color:var(--text-dim)">Mapeamento NovelUpdates (JSON)
      <textarea class="nox-textarea" rows="2" style="width:100%;margin-top:4px" bind:value={nuMappingDraft} placeholder={`{"0":"1","1":"2"}`} onblur={saveNuCustomListMapping}></textarea>
      {#if nuMappingError}
        <span style="color:var(--danger, #f87171);font-size:12px">{nuMappingError}</span>
      {/if}
    </label>
  {/if}
</div>
