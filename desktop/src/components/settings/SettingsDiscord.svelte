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
  });

  onMount(async () => {
    try {
      const all = await invoke<Record<string, string>>('get_all_app_settings');
      for (const k of Object.keys(prefs)) {
        if (all[k] !== undefined) {
          try { prefs[k] = JSON.parse(all[k]); } catch {}
        }
      }
    } catch {}
  });

  async function save(key: string, val: any) {
    prefs[key] = val;
    try {
      await invoke('set_app_setting', { key, valueJson: JSON.stringify(val) });
      if (key === 'discord.hideNsfw') onDiscordShieldChange(Boolean(val));
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao salvar preferência do Discord.', 'err');
    }
  }
</script>

<div class="surface-card settings-section-card">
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
        { value: 'GENERIC_STATUS', label: 'Status genérico (Lendo)' },
        { value: 'BLUR_COVER', label: 'Ocultar somente capa' },
      ]}
      onchange={(v) => save('discord.nsfwProtectionMode', String(v))}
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
    <label style="font-size:13px;color:var(--text-dim)">Mensagem personalizada
      <input class="nox-input" style="width:100%;margin-top:4px" value={prefs['discord.customMessage']} placeholder="Opcional" onblur={(e) => save('discord.customMessage', (e.currentTarget as HTMLInputElement).value)} />
    </label>
    <label style="font-size:13px;color:var(--text-dim)">Texto ao navegar
      <input class="nox-input" style="width:100%;margin-top:4px" value={prefs['discord.idleText']} onblur={(e) => save('discord.idleText', (e.currentTarget as HTMLInputElement).value)} />
    </label>
    <label style="font-size:13px;color:var(--text-dim)">Application ID (avançado)
      <input class="nox-input" style="width:100%;margin-top:4px" value={prefs['discord.applicationId']} placeholder="ID da aplicação Discord" onblur={(e) => save('discord.applicationId', (e.currentTarget as HTMLInputElement).value)} />
    </label>
    <label style="font-size:13px;color:var(--text-dim)">Companion Endpoint URL (opcional)
      <input class="nox-input" style="width:100%;margin-top:4px" value={prefs['discord.companionEndpointUrl']} placeholder="http://127.0.0.1:..." onblur={(e) => save('discord.companionEndpointUrl', (e.currentTarget as HTMLInputElement).value)} />
    </label>
    <label style="font-size:13px;color:var(--text-dim)">Exceções +18 por obra (JSON)
      <textarea class="nox-textarea" rows="2" style="width:100%;margin-top:4px" value={prefs['discord.nsfwWorkOverridesJson']} onblur={(e) => save('discord.nsfwWorkOverridesJson', (e.currentTarget as HTMLTextAreaElement).value)}></textarea>
    </label>
  </div>
</div>
