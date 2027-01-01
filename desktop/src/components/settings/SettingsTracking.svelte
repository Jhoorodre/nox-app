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

  const OAUTH_SERVICES = new Set([
    'anilist',
    'mal',
    'bangumi',
    'shikimori',
    'comick',
    'mangabaka',
    'hikka',
  ]);
  const CREDENTIAL_SERVICES = new Set(['kitsu', 'mangaupdates']);
  const SESSION_URLS: Record<string, string> = {
    ranobedb: 'https://ranobedb.org/login',
    novellist: 'https://www.novellist.co/login',
    novelupdates: 'https://www.novelupdates.com/login/',
  };
  const SESSION_HINTS: Record<string, string> = {
    ranobedb: 'Faça login no site e cole o valor do cookie auth_session (ou o header Cookie completo).',
    novellist: 'Faça login no site e cole o token Bearer da sua sessão.',
    novelupdates: 'Faça login no site e cole o header Cookie completo da sua sessão.',
  };
  const SERVER_PLACEHOLDERS: Record<string, string> = {
    komga: 'http://localhost:25600',
    kavita: 'http://localhost:5000',
    suwayomi: 'http://localhost:4567',
  };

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
  let oauthPending = $state<{
    id: string;
    name: string;
    instructions: string;
    authorizeUrl: string;
    rawInput: string;
  } | null>(null);
  let credModal = $state<{ id: string; name: string; username: string; password: string } | null>(null);
  let sessionModal = $state<{ id: string; name: string; username: string; token: string } | null>(null);
  let serverModal = $state<{
    id: string;
    name: string;
    serverUrl: string;
    username: string;
    secret: string;
  } | null>(null);
  let busy = $state(false);
  let connectingId = $state<string | null>(null);
  let prefs = $state<Record<string, any>>({
    'track.autoUpdateOnMarkRead': 'ALWAYS',
    'track.autoSyncProgressFromTrackers': true,
    'track.chapterSyncWatermarks': '{}',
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

  const watermarkCount = $derived.by(() => {
    try {
      const raw = prefs['track.chapterSyncWatermarks'];
      const obj = typeof raw === 'string' ? JSON.parse(raw || '{}') : raw;
      return obj && typeof obj === 'object' && !Array.isArray(obj) ? Object.keys(obj).length : 0;
    } catch {
      return 0;
    }
  });

  const ANILIST_SCORE_TYPES = new Set(['POINT_10', 'POINT_10_DECIMAL', 'POINT_100', 'POINT_5', 'POINT_3']);
  const MANGABAKA_SCORE_TYPES = new Set(['STEP_1', 'STEP_0_5', 'PERCENT']);

  const displayServices = $derived(
    catalog.length > 0
      ? catalog
      : trackerServices.map((s) => ({ ...s, mediaTypes: [], authKind: 'token', oauthHint: '' }))
  );

  const SERVICE_BADGES: Record<string, { code: string; color: string }> = {
    mal: { code: 'MAL', color: '#2e51a2' },
    anilist: { code: 'AL', color: '#02a9ff' },
    kitsu: { code: 'KT', color: '#f75239' },
    mangaupdates: { code: 'MU', color: '#d97706' },
    shikimori: { code: 'SH', color: '#3b82f6' },
    bangumi: { code: 'BG', color: '#f09199' },
    mangabaka: { code: 'MB', color: '#9333ea' },
    hikka: { code: 'HK', color: '#ec4899' },
    ranobedb: { code: 'RN', color: '#10b981' },
    novellist: { code: 'NL', color: '#14b8a6' },
    novelupdates: { code: 'NU', color: '#6366f1' },
    comick: { code: 'CK', color: '#0ea5e9' },
    komga: { code: 'KG', color: '#22c55e' },
    kavita: { code: 'KV', color: '#06b6d4' },
    suwayomi: { code: 'SW', color: '#8b5cf6' },
  };

  function serviceBadge(id: string) {
    return SERVICE_BADGES[id] || { code: id.slice(0, 2).toUpperCase(), color: '#7e22ce' };
  }

  function closeAllModals() {
    oauthPending = null;
    credModal = null;
    sessionModal = null;
    serverModal = null;
  }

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
    invoke<CatalogItem[]>('tracker_list_catalog').then((c) => { if (Array.isArray(c)) catalog = c; }).catch(() => {});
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
        if (typeof next['track.chapterSyncWatermarks'] !== 'string') {
          try {
            next['track.chapterSyncWatermarks'] = JSON.stringify(next['track.chapterSyncWatermarks'] ?? {});
          } catch {
            next['track.chapterSyncWatermarks'] = '{}';
          }
        }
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

  function isOAuthService(svc: CatalogItem): boolean {
    return OAUTH_SERVICES.has(svc.id) || svc.authKind.startsWith('oauth_');
  }

  async function openExternal(url: string, label: string) {
    try {
      await invoke('open_external_url', { url });
      onNotify(`${label} aberto no navegador.`, 'ok');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Não foi possível abrir o navegador.', 'err');
    }
  }

  async function startConnect(svc: CatalogItem) {
    closeAllModals();

    if (isOAuthService(svc)) {
      busy = true;
      connectingId = svc.id;
      try {
        if (svc.id === 'anilist' || svc.id === 'mal') {
          try {
            await invoke<any>('tracker_start_webview_oauth', { serviceId: svc.id });
            onNotify(`Janela de login de ${svc.name} aberta. Ao autorizar, a conexão será concluída automaticamente.`, 'ok');
            return;
          } catch {
            // Fall through cleanly to system browser + loopback + paste-token fallback.
          }
        }
        const res = await invoke<any>('tracker_start_oauth', { serviceId: svc.id });
        oauthPending = {
          id: svc.id,
          name: svc.name,
          instructions: res.instructions || 'Autorize no navegador e cole a URL de retorno ou token abaixo.',
          authorizeUrl: res.authorizeUrl || '',
          rawInput: '',
        };
        onNotify(
          res.browserOpened
            ? `Navegador aberto para conectar ${svc.name}.`
            : `Abra o link copiado para conectar ${svc.name}.`,
          'ok'
        );
      } catch (e) {
        onNotify(typeof e === 'string' ? e : `Falha iniciando conexão com ${svc.name}.`, 'err');
      } finally {
        busy = false;
        connectingId = null;
      }
      return;
    }

    if (CREDENTIAL_SERVICES.has(svc.id) || svc.authKind === 'credentials') {
      credModal = { id: svc.id, name: svc.name, username: '', password: '' };
      return;
    }

    if (svc.authKind === 'enhanced' || ['komga', 'kavita', 'suwayomi'].includes(svc.id)) {
      const existing = trackerFor(svc.id);
      serverModal = {
        id: svc.id,
        name: svc.name,
        serverUrl: existing?.username?.startsWith('http') ? existing.username : '',
        username: '',
        secret: '',
      };
      return;
    }

    sessionModal = { id: svc.id, name: svc.name, username: '', token: '' };
  }

  async function disconnect(svc: CatalogItem) {
    busy = true;
    try {
      await invoke('disconnect_tracker_account', { serviceId: svc.id });
      await onReloadTrackers();
      onNotify(`${svc.name} desconectado.`, 'ok');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : `Erro ao desconectar ${svc.name}.`, 'err');
    } finally {
      busy = false;
    }
  }

  async function submitOAuthFallback() {
    if (!oauthPending || !oauthPending.rawInput.trim()) return;
    busy = true;
    try {
      const res = await invoke<any>('tracker_complete_token', {
        serviceId: oauthPending.id,
        serviceName: oauthPending.name,
        rawInput: oauthPending.rawInput.trim(),
        usernameHint: null,
      });
      onNotify(
        `${res.serviceName} conectado${res.username ? ` como ${res.username}` : ''}${res.verified ? ' (verificado)' : ''}!`,
        'ok'
      );
      oauthPending = null;
      await onReloadTrackers();
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Token ou URL de retorno inválido.', 'err');
    } finally {
      busy = false;
    }
  }

  async function submitCredentials() {
    if (!credModal || !credModal.username.trim() || !credModal.password) return;
    busy = true;
    try {
      const res = await invoke<any>('tracker_login_credentials', {
        serviceId: credModal.id,
        username: credModal.username.trim(),
        password: credModal.password,
      });
      onNotify(`${res.serviceName} conectado como ${res.username}!`, 'ok');
      credModal = null;
      await onReloadTrackers();
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Falha no login.', 'err');
    } finally {
      busy = false;
    }
  }

  async function submitSession() {
    if (!sessionModal || !sessionModal.token.trim()) return;
    busy = true;
    try {
      const res = await invoke<any>('tracker_complete_token', {
        serviceId: sessionModal.id,
        serviceName: sessionModal.name,
        rawInput: sessionModal.token.trim(),
        usernameHint: sessionModal.username.trim() || 'Sessão ativa',
      });
      onNotify(`${res.serviceName} conectado com sucesso!`, 'ok');
      sessionModal = null;
      await onReloadTrackers();
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao salvar sessão do rastreador.', 'err');
    } finally {
      busy = false;
    }
  }

  async function submitServer() {
    if (!serverModal) return;
    const url = serverModal.serverUrl.trim().replace(/\/+$/, '');
    if (!/^https?:\/\//i.test(url)) {
      onNotify('A URL do servidor deve começar com http:// ou https://.', 'err');
      return;
    }
    if (serverModal.id !== 'suwayomi' && !serverModal.secret.trim()) {
      onNotify(`Informe a senha ou API key para ${serverModal.name}.`, 'err');
      return;
    }
    busy = true;
    try {
      const payload = JSON.stringify({
        serverUrl: url,
        username: serverModal.username.trim(),
        secret: serverModal.secret.trim(),
      });
      const res = await invoke<any>('tracker_complete_token', {
        serviceId: serverModal.id,
        serviceName: serverModal.name,
        rawInput: payload,
        usernameHint: url,
      });
      onNotify(`${res.serviceName} configurado em ${url}.`, 'ok');
      serverModal = null;
      await onReloadTrackers();
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao salvar servidor.', 'err');
    } finally {
      busy = false;
    }
  }
</script>

<div class="surface-card settings-section-card">
  <div style="font-weight:700">Sincronização automática</div>
  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Sincronizar progresso após ler capítulo</span>
      <span class="pref-sub">Envia automaticamente o último capítulo/episódio aos serviços conectados</span>
    </div>
    <button role="switch" aria-checked={prefs['track.autoUpdateMangaSync']} type="button" aria-label="Sincronizar progresso após ler capítulo" class="nox-switch" class:on={prefs['track.autoUpdateMangaSync']} onclick={() => save('track.autoUpdateMangaSync', !prefs['track.autoUpdateMangaSync'])}></button>
  </div>
  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Atualizar ao marcar como lido</span></div>
    <NoxSelect
      value={prefs['track.autoUpdateOnMarkRead']}
      options={[{ value: 'ALWAYS', label: 'Sempre' }, { value: 'ASK', label: 'Perguntar' }, { value: 'NEVER', label: 'Nunca' }]}
      onchange={(v) => save('track.autoUpdateOnMarkRead', String(v))}
    />
  </div>
  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Importar progresso automaticamente dos rastreadores</span>
      <span class="pref-sub">Mantém capítulos lidos sincronizados entre seus serviços</span>
    </div>
    <button role="switch" aria-checked={prefs['track.autoSyncProgressFromTrackers']} type="button" aria-label="Importar progresso automaticamente dos rastreadores" class="nox-switch" class:on={prefs['track.autoSyncProgressFromTrackers']} onclick={() => save('track.autoSyncProgressFromTrackers', !prefs['track.autoSyncProgressFromTrackers'])}></button>
  </div>

  <div class="pref-divider"></div>
  <p class="setting-sub" style="margin:0">
    Conecte suas contas ({displayServices.length} serviços disponíveis). Tokens, cookies e credenciais ficam cifrados apenas neste dispositivo.
  </p>

  <div class="tracker-list">
    {#each displayServices as svc (svc.id)}
      {@const acc = trackerFor(svc.id)}
      {@const connected = Boolean(acc?.connected)}
      {@const badge = serviceBadge(svc.id)}
      <div class="tracker-row" class:is-connected={connected}>
        <div class="tracker-badge" style={`background:${badge.color}`}>{badge.code}</div>
        <div class="tracker-row-info">
          <div class="tracker-row-head">
            <strong>{svc.name}</strong>
            <span class="status-pill" class:ok={connected}>
              {connected ? 'Conectado' : 'Não conectado'}
            </span>
          </div>
          <div class="setting-sub">
            {svc.desc}{svc.oauthHint ? ` • ${svc.oauthHint}` : ''}{connected && acc?.username ? ` • ${acc.username}` : ''}
          </div>
        </div>
        <div class="tracker-row-actions">
          {#if connected}
            <button
              type="button"
              class="btn btn-tonal btn-sm"
              disabled={busy}
              onclick={() => startConnect(svc)}
            >Reconectar</button>
            <button
              type="button"
              class="btn btn-danger btn-sm"
              disabled={busy}
              onclick={() => disconnect(svc)}
            >Desconectar</button>
          {:else}
            <button
              type="button"
              class="btn btn-primary btn-sm"
              disabled={busy}
              onclick={() => startConnect(svc)}
            >
              {#if connectingId === svc.id}
                Abrindo...
              {:else if isOAuthService(svc)}
                Conectar pelo navegador
              {:else}
                Conectar
              {/if}
            </button>
          {/if}
        </div>
      </div>
    {/each}
  </div>

  {#if oauthPending}
    <div class="tracker-panel">
      <div class="tracker-panel-head">
        <strong>Autorizando {oauthPending.name} pelo navegador</strong>
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (oauthPending = null)}>Fechar</button>
      </div>
      <div class="setting-sub">{oauthPending.instructions}</div>
      <div class="tracker-btn-row">
        <button
          type="button"
          class="btn btn-tonal btn-sm"
          disabled={!oauthPending.authorizeUrl}
          onclick={() => openExternal(oauthPending!.authorizeUrl, oauthPending!.name)}
        >Abrir navegador novamente</button>
        <button
          type="button"
          class="btn btn-ghost btn-sm"
          disabled={!oauthPending.authorizeUrl}
          onclick={() => {
            navigator.clipboard?.writeText(oauthPending!.authorizeUrl);
            onNotify('Link copiado!', 'ok');
          }}
        >Copiar link</button>
      </div>
      <input
        class="nox-input"
        placeholder="Cole a URL de retorno (#access_token=... / ?code=...) ou token"
        bind:value={oauthPending.rawInput}
        onkeydown={(e) => e.key === 'Enter' && submitOAuthFallback()}
      />
      <div class="tracker-panel-foot">
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (oauthPending = null)}>Cancelar</button>
        <button
          type="button"
          class="btn btn-accent btn-sm"
          disabled={busy || !oauthPending.rawInput.trim()}
          onclick={submitOAuthFallback}
        >{busy ? 'Validando...' : 'Validar e conectar'}</button>
      </div>
    </div>
  {/if}

  {#if credModal}
    <div class="tracker-panel">
      <div class="tracker-panel-head">
        <strong>Entrar em {credModal.name}</strong>
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (credModal = null)}>Fechar</button>
      </div>
      <input class="nox-input" placeholder="E-mail ou usuário" bind:value={credModal.username} />
      <input
        class="nox-input"
        type="password"
        placeholder="Senha"
        bind:value={credModal.password}
        onkeydown={(e) => e.key === 'Enter' && submitCredentials()}
      />
      <div class="tracker-panel-foot">
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (credModal = null)}>Cancelar</button>
        <button
          type="button"
          class="btn btn-accent btn-sm"
          disabled={busy || !credModal.username.trim() || !credModal.password}
          onclick={submitCredentials}
        >{busy ? 'Entrando...' : 'Entrar'}</button>
      </div>
    </div>
  {/if}

  {#if sessionModal}
    <div class="tracker-panel">
      <div class="tracker-panel-head">
        <strong>Conectar {sessionModal.name}</strong>
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (sessionModal = null)}>Fechar</button>
      </div>
      <div class="setting-sub">
        {SESSION_HINTS[sessionModal.id] || 'Informe o token ou cookie de sessão do serviço.'}
      </div>
      {#if SESSION_URLS[sessionModal.id]}
        <div class="tracker-btn-row">
          <button
            type="button"
            class="btn btn-tonal btn-sm"
            onclick={() => openExternal(SESSION_URLS[sessionModal!.id], sessionModal!.name)}
          >Abrir site no navegador</button>
        </div>
      {/if}
      <input class="nox-input" placeholder="Rótulo / usuário (opcional)" bind:value={sessionModal.username} />
      <input
        class="nox-input"
        type="password"
        placeholder="Token Bearer ou Cookie de sessão"
        bind:value={sessionModal.token}
        onkeydown={(e) => e.key === 'Enter' && submitSession()}
      />
      <div class="tracker-panel-foot">
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (sessionModal = null)}>Cancelar</button>
        <button
          type="button"
          class="btn btn-accent btn-sm"
          disabled={busy || !sessionModal.token.trim()}
          onclick={submitSession}
        >{busy ? 'Salvando...' : 'Salvar sessão'}</button>
      </div>
    </div>
  {/if}

  {#if serverModal}
    <div class="tracker-panel">
      <div class="tracker-panel-head">
        <strong>Configurar servidor {serverModal.name}</strong>
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (serverModal = null)}>Fechar</button>
      </div>
      <input
        class="nox-input"
        placeholder={`URL do servidor (ex.: ${SERVER_PLACEHOLDERS[serverModal.id] || 'http://localhost:8080'})`}
        bind:value={serverModal.serverUrl}
      />
      <input
        class="nox-input"
        placeholder={serverModal.id === 'kavita' ? 'Usuário (opcional)' : 'Usuário / E-mail (opcional se usar API key)'}
        bind:value={serverModal.username}
      />
      <input
        class="nox-input"
        type="password"
        placeholder={serverModal.id === 'kavita'
          ? 'API key do Kavita'
          : serverModal.id === 'suwayomi'
            ? 'Senha / token (opcional para instância local)'
            : 'Senha ou API key'}
        bind:value={serverModal.secret}
        onkeydown={(e) => e.key === 'Enter' && submitServer()}
      />
      <div class="tracker-panel-foot">
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (serverModal = null)}>Cancelar</button>
        <button
          type="button"
          class="btn btn-accent btn-sm"
          disabled={busy || !serverModal.serverUrl.trim()}
          onclick={submitServer}
        >{busy ? 'Salvando...' : 'Salvar servidor'}</button>
      </div>
    </div>
  {/if}

  <div class="pref-divider"></div>
  <div style="font-weight:700">Notas e regras específicas por serviço</div>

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
      <button role="switch" aria-checked={prefs[key]} type="button" aria-label={label} class="nox-switch" class:on={prefs[key]} onclick={() => save(key, !prefs[key])}></button>
    </div>
  {/each}

  {#if prefs['track.novelupdatesUseCustomList']}
    <label style="font-size:13px;color:var(--text-dim)">Mapeamento NovelUpdates (JSON)
      <textarea class="nox-textarea" rows="2" style="width:100%;margin-top:4px" bind:value={nuMappingDraft} placeholder={`{"0":"1","1":"2"}`} onblur={saveNuCustomListMapping}></textarea>
      {#if nuMappingError}
        <span style="color:var(--error, #fb7185);font-size:12px">{nuMappingError}</span>
      {/if}
    </label>
  {/if}

  <div class="pref-row" style="flex-wrap:wrap;gap:8px">
    <div class="pref-copy">
      <span class="pref-title">Marcadores de sincronização de capítulos</span>
      <span class="pref-sub">{watermarkCount} obra(s) com marca d'água salva para evitar retrocessos</span>
    </div>
    <button
      type="button"
      class="btn btn-ghost btn-sm"
      disabled={watermarkCount === 0}
      onclick={async () => {
        const ok = await save('track.chapterSyncWatermarks', '{}');
        if (ok) onNotify('Marcadores de sincronização zerados.', 'ok');
      }}
    >Limpar marcadores</button>
  </div>
</div>

<style>
  .tracker-list {
    display: flex;
    flex-direction: column;
    gap: 8px;
  }
  .tracker-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    padding: 11px 14px;
    border-radius: var(--radius-sm, 10px);
    background: var(--surface-container, #120a1f);
    border: 1px solid var(--outline-variant, rgba(var(--outline-rgb, 139, 116, 184), 0.24));
    flex-wrap: wrap;
    transition: border-color var(--transition-fast, 140ms), background var(--transition-fast, 140ms);
  }
  .tracker-row.is-connected {
    border-color: rgba(52, 211, 153, 0.32);
  }
  .tracker-badge {
    width: 34px;
    height: 34px;
    border-radius: 10px;
    color: #fff;
    font-size: 0.7rem;
    font-weight: 800;
    letter-spacing: 0.03em;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }
  .tracker-row-info {
    min-width: 180px;
    flex: 1;
    display: flex;
    flex-direction: column;
    gap: 2px;
  }
  .tracker-row-head {
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
  }
  .status-pill {
    font-size: 0.72rem;
    font-weight: 600;
    padding: 2px 8px;
    border-radius: var(--radius-pill, 999px);
    background: rgba(var(--outline-rgb, 139, 116, 184), 0.16);
    color: var(--text-dim, #9c8bc4);
    border: 1px solid var(--outline-variant, rgba(var(--outline-rgb, 139, 116, 184), 0.24));
  }
  .status-pill.ok {
    background: var(--ok-container, rgba(6, 78, 59, 0.55));
    color: var(--ok, #34d399);
    border-color: rgba(52, 211, 153, 0.42);
  }
  .tracker-row-actions {
    display: flex;
    gap: 6px;
    flex-wrap: wrap;
  }
  .tracker-panel {
    padding: 14px;
    border-radius: var(--radius-md, 16px);
    background: var(--surface-high, #1b122c);
    border: 1px solid var(--accent);
    display: flex;
    flex-direction: column;
    gap: 10px;
  }
  .tracker-panel-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
  }
  .tracker-btn-row {
    display: flex;
    gap: 8px;
    flex-wrap: wrap;
  }
  .tracker-panel-foot {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
  }
</style>
