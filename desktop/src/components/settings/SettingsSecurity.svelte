<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { onMount } from 'svelte';
  import NoxSelect from '../ui/NoxSelect.svelte';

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
    'security.lastAppClosed': 0,
    'privacy.analytics': false,
    'privacy.crashReports': false,
    'network.redactSensitiveHeaders': true,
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
      window.dispatchEvent(new CustomEvent('nox-security-pref-changed', { detail: { key, value: val } }));
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro salvando preferência de segurança.', 'err');
    }
  }
</script>

<div class="surface-card settings-section-card">
  <div>
    <strong>Isolamento de extensões:</strong>
    {bridgeInfo?.sandboxAvailable ? 'Ativo' : 'Indisponível'}
  </div>
  <div class="setting-sub">
    Credenciais, tokens e chaves do Nox Sync ficam criptografados localmente fora da pasta pública de downloads.
  </div>

  <div class="pref-divider"></div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Proteção de tela / janela</span>
      <span class="pref-sub">Preferência salva; no Linux (Wayland/X11) o bloqueio de captura via FLAG_SECURE não é garantido pelo compositor</span>
    </div>
    <NoxSelect
      value={prefs['security.secureScreenMode']}
      options={[
        { value: 'ALWAYS', label: 'Sempre' },
        { value: 'INCOGNITO', label: 'Somente modo anônimo' },
        { value: 'NEVER', label: 'Nunca' },
      ]}
      onchange={(v) => save('security.secureScreenMode', String(v))}
    />
  </div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Bloquear aplicativo após inatividade</span>
      <span class="pref-sub">Timer local em memória no Desktop (sem timestamp persistente de fechamento Android)</span>
    </div>
    <NoxSelect
      value={prefs['security.lockAppAfterMinutes']}
      options={[
        { value: 0, label: 'Nunca' },
        { value: 1, label: '1 minuto' },
        { value: 5, label: '5 minutos' },
        { value: 15, label: '15 minutos' },
        { value: 30, label: '30 minutos' },
      ]}
      onchange={(v) => save('security.lockAppAfterMinutes', Number(v))}
    />
  </div>

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Ocultar conteúdo em notificações</span></div>
    <button role="switch" aria-checked={prefs['security.hideNotificationContent']} type="button" aria-label="Ocultar conteúdo em notificações" class="nox-switch" class:on={prefs['security.hideNotificationContent']} onclick={() => save('security.hideNotificationContent', !prefs['security.hideNotificationContent'])}></button>
  </div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Autenticação do sistema ao desbloquear</span>
      <span class="pref-sub">Preferência salva; prompt biométrico nativo ainda depende de integração específica do SO</span>
    </div>
    <button role="switch" aria-checked={prefs['security.useSystemAuth']} type="button" aria-label="Autenticação do sistema" class="nox-switch" class:on={prefs['security.useSystemAuth']} onclick={() => save('security.useSystemAuth', !prefs['security.useSystemAuth'])}></button>
  </div>

  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">Ocultar cabeçalhos sensíveis nos logs</span></div>
    <button role="switch" aria-checked={prefs['network.redactSensitiveHeaders']} type="button" aria-label="Ocultar cabeçalhos sensíveis" class="nox-switch" class:on={prefs['network.redactSensitiveHeaders']} onclick={() => save('network.redactSensitiveHeaders', !prefs['network.redactSensitiveHeaders'])}></button>
  </div>

  <div class="pref-divider"></div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Telemetria / análises</span>
      <span class="pref-sub">Desativado por padrão no Desktop (100% local)</span>
    </div>
    <button role="switch" aria-checked={prefs['privacy.analytics']} type="button" aria-label="Telemetria" class="nox-switch" class:on={prefs['privacy.analytics']} onclick={() => save('privacy.analytics', !prefs['privacy.analytics'])}></button>
  </div>

  <div class="pref-row">
    <div class="pref-copy">
      <span class="pref-title">Relatórios de erro locais</span>
      <span class="pref-sub">Mantém diagnósticos apenas localmente para exportação manual</span>
    </div>
    <button role="switch" aria-checked={prefs['privacy.crashReports']} type="button" aria-label="Relatórios de erro" class="nox-switch" class:on={prefs['privacy.crashReports']} onclick={() => save('privacy.crashReports', !prefs['privacy.crashReports'])}></button>
  </div>
</div>
