<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { onMount } from 'svelte';
  import NoxSelect from '../ui/NoxSelect.svelte';

  let {
    t,
    discordShieldNsfw,
    onDiscordShieldChange,
    onNotify,
  }: {
    t: Record<string, string>;
    discordShieldNsfw: boolean;
    onDiscordShieldChange: (v: boolean) => void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  } = $props();

  let prefs = $state<Record<string, any>>({
    'discord.enabled': false,
    'discord.presenceStyle': 'NOX_SIGNATURE',
    'discord.coverBackdropStyle': 'AMBIENT_BLUR',
    'discord.showManga': true,
    'discord.showAnime': true,
    'discord.showNovel': true,
    'discord.showAppNavigation': true,
    'discord.showCover': true,
    'discord.showProgress': true,
    'discord.hideNsfw': true,
    'discord.hideInIncognito': true,
    'discord.freezeTimerOnPause': true,
    'discord.nsfwProtectionMode': 'HIDE_COMPLETELY',
    'discord.customMessage': '',
    'discord.applicationId': '',
    'discord.companionEndpointUrl': '',
    'discord.avatarUrl': '',
    'discord.nsfwWorkOverridesJson': '{}',
    'discord.accountsJson': '[]',
    'discord.showTimestamp': true,
    'discord.showButtons': true,
    'discord.showSource': false,
    'discord.idleText': 'Navegando no Project Nox',
    'discord.useCustomAssets': false,
    'discord.username': '',
    'discord.status': 1,
    'discord.useChapterTitles': false,
    'discord.showTitle': true,
  });

  let ipcStatus = $state<'checking' | 'available' | 'unavailable' | 'error'>('checking');
  let customMessageDraft = $state('');
  let idleTextDraft = $state('Navegando no Project Nox');
  let usernameDraft = $state('');
  let appIdDraft = $state('');
  let avatarUrlDraft = $state('');
  let avatarUrlError = $state('');
  let companionUrlDraft = $state('');
  let companionUrlError = $state('');
  let nsfwOverridesDraft = $state('{}');
  let nsfwOverridesError = $state('');
  let accountsDraft = $state('[]');
  let accountsError = $state('');

  const parsedAccounts = $derived.by(() => {
    try {
      const parsed = JSON.parse(prefs['discord.accountsJson'] || '[]');
      return Array.isArray(parsed) ? parsed : [];
    } catch {
      return [];
    }
  });

  const validPreviewAvatar = $derived.by(() => {
    const raw = String(prefs['discord.avatarUrl'] || '').trim();
    if (!raw) return '';
    try {
      const u = new URL(raw);
      return u.protocol === 'https:' ? u.toString() : '';
    } catch {
      return '';
    }
  });

  function normalizeNsfwMode(raw: unknown): string {
    const upper = String(raw || '').trim().toUpperCase();
    if (upper === 'MASK_TITLE' || upper === 'BLUR_COVER') return 'MASK_TITLE';
    if (upper === 'SHOW_SAFE_LABEL' || upper === 'GENERIC_STATUS' || upper === 'GENERIC_SAFE') return 'SHOW_SAFE_LABEL';
    return 'HIDE_COMPLETELY';
  }

  function sanitizeCustomMessageInput(raw: string): string {
    return raw.replace(/[\u0000-\u001f\u007f]/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 128);
  }

  function validateHttpUrl(raw: string, allowEmpty = true): string | null {
    const trimmed = raw.trim();
    if (!trimmed) return allowEmpty ? '' : 'Informe uma URL válida.';
    try {
      const u = new URL(trimmed);
      if (u.protocol !== 'https:' && u.protocol !== 'http:') {
        return 'Use apenas http:// ou https://.';
      }
      return null;
    } catch {
      return 'URL inválida.';
    }
  }

  async function probeDiscordIpc() {
    ipcStatus = 'checking';
    try {
      const res = await invoke<{ ipcAvailable?: boolean; ipcStatus?: string }>('discord_update_presence', {
        appId: '',
        payload: {
          state: '',
          details: '',
          isNsfw: false,
          shieldNsfw: Boolean(prefs['discord.hideNsfw']),
          mediaVerb: 'Navegando',
        },
      });
      ipcStatus = res?.ipcAvailable ? 'available' : 'unavailable';
    } catch {
      ipcStatus = 'error';
    }
  }

  onMount(async () => {
    try {
      const all = await invoke<Record<string, string>>('get_all_app_settings');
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
      next['discord.nsfwProtectionMode'] = normalizeNsfwMode(next['discord.nsfwProtectionMode']);
      prefs = next;
      customMessageDraft = String(next['discord.customMessage'] || '');
      idleTextDraft = String(next['discord.idleText'] || 'Navegando no Project Nox');
      usernameDraft = String(next['discord.username'] || '');
      appIdDraft = String(next['discord.applicationId'] || '');
      avatarUrlDraft = String(next['discord.avatarUrl'] || '');
      companionUrlDraft = String(next['discord.companionEndpointUrl'] || '');
      nsfwOverridesDraft =
        typeof next['discord.nsfwWorkOverridesJson'] === 'string'
          ? next['discord.nsfwWorkOverridesJson']
          : JSON.stringify(next['discord.nsfwWorkOverridesJson'] || {});
      accountsDraft =
        typeof next['discord.accountsJson'] === 'string'
          ? next['discord.accountsJson']
          : JSON.stringify(next['discord.accountsJson'] || []);
    } catch {}
    await probeDiscordIpc();
  });

  async function save(key: string, val: any): Promise<boolean> {
    const prev = prefs[key];
    prefs = { ...prefs, [key]: val };
    try {
      await invoke('set_app_setting', { key, valueJson: JSON.stringify(val) });
      if (key === 'discord.hideNsfw') onDiscordShieldChange(Boolean(val));
      window.dispatchEvent(new CustomEvent('nox-discord-pref-changed', { detail: { key, value: val } }));
      return true;
    } catch (e) {
      prefs = { ...prefs, [key]: prev };
      onNotify(typeof e === 'string' ? e : 'Erro ao salvar preferência do Discord.', 'err');
      return false;
    }
  }

  async function saveCustomMessage() {
    const clean = sanitizeCustomMessageInput(customMessageDraft);
    customMessageDraft = clean;
    await save('discord.customMessage', clean);
  }

  async function saveAvatarUrl() {
    const trimmed = avatarUrlDraft.trim();
    const err = validateHttpUrl(trimmed, true);
    if (err) {
      avatarUrlError = err;
      onNotify(`Avatar URL inválida: ${err}`, 'err');
      return;
    }
    avatarUrlError = '';
    avatarUrlDraft = trimmed;
    await save('discord.avatarUrl', trimmed);
  }

  async function saveCompanionUrl() {
    const trimmed = companionUrlDraft.trim();
    const err = validateHttpUrl(trimmed, true);
    if (err) {
      companionUrlError = err;
      onNotify(`Companion URL inválida: ${err}`, 'err');
      return;
    }
    companionUrlError = '';
    companionUrlDraft = trimmed;
    await save('discord.companionEndpointUrl', trimmed);
  }

  async function saveNsfwOverrides() {
    const raw = nsfwOverridesDraft.trim() || '{}';
    try {
      const parsed = JSON.parse(raw);
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        nsfwOverridesError = 'Informe um objeto JSON válido (ex.: {"obra:1": true}).';
        onNotify(nsfwOverridesError, 'err');
        return;
      }
      const normalized = JSON.stringify(parsed);
      nsfwOverridesError = '';
      nsfwOverridesDraft = normalized;
      await save('discord.nsfwWorkOverridesJson', normalized);
    } catch {
      nsfwOverridesError = 'JSON inválido em exceções +18.';
      onNotify(nsfwOverridesError, 'err');
    }
  }

  async function saveAccountsJson() {
    const raw = accountsDraft.trim() || '[]';
    try {
      const parsed = JSON.parse(raw);
      if (!Array.isArray(parsed)) {
        accountsError = 'Informe um array JSON válido (ex.: [{"id":"1","username":"usuario"}]).';
        onNotify(accountsError, 'err');
        return;
      }
      const normalized = JSON.stringify(parsed);
      accountsError = '';
      accountsDraft = normalized;
      await save('discord.accountsJson', normalized);
    } catch {
      accountsError = 'JSON inválido na lista de contas Discord.';
      onNotify(accountsError, 'err');
    }
  }
</script>

<div class="surface-card settings-section-card">
  <div class="pref-row" style="gap:12px;flex-wrap:wrap">
    <div class="pref-copy">
      <span class="pref-title">Status local do Discord IPC</span>
      <span class="pref-sub">
        {#if ipcStatus === 'checking'}
          Verificando socket local discord-ipc...
        {:else if ipcStatus === 'available'}
          Socket discord-ipc detectado localmente.{prefs['discord.enabled'] && String(prefs['discord.applicationId'] || '').trim() ? ' Pronto para enviar presença sanitizada.' : ' Ative o Rich Presence e informe um Application ID para enviar atividade.'}
        {:else if ipcStatus === 'unavailable'}
          Discord desktop IPC não está em execução neste dispositivo (nenhuma presença sendo enviada).
        {:else}
          Não foi possível consultar o IPC do Discord neste ambiente.
        {/if}
      </span>
    </div>
    <button type="button" class="btn btn-tonal btn-sm" onclick={probeDiscordIpc}>Verificar IPC</button>
  </div>

  <div class="pref-divider"></div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Ativar Discord Rich Presence</span>
      <span class="pref-sub">Exibe Lendo, Assistindo ou Navegando quando o Discord desktop está aberto</span>
    </div>
    <button type="button" aria-label="Ativar Discord Rich Presence" class="nox-switch" class:on={prefs['discord.enabled']} onclick={() => save('discord.enabled', !prefs['discord.enabled'])}></button>
  </div>

  <div class="pref-divider"></div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">{t.nsfwShield}</span>
      <span class="pref-sub">Oculta título e capa de obras +18 no Discord</span>
    </div>
    <button type="button" aria-label={t.nsfwShield} class="nox-switch" class:on={discordShieldNsfw} onclick={() => save('discord.hideNsfw', !discordShieldNsfw)}></button>
  </div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Modo de proteção +18</span>
      <span class="pref-sub">Escolha como ocultar obras adultas</span>
    </div>
    <NoxSelect
      value={prefs['discord.nsfwProtectionMode']}
      options={[
        { value: 'HIDE_COMPLETELY', label: 'Ocultar completamente' },
        { value: 'MASK_TITLE', label: 'Mascarar título e capa' },
        { value: 'SHOW_SAFE_LABEL', label: 'Rótulo seguro genérico' },
      ]}
      onchange={(v) => save('discord.nsfwProtectionMode', normalizeNsfwMode(v))}
    />
  </div>

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Ocultar no modo anônimo</span></div>
    <button type="button" aria-label="Ocultar no modo anônimo" class="nox-switch" class:on={prefs['discord.hideInIncognito']} onclick={() => save('discord.hideInIncognito', !prefs['discord.hideInIncognito'])}></button>
  </div>

  <div class="pref-divider"></div>

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Estilo da presença</span></div>
    <NoxSelect
      value={prefs['discord.presenceStyle']}
      options={[
        { value: 'NOX_SIGNATURE', label: 'Assinatura Nox' },
        { value: 'MINIMAL', label: 'Minimalista' },
        { value: 'DETAILED', label: 'Detalhado' },
      ]}
      onchange={(v) => save('discord.presenceStyle', String(v))}
    />
  </div>

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Fundo da capa</span></div>
    <NoxSelect
      value={prefs['discord.coverBackdropStyle']}
      options={[
        { value: 'AMBIENT_BLUR', label: 'Desfoque ambiente' },
        { value: 'DARK_SOLID', label: 'Preto sólido' },
        { value: 'PURPLE_GLOW', label: 'Brilho Obsidian Purple' },
      ]}
      onchange={(v) => save('discord.coverBackdropStyle', String(v))}
    />
  </div>

  {#each [
    ['discord.showManga', 'Mostrar leitura de Mangás'],
    ['discord.showAnime', 'Mostrar reprodução de Animes'],
    ['discord.showNovel', 'Mostrar leitura de Light Novels'],
    ['discord.showAppNavigation', 'Mostrar estado "Navegando"'],
    ['discord.showCover', 'Exibir capa da obra'],
    ['discord.showTitle', 'Exibir título da obra'],
    ['discord.useChapterTitles', 'Usar título completo do capítulo/episódio'],
    ['discord.showProgress', 'Exibir capítulo/episódio atual'],
    ['discord.showTimestamp', 'Exibir tempo decorrido'],
    ['discord.freezeTimerOnPause', 'Pausar temporizador ao pausar vídeo'],
    ['discord.showButtons', 'Exibir botões do Project Nox'],
    ['discord.showSource', 'Exibir nome da fonte'],
    ['discord.useCustomAssets', 'Usar assets personalizados'],
  ] as [key, label]}
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">{label}</span></div>
      <button type="button" aria-label={label} class="nox-switch" class:on={prefs[key]} onclick={() => save(key, !prefs[key])}></button>
    </div>
  {/each}

  <div class="pref-divider"></div>

  <div style="display:flex;flex-direction:column;gap:8px">
    <label style="font-size:13px;color:var(--text-dim)">Mensagem personalizada ({customMessageDraft.length}/128)
      <input class="nox-input" style="width:100%;margin-top:4px" maxlength="128" bind:value={customMessageDraft} placeholder="Opcional (links e menções @everyone são sanitizados)" onblur={saveCustomMessage} />
    </label>
    <label style="font-size:13px;color:var(--text-dim)">Texto ao navegar
      <input class="nox-input" style="width:100%;margin-top:4px" bind:value={idleTextDraft} onblur={() => save('discord.idleText', idleTextDraft.trim() || 'Navegando no Project Nox')} />
    </label>
    <div class="pref-row" style="padding:4px 0">
      <div class="pref-copy"><span class="pref-title">Status de presença</span></div>
      <NoxSelect
        value={Number(prefs['discord.status'] ?? 1)}
        options={[
          { value: 1, label: 'Online' },
          { value: 0, label: 'Ausente' },
          { value: -1, label: 'Não perturbe' },
        ]}
        onchange={(v) => save('discord.status', Number(v))}
      />
    </div>
    <label style="font-size:13px;color:var(--text-dim)">Nome de usuário Discord exibido (opcional)
      <input class="nox-input" style="width:100%;margin-top:4px" bind:value={usernameDraft} placeholder="@usuario" onblur={() => save('discord.username', usernameDraft.trim())} />
    </label>
    <label style="font-size:13px;color:var(--text-dim)">Application ID (avançado)
      <input class="nox-input" style="width:100%;margin-top:4px" bind:value={appIdDraft} placeholder="ID da aplicação Discord" onblur={() => save('discord.applicationId', appIdDraft.trim())} />
    </label>
    <label style="font-size:13px;color:var(--text-dim)">Avatar URL do perfil Discord (opcional)
      <div style="display:flex;gap:8px;align-items:center;margin-top:4px">
        {#if validPreviewAvatar}
          <img src={validPreviewAvatar} alt="Avatar Discord" style="width:32px;height:32px;border-radius:999px;object-fit:cover;flex-shrink:0" />
        {/if}
        <input class="nox-input" style="width:100%" bind:value={avatarUrlDraft} placeholder="https://cdn.discordapp.com/avatars/..." onblur={saveAvatarUrl} />
      </div>
      {#if avatarUrlError}
        <span style="color:var(--danger, #f87171);font-size:12px">{avatarUrlError}</span>
      {/if}
    </label>
    <label style="font-size:13px;color:var(--text-dim)">Companion Endpoint URL (opcional)
      <input class="nox-input" style="width:100%;margin-top:4px" bind:value={companionUrlDraft} placeholder="http://127.0.0.1:..." onblur={saveCompanionUrl} />
      {#if companionUrlError}
        <span style="color:var(--danger, #f87171);font-size:12px">{companionUrlError}</span>
      {/if}
    </label>
    <label style="font-size:13px;color:var(--text-dim)">Contas Discord locais (JSON — {parsedAccounts.length === 0 ? 'nenhuma conta' : `${parsedAccounts.length} conta(s)`})
      {#if parsedAccounts.length > 0}
        <div style="display:flex;flex-wrap:wrap;gap:6px;margin-top:4px">
          {#each parsedAccounts as acc, idx (acc?.id ?? idx)}
            <span class="chip">{String(acc?.username || acc?.name || acc?.id || `Conta ${idx + 1}`)}</span>
          {/each}
        </div>
      {/if}
      <textarea class="nox-textarea" rows="2" style="width:100%;margin-top:4px" bind:value={accountsDraft} placeholder="[]" onblur={saveAccountsJson}></textarea>
      {#if accountsError}
        <span style="color:var(--danger, #f87171);font-size:12px">{accountsError}</span>
      {/if}
    </label>
    <label style="font-size:13px;color:var(--text-dim)">Exceções +18 por obra (JSON)
      <textarea class="nox-textarea" rows="2" style="width:100%;margin-top:4px" bind:value={nsfwOverridesDraft} placeholder={`{"fonte:id": true}`} onblur={saveNsfwOverrides}></textarea>
      {#if nsfwOverridesError}
        <span style="color:var(--danger, #f87171);font-size:12px">{nsfwOverridesError}</span>
      {/if}
    </label>
  </div>
</div>