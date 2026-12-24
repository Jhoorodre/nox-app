<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { onMount } from 'svelte';

  let {
    bridgeInfo,
    onNotify,
  }: {
    bridgeInfo: any;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  } = $props();

  let prefs = $state<Record<string, any>>({
    'security.hideNotificationContent': false,
    'security.lockAppAfterMinutes': 0,
    'security.secureScreenMode': 'INCOGNITO',
    'security.useSystemAuth': false,
    'privacy.analytics': false,
    'privacy.crashReports': false,
    'network.redactSensitiveHeaders': true,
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
      onNotify(typeof e === 'string' ? e : 'Erro salvando preferência de segurança.', 'err');
    }
  }
</script>

<div class="surface-card settings-section-card">
  <div>
    <strong>Isolamento de extensões:</strong>
    {bridgeInfo?.sandboxAvailable ? 'Ativo (sandbox fail-closed)' : 'Indisponível'}
  </div>
  <div class="setting-sub">
    Credenciais, tokens e chaves do Nox Sync ficam criptografados localmente fora da pasta pública de downloads.
  </div>

  <div class="pref-divider"></div>

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Proteção de tela / janela</span></div>
    <select class="nox-select" value={prefs['security.secureScreenMode']} onchange={(e) => save('security.secureScreenMode', (e.currentTarget as HTMLSelectElement).value)}>
      <option value="ALWAYS">Sempre</option>
      <option value="INCOGNITO">Somente modo anônimo</option>
      <option value="NEVER">Nunca</option>
    </select>
  </div>

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Bloquear aplicativo após inatividade</span></div>
    <select class="nox-select" value={String(prefs['security.lockAppAfterMinutes'])} onchange={(e) => save('security.lockAppAfterMinutes', Number((e.currentTarget as HTMLSelectElement).value))}>
      <option value="0">Nunca</option>
      <option value="1">1 minuto</option>
      <option value="5">5 minutos</option>
      <option value="15">15 minutos</option>
      <option value="30">30 minutos</option>
    </select>
  </div>

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Ocultar conteúdo em notificações</span></div>
    <button type="button" aria-label="Ocultar conteúdo em notificações" class="nox-switch" class:on={prefs['security.hideNotificationContent']} onclick={() => save('security.hideNotificationContent', !prefs['security.hideNotificationContent'])}></button>
  </div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Autenticação do sistema ao desbloquear</span>
      <span class="pref-sub">Usa verificação local do SO quando configurada</span>
    </div>
    <button type="button" aria-label="Autenticação do sistema" class="nox-switch" class:on={prefs['security.useSystemAuth']} onclick={() => save('security.useSystemAuth', !prefs['security.useSystemAuth'])}></button>
  </div>

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Ocultar cabeçalhos sensíveis nos logs</span></div>
    <button type="button" aria-label="Ocultar cabeçalhos sensíveis" class="nox-switch" class:on={prefs['network.redactSensitiveHeaders']} onclick={() => save('network.redactSensitiveHeaders', !prefs['network.redactSensitiveHeaders'])}></button>
  </div>

  <div class="pref-divider"></div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Telemetria / análises</span>
      <span class="pref-sub">Desativado por padrão no Desktop (100% local)</span>
    </div>
    <button type="button" aria-label="Telemetria" class="nox-switch" class:on={prefs['privacy.analytics']} onclick={() => save('privacy.analytics', !prefs['privacy.analytics'])}></button>
  </div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Relatórios de erro locais</span>
      <span class="pref-sub">Mantém diagnósticos apenas localmente para exportação manual</span>
    </div>
    <button type="button" aria-label="Relatórios de erro" class="nox-switch" class:on={prefs['privacy.crashReports']} onclick={() => save('privacy.crashReports', !prefs['privacy.crashReports'])}></button>
  </div>
</div>
