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

  const displayServices = $derived(
    catalog.length > 0
      ? catalog
      : trackerServices.map((s) => ({ ...s, mediaTypes: [], authKind: 'token', oauthHint: '' }))
  );

  onMount(() => {
    invoke<CatalogItem[]>('tracker_list_catalog').then((c) => (catalog = c)).catch(() => {});
    invoke<Record<string, string>>('get_all_app_settings')
      .then((all) => {
        const next = { ...prefs };
        for (const k of Object.keys(next)) {
          if (all[k] !== undefined) {
            try { next[k] = JSON.parse(all[k]); } catch {}
          }
        }
        prefs = next;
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

  async function save(key: string, val: any) {
    prefs = { ...prefs, [key]: val };
    try {
      await invoke('set_app_setting', { key, valueJson: JSON.stringify(val) });
      window.dispatchEvent(new CustomEvent('nox-tracking-pref-changed', { detail: { key, value: val } }));
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro salvando preferência de rastreamento.', 'err');
    }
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
          {svc.desc}{svc.oauthHint ? ` • ${svc.oauthHint}` : ''}{acc?.connected ? ` • Conectado${acc.username ? ` como ${acc.username}` : ''}` : ''}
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
        <button type="button" class="btn btn-accent btn-sm" onclick={async () => {
          if (!tokenModal) return;
          await invoke('save_tracker_account', {
            serviceId: tokenModal.id,
            serviceName: tokenModal.name,
            username: tokenModal.username,
            token: tokenModal.token || null,
          });
          onNotify(`${tokenModal.name} conectado localmente!`, 'ok');
          tokenModal = null;
          await onReloadTrackers();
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
      <textarea class="nox-textarea" rows="2" style="width:100%;margin-top:4px" value={prefs['track.novelupdatesCustomListMapping']} onblur={(e) => save('track.novelupdatesCustomListMapping', (e.currentTarget as HTMLTextAreaElement).value)}></textarea>
    </label>
  {/if}
</div>
