<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { onMount } from 'svelte';
  import type { TrackerAccountDto } from '../../lib/types';

  let {
    trackerAccounts,
    trackerServices,
    onReloadTrackers,
    onNotify,
  }: {
    trackerAccounts: TrackerAccountDto[];
    trackerServices: Array<{ id: string; name: string; desc: string }>;
    onReloadTrackers: () => Promise<void> | void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  } = $props();

  let editingTracker = $state<{ id: string; name: string; username: string; token: string } | null>(null);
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

  onMount(async () => {
    for (const k of Object.keys(prefs)) {
      try {
        const raw = await invoke<string | null>('get_app_setting', { key: k });
        if (raw !== null && raw !== undefined) prefs[k] = JSON.parse(raw);
      } catch {}
    }
  });

  async function save(key: string, val: any) {
    prefs[key] = val;
    try {
      await invoke('set_app_setting', { key, valueJson: JSON.stringify(val) });
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro salvando preferência de rastreamento.', 'err');
    }
  }

  function trackerFor(id: string) {
    return trackerAccounts.find((a) => a.serviceId === id);
  }
</script>

<div class="surface-card settings-section-card">
  <p class="setting-sub" style="margin:0">
    Conecte suas contas de rastreamento para sincronizar progresso entre suas obras. Credenciais ficam no cofre local.
  </p>

  {#each trackerServices as svc (svc.id)}
    {@const acc = trackerFor(svc.id)}
    <div class="chapter-row">
      <div>
        <strong>{svc.name}</strong>
        <div class="setting-sub">{svc.desc}{acc?.connected ? ` • Conectado${acc.username ? ` como ${acc.username}` : ''}` : ''}</div>
      </div>
      <div style="display:flex;gap:6px">
        {#if acc?.connected}
          <button type="button" class="btn btn-danger btn-sm" onclick={async () => {
            await invoke('disconnect_tracker_account', { serviceId: svc.id });
            await onReloadTrackers();
            onNotify(`${svc.name} desconectado.`);
          }}>Desconectar</button>
        {:else}
          <button type="button" class="btn btn-primary btn-sm" onclick={() => (editingTracker = { id: svc.id, name: svc.name, username: '', token: '' })}>Conectar</button>
        {/if}
      </div>
    </div>
  {/each}

  {#if editingTracker}
    <div class="surface-card" style="padding:14px;border-color:var(--accent);display:flex;flex-direction:column;gap:10px">
      <strong>Conectar {editingTracker.name}</strong>
      <input class="nox-input" placeholder="Usuário / perfil" bind:value={editingTracker.username} />
      <input class="nox-input" type="password" placeholder="Token OAuth / API (opcional para vínculo local)" bind:value={editingTracker.token} />
      <div style="display:flex;gap:8px;justify-content:flex-end">
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => (editingTracker = null)}>Cancelar</button>
        <button type="button" class="btn btn-accent btn-sm" onclick={async () => {
          if (!editingTracker) return;
          await invoke('save_tracker_account', {
            serviceId: editingTracker.id,
            serviceName: editingTracker.name,
            username: editingTracker.username,
            token: editingTracker.token || null,
          });
          onNotify(`${editingTracker.name} conectado localmente!`);
          editingTracker = null;
          await onReloadTrackers();
        }}>Salvar</button>
      </div>
    </div>
  {/if}

  <div class="pref-divider"></div>
  <div style="font-weight:700">Sincronização automática e notas</div>

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Atualizar ao marcar como lido</span></div>
    <select class="nox-select" value={prefs['track.autoUpdateOnMarkRead']} onchange={(e) => save('track.autoUpdateOnMarkRead', (e.currentTarget as HTMLSelectElement).value)}>
      <option value="ALWAYS">Sempre</option>
      <option value="ASK">Perguntar</option>
      <option value="NEVER">Nunca</option>
    </select>
  </div>
  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Tipo de pontuação AniList</span></div>
    <select class="nox-select" value={prefs['track.anilistScoreType']} onchange={(e) => save('track.anilistScoreType', (e.currentTarget as HTMLSelectElement).value)}>
      <option value="POINT_10">0–10</option>
      <option value="POINT_10_DECIMAL">0.0–10.0</option>
      <option value="POINT_100">0–100</option>
      <option value="POINT_5">5 estrelas</option>
      <option value="POINT_3">Carinhas (3)</option>
    </select>
  </div>
  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Tipo de pontuação MangaBaka</span></div>
    <select class="nox-select" value={prefs['track.mangabakaScoreType']} onchange={(e) => save('track.mangabakaScoreType', (e.currentTarget as HTMLSelectElement).value)}>
      <option value="STEP_1">Passo 1</option>
      <option value="STEP_0_5">Passo 0.5</option>
      <option value="PERCENT">Porcentagem</option>
    </select>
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
