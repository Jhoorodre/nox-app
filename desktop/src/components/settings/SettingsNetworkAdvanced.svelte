<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { onMount } from 'svelte';
  import NoxSelect from '../ui/NoxSelect.svelte';

  let {
    onNotify,
  }: {
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  } = $props();

  let prefs = $state<Record<string, any>>({
    'network.defaultUserAgent': '',
    'network.dohProvider': -1,
    'network.verboseLogging': false,
    'network.solverrEnabled': false,
    'network.solverrUrl': '',
    'network.solverrTimeoutSeconds': 60,
    'updates.filterBookmarked': 'DISABLED',
    'updates.filterDownloaded': 'DISABLED',
    'updates.filterStarted': 'DISABLED',
    'updates.filterUnread': 'DISABLED',
    'updates.hideExcludedScanlators': false,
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
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro salvando preferência de rede.', 'err');
    }
  }
</script>

<div class="pref-divider"></div>
<div style="font-weight:700">Rede e DNS sobre HTTPS (DoH)</div>

<div class="pref-row">
  <div class="pref-copy"><span class="pref-title">Provedor DNS sobre HTTPS</span></div>
  <NoxSelect
    value={prefs['network.dohProvider']}
    options={[
      { value: -1, label: 'Desativado (sistema)' },
      { value: 1, label: 'Cloudflare (1.1.1.1)' },
      { value: 2, label: 'Google (8.8.8.8)' },
      { value: 3, label: 'AdGuard' },
      { value: 4, label: 'Quad9' },
    ]}
    onchange={(v) => save('network.dohProvider', Number(v))}
  />
</div>

<label style="font-size:13px;color:var(--text-dim)">User-Agent padrão (opcional)
  <input class="nox-input" style="width:100%;margin-top:4px" value={prefs['network.defaultUserAgent']} placeholder="Padrão do Project Nox" onblur={(e) => save('network.defaultUserAgent', (e.currentTarget as HTMLInputElement).value)} />
</label>

<div class="pref-row">
  <div class="pref-copy"><span class="pref-title">Logs detalhados de diagnóstico</span></div>
  <button role="switch" aria-checked={prefs['network.verboseLogging']} type="button" aria-label="Logs detalhados" class="nox-switch" class:on={prefs['network.verboseLogging']} onclick={() => save('network.verboseLogging', !prefs['network.verboseLogging'])}></button>
</div>

<div class="pref-row">
  <div class="pref-copy">
    <span class="pref-title">Usar FlareSolverr / Solverr externo</span>
    <span class="pref-sub">Opcional, apenas se você executar seu próprio servidor local</span>
  </div>
  <button role="switch" aria-checked={prefs['network.solverrEnabled']} type="button" aria-label="Solverr externo" class="nox-switch" class:on={prefs['network.solverrEnabled']} onclick={() => save('network.solverrEnabled', !prefs['network.solverrEnabled'])}></button>
</div>

{#if prefs['network.solverrEnabled']}
  <div style="display:flex;gap:8px;flex-wrap:wrap">
    <input class="nox-input" style="flex:1;min-width:200px" value={prefs['network.solverrUrl']} placeholder="http://127.0.0.1:8191/v1" onblur={(e) => save('network.solverrUrl', (e.currentTarget as HTMLInputElement).value)} />
    <input class="nox-input" type="number" style="width:110px" value={prefs['network.solverrTimeoutSeconds']} onblur={(e) => save('network.solverrTimeoutSeconds', Number((e.currentTarget as HTMLInputElement).value) || 60)} />
  </div>
{/if}

<div class="pref-divider"></div>
<div style="font-weight:700">Filtros da aba Atualizações</div>
{#each [
  ['updates.filterDownloaded', 'Baixados'],
  ['updates.filterUnread', 'Não lidos'],
  ['updates.filterStarted', 'Iniciados'],
  ['updates.filterBookmarked', 'Favoritados'],
] as [key, label]}
  <div class="pref-row">
    <div class="pref-copy"><span class="pref-title">{label}</span></div>
    <NoxSelect
      value={prefs[key]}
      options={[
        { value: 'DISABLED', label: 'Ignorar' },
        { value: 'INCLUDE', label: 'Incluir' },
        { value: 'EXCLUDE', label: 'Excluir' },
      ]}
      onchange={(v) => save(key, String(v))}
    />
  </div>
{/each}
<div class="pref-row">
  <div class="pref-copy"><span class="pref-title">Ocultar scanlators excluídos nas atualizações</span></div>
  <button role="switch" aria-checked={prefs['updates.hideExcludedScanlators']} type="button" aria-label="Ocultar scanlators excluídos" class="nox-switch" class:on={prefs['updates.hideExcludedScanlators']} onclick={() => save('updates.hideExcludedScanlators', !prefs['updates.hideExcludedScanlators'])}></button>
</div>
