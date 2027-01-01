<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { listen } from '@tauri-apps/api/event';
  import NoxSelect from '../ui/NoxSelect.svelte';

  interface Props {
    playerOpenUrl?: string;
    playerOpenTitle?: string;
    initialSubTab?: 'player' | 'gestures' | 'decoder' | 'subtitle' | 'audio' | 'advanced';
    onOpenUrlInPlayer?: (url: string, title: string) => void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  }
  let { initialSubTab, onOpenUrlInPlayer, onNotify }: Props = $props();

  const DEFAULT_SPEED_PRESETS = ['0.25', '0.5', '0.75', '1.0', '1.25', '1.5', '1.75', '2.0', '2.5', '3.0', '3.5', '4.0'];
  const DOUBLE_CLICK_OPTS = [
    { value: 'none', label: 'Nenhuma' },
    { value: 'seek', label: 'Avançar / Voltar' },
    { value: 'play_pause', label: 'Reproduzir / Pausar' },
    { value: 'switch', label: 'Trocar episódio' },
    { value: 'fullscreen', label: 'Tela cheia' },
  ];
  const MEDIA_KEY_OPTS = [
    { value: 'none', label: 'Nenhuma' },
    { value: 'seek', label: 'Avançar / Voltar' },
    { value: 'play_pause', label: 'Reproduzir / Pausar' },
    { value: 'switch', label: 'Trocar episódio' },
  ];

  let sub = $state<'player' | 'gestures' | 'decoder' | 'subtitle' | 'audio' | 'advanced'>('player');
  $effect(() => {
    if (initialSubTab) {
      sub = initialSubTab;
    }
  });
  let prefs = $state<Record<string, any>>({
    'player.progressThreshold': 0.85,
    'player.preservePosition': true,
    'player.switchOnFailure': true,
    'player.autoPlayNext': true,
    'player.controlsLayout': 'bottom_centered',
    'player.fullscreen': false,
    'player.hideControls': false,
    'player.timeToDisappear': 4000,
    'player.panelOpacity': 60,
    'player.showLoading': true,
    'player.showCurrentChapter': true,
    'player.invertDuration': false,
    'player.rememberVolume': true,
    'player.lastVolume': null,
    'player.rememberBrightness': false,
    'player.lastBrightness': null,
    'player.displayVolPer': true,
    'player.showFailedHosters': false,
    'player.showEmptyHosters': false,
    'player.enablePip': true,
    'player.pipOnExit': false,
    'player.pipEpisodeToasts': true,
    'player.pipReplaceWithPrevious': false,
    'player.skipSeen': false,
    'player.skipDupe': true,
    'player.skipFiltered': true,
    'player.skipIntro': true,
    'player.aniSkipEnabled': false,
    'player.autoSkipIntro': false,
    'player.netflixIntroSkip': false,
    'player.waitingTimeIntroSkip': 5,
    'player.disableAniSkipOnChapters': true,
    'player.defaultIntroLen': 85,
    'player.skipLength': 10,
    'player.smoothSeek': false,
    'player.gestureVolumeBrightness': true,
    'player.swapVolumeBrightness': false,
    'player.gestureHorizontalSeek': true,
    'player.showSeekBar': false,
    'player.allowGesturesInPanels': false,
    'player.leftDoubleClick': 'seek',
    'player.centerDoubleClick': 'play_pause',
    'player.rightDoubleClick': 'seek',
    'player.mediaPrevious': 'switch',
    'player.mediaPlayPause': 'play_pause',
    'player.mediaNext': 'switch',
    'player.speed': 1.0,
    'player.speedPresets': [...DEFAULT_SPEED_PRESETS],
    'player.aspect': 'auto',
    'player.hwdec': true,
    'player.qualityProfile': 'auto',
    'player.gpuNext': false,
    'player.anime4k': 'OFF',
    'player.debanding': 'NONE',
    'player.yuv420p': true,
    'player.cacheSec': 120,
    'player.brightness': 0,
    'player.contrast': 0,
    'player.saturation': 0,
    'player.gamma': 0,
    'player.hue': 0,
    'player.subLang': 'pt-BR,pt,por,eng',
    'player.subWhitelist': '',
    'player.subBlacklist': '',
    'player.subSystemFonts': false,
    'player.screenshotSubtitles': false,
    'player.subFont': 'Sans Serif',
    'player.subFontSize': 55,
    'player.subScale': 1.0,
    'player.subBorderSize': 3,
    'player.subBorderStyle': 'outline-and-shadow',
    'player.subShadowOffset': 0,
    'player.subTextColor': '#FFFFFF',
    'player.subBorderColor': '#000000',
    'player.subBgColor': '#00000000',
    'player.subJustify': 'auto',
    'player.subAssOverride': 'no',
    'player.subBold': false,
    'player.subItalic': false,
    'player.subPos': 100,
    'player.subBlackBars': false,
    'player.subDelay': 0,
    'player.subSecondaryDelay': 0,
    'player.subSpeed': 1.0,
    'player.audioLang': 'jpn,ja,pt-BR,por,eng',
    'player.audioPitch': true,
    'player.audioChannels': 'auto-safe',
    'player.volumeBoostCap': 130,
    'player.audioDelay': 0,
    'player.alwaysExternal': false,
    'player.externalPlayer': '',
    'player.statsPage': 0,
    'player.mpvConf': '',
    'player.mpvInput': '',
    'player.mpvScripts': false,
  });

  let speedPresetsDraft = $state(DEFAULT_SPEED_PRESETS.join(', '));
  let testUrl = $state('');
  let p2pEnabled = $state(false);
  let p2pAck = $state(false);
  let optComponents = $state<any[]>([]);
  let compBusyId = $state('');
  let compProgress = $state<Record<string, { id: string; downloadedBytes: number; totalBytes: number; percent: number; phase: string }>>({});
  let extCaps = $state<{ mpvAvailable?: boolean; mpvPath?: string | null; preferredHwdec?: string } | null>(null);

  const compId = (c: any): string => String(c?.spec?.id ?? c?.id ?? '');
  const compName = (c: any): string => String(c?.spec?.name ?? c?.name ?? compId(c));
  const compDesc = (c: any): string => String(c?.spec?.description ?? c?.description ?? '');
  const compVersion = (c: any): string => String(c?.spec?.version ?? c?.version ?? '');
  const compHasPartial = (c: any): boolean => (Number(c?.partBytes ?? 0) > 0) || Boolean(c?.hasPartial);

  function fmtMb(bytes: number): string {
    if (!Number.isFinite(bytes) || bytes <= 0) return '0.0 MB';
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  function hexRgbPart(argb: string): string {
    const clean = String(argb || '#00000000').replace('#', '');
    if (clean.length === 8) return `#${clean.slice(2)}`;
    if (clean.length === 6) return `#${clean}`;
    return '#000000';
  }

  function hexAlphaPct(argb: string): number {
    const clean = String(argb || '#00000000').replace('#', '');
    if (clean.length === 8) {
      const a = parseInt(clean.slice(0, 2), 16);
      return Number.isFinite(a) ? Math.round((a / 255) * 100) : 0;
    }
    return 100;
  }

  function composeArgb(rgb: string, alphaPct: number): string {
    const a = Math.max(0, Math.min(255, Math.round((alphaPct / 100) * 255)));
    const aHex = a.toString(16).padStart(2, '0').toUpperCase();
    const body = String(rgb || '#000000').replace('#', '').slice(-6).padStart(6, '0').toUpperCase();
    return `#${aHex}${body}`;
  }

  async function refreshComponents() {
    try {
      optComponents = await invoke<any[]>('components_list');
    } catch {}
  }

  $effect(() => {
    let unlisten: (() => void) | null = null;
    let disposed = false;
    listen<{ id: string; downloadedBytes: number; totalBytes: number; percent: number; phase: string }>('component-progress', (ev) => {
      const p = ev.payload;
      if (!p?.id) return;
      compProgress = { ...compProgress, [p.id]: p };
      if (p.phase === 'done' || p.phase === 'cancelled' || p.phase === 'error') {
        void refreshComponents();
      }
    }).then((fn) => {
      if (disposed) fn();
      else unlisten = fn;
    }).catch(() => {});
    return () => {
      disposed = true;
      unlisten?.();
    };
  });

  const MPV_LIVE_KEYS = new Set([
    'player.hwdec', 'player.smoothSeek', 'player.cacheSec', 'player.yuv420p',
    'player.debanding', 'player.anime4k', 'player.audioLang', 'player.audioPitch',
    'player.audioChannels', 'player.volumeBoostCap', 'player.audioDelay',
    'player.subLang', 'player.subSystemFonts', 'player.subFont', 'player.subFontSize',
    'player.subScale', 'player.subBorderSize', 'player.subBorderStyle', 'player.subShadowOffset',
    'player.subTextColor', 'player.subBorderColor', 'player.subBgColor', 'player.subJustify',
    'player.subAssOverride', 'player.subBold', 'player.subItalic', 'player.subPos',
    'player.subBlackBars', 'player.subDelay', 'player.subSecondaryDelay', 'player.subSpeed',
    'player.speed', 'player.aspect', 'player.brightness', 'player.contrast',
    'player.saturation', 'player.gamma', 'player.hue', 'player.rememberBrightness',
    'player.lastBrightness', 'player.mpvConf', 'player.mpvScripts',
  ]);

  async function save(k: string, v: any) {
    prefs = { ...prefs, [k]: v };
    try {
      await invoke('set_app_setting', { key: k, valueJson: JSON.stringify(v) });
      window.dispatchEvent(new CustomEvent('nox-player-pref-changed', { detail: { key: k, value: v } }));
      if (MPV_LIVE_KEYS.has(k)) {
        invoke('mpv_apply_prefs').catch(() => {});
      }
    } catch {}
  }

  function saveSpeedPresets(raw: string) {
    const parsed = raw
      .split(',')
      .map((s) => Number(s.trim()))
      .filter((n) => Number.isFinite(n) && n >= 0.25 && n <= 4.0)
      .sort((a, b) => a - b);
    const unique = Array.from(new Set(parsed.map((n) => (Number.isInteger(n) ? `${n}.0` : String(n)))));
    const next = unique.length > 0 ? unique : [...DEFAULT_SPEED_PRESETS];
    speedPresetsDraft = next.join(', ');
    void save('player.speedPresets', next);
  }

  function resetVideoFilters() {
    for (const k of ['player.brightness', 'player.contrast', 'player.saturation', 'player.gamma', 'player.hue']) {
      void save(k, 0);
    }
    if (prefs['player.rememberBrightness']) void save('player.lastBrightness', 0);
  }

  $effect(() => {
    invoke<Record<string, string>>('get_all_app_settings')
      .then((all) => {
        const next = { ...prefs };
        for (const k of Object.keys(next)) {
          if (all[k] !== undefined) {
            try { next[k] = JSON.parse(all[k]); } catch {}
          }
        }
        if (Array.isArray(next['player.speedPresets']) && next['player.speedPresets'].length > 0) {
          speedPresetsDraft = next['player.speedPresets'].join(', ');
        }
        prefs = next;
      })
      .catch(() => {});
    invoke<any>('torrent_get_policy').then((p) => { if (p) p2pEnabled = Boolean(p.p2pEnabled ?? p.enabled); }).catch(() => {});
    invoke<any>('get_player_capabilities').then((c) => { extCaps = c; }).catch(() => {});
    refreshComponents();
  });

  async function applyP2p(enable: boolean) {
    if (enable && !p2pAck) { onNotify('Confirme o aviso de consentimento P2P primeiro.', 'err'); return; }
    try {
      await invoke('torrent_set_policy', {
        policy: {
          p2pEnabled: enable,
          privacyAcknowledged: p2pAck,
          maxConnections: 40,
          maxDownloadKbps: 0,
          maxUploadKbps: 256,
          maxCacheMb: 2048,
        },
      });
      p2pEnabled = enable;
      onNotify(enable ? 'Streaming P2P ativado (opcional).' : 'Streaming P2P desativado.', 'ok');
    } catch (e) { onNotify(String(e), 'err'); }
  }
</script>

<div class="set-col">
  <div class="sub-nav">
    {#each [
      ['player', 'Reprodução'],
      ['gestures', 'Atalhos e gestos'],
      ['decoder', 'Decodificador'],
      ['subtitle', 'Legendas'],
      ['audio', 'Áudio'],
      ['advanced', 'Avançado'],
    ] as [id, label]}
      <button class="chip" class:active={sub === id} onclick={() => (sub = id as any)}>{label}</button>
    {/each}
  </div>

  {#if sub === 'player'}
    <div class="group-label">Comportamento geral</div>
    <div class="more-group-card">
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Marcar episódio como assistido em</span></div>
        <NoxSelect
          value={prefs['player.progressThreshold']}
          options={[
            { value: 0.7, label: '70%' },
            { value: 0.75, label: '75%' },
            { value: 0.8, label: '80%' },
            { value: 0.85, label: '85% (Padrão)' },
            { value: 0.9, label: '90%' },
            { value: 0.95, label: '95%' },
            { value: 1, label: '100%' },
          ]}
          onchange={(v) => save('player.progressThreshold', Number(v))}
        />
      </div>
      <div class="pref-row">
        <div class="pref-copy">
          <span class="pref-title">Layout dos controles do player</span>
          <span class="pref-sub">Escolha entre controles centralizados na parte inferior (padrão) ou no centro da tela</span>
        </div>
        <NoxSelect
          value={prefs['player.controlsLayout']}
          options={[
            { value: 'bottom_centered', label: 'Inferior centralizado (Padrão)' },
            { value: 'center_overlay', label: 'Centralizado no meio da tela' },
          ]}
          onchange={(v) => save('player.controlsLayout', String(v))}
        />
      </div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Retomar posição de reprodução</span></div><button type="button" role="switch" aria-checked={prefs['player.preservePosition']} class="nox-switch" class:on={prefs['player.preservePosition']} onclick={() => save('player.preservePosition', !prefs['player.preservePosition'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Reproduzir próximo episódio automaticamente</span></div><button type="button" role="switch" aria-checked={prefs['player.autoPlayNext']} class="nox-switch" class:on={prefs['player.autoPlayNext']} onclick={() => save('player.autoPlayNext', !prefs['player.autoPlayNext'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Trocar servidor automaticamente em falha</span></div><button type="button" role="switch" aria-checked={prefs['player.switchOnFailure']} class="nox-switch" class:on={prefs['player.switchOnFailure']} onclick={() => save('player.switchOnFailure', !prefs['player.switchOnFailure'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Abrir em tela cheia</span></div><button type="button" role="switch" aria-checked={prefs['player.fullscreen']} class="nox-switch" class:on={prefs['player.fullscreen']} onclick={() => save('player.fullscreen', !prefs['player.fullscreen'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Habilitar mini-player (PiP)</span><span class="pref-sub">Janela flutuante compacta sempre no topo</span></div><button role="switch" aria-checked={prefs['player.enablePip']} type="button" aria-label="Habilitar mini-player" class="nox-switch" class:on={prefs['player.enablePip']} onclick={() => save('player.enablePip', !prefs['player.enablePip'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Ativar mini-player ao minimizar/sair do player</span></div><button role="switch" aria-checked={prefs['player.pipOnExit']} type="button" aria-label="Mini-player ao sair" class="nox-switch" class:on={prefs['player.pipOnExit']} onclick={() => save('player.pipOnExit', !prefs['player.pipOnExit'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Avisos de episódio no mini-player</span></div><button role="switch" aria-checked={prefs['player.pipEpisodeToasts']} type="button" aria-label="Avisos no mini-player" class="nox-switch" class:on={prefs['player.pipEpisodeToasts']} onclick={() => save('player.pipEpisodeToasts', !prefs['player.pipEpisodeToasts'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Substituir botão do mini-player por episódio anterior</span></div><button role="switch" aria-checked={prefs['player.pipReplaceWithPrevious']} type="button" aria-label="Substituir por anterior no mini-player" class="nox-switch" class:on={prefs['player.pipReplaceWithPrevious']} onclick={() => save('player.pipReplaceWithPrevious', !prefs['player.pipReplaceWithPrevious'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pular episódios duplicados</span></div><button role="switch" aria-checked={prefs['player.skipDupe']} type="button" aria-label="Pular episódios duplicados" class="nox-switch" class:on={prefs['player.skipDupe']} onclick={() => save('player.skipDupe', !prefs['player.skipDupe'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pular episódios filtrados</span></div><button role="switch" aria-checked={prefs['player.skipFiltered']} type="button" aria-label="Pular episódios filtrados" class="nox-switch" class:on={prefs['player.skipFiltered']} onclick={() => save('player.skipFiltered', !prefs['player.skipFiltered'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir indicador de carregamento</span></div><button type="button" role="switch" aria-checked={prefs['player.showLoading']} class="nox-switch" class:on={prefs['player.showLoading']} onclick={() => save('player.showLoading', !prefs['player.showLoading'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir capítulo atual no player</span><span class="pref-sub">Mostra o título do capítulo MKV/MP4 e permite pular entre capítulos</span></div><button type="button" role="switch" aria-checked={prefs['player.showCurrentChapter']} class="nox-switch" class:on={prefs['player.showCurrentChapter']} onclick={() => save('player.showCurrentChapter', !prefs['player.showCurrentChapter'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Inverter tempo total (exibir restante)</span><span class="pref-sub">Também pode ser alternado clicando no relógio do player</span></div><button type="button" role="switch" aria-checked={prefs['player.invertDuration']} class="nox-switch" class:on={prefs['player.invertDuration']} onclick={() => save('player.invertDuration', !prefs['player.invertDuration'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir servidores que falharam na lista</span></div><button type="button" role="switch" aria-checked={prefs['player.showFailedHosters']} class="nox-switch" class:on={prefs['player.showFailedHosters']} onclick={() => save('player.showFailedHosters', !prefs['player.showFailedHosters'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir servidores vazios na lista</span></div><button type="button" role="switch" aria-checked={prefs['player.showEmptyHosters']} class="nox-switch" class:on={prefs['player.showEmptyHosters']} onclick={() => save('player.showEmptyHosters', !prefs['player.showEmptyHosters'])}></button></div>
    </div>

    <div class="group-label">Velocidade, proporção e memória</div>
    <div class="more-group-card">
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Velocidade padrão</span></div>
        <NoxSelect
          value={prefs['player.speed']}
          options={(Array.isArray(prefs['player.speedPresets']) ? prefs['player.speedPresets'] : DEFAULT_SPEED_PRESETS).map((s: string) => ({ value: Number(s), label: `${Number(s).toFixed(Number.isInteger(Number(s)) ? 1 : 2)}x` }))}
          onchange={(v) => save('player.speed', Number(v))}
        />
      </div>
      <div class="pref-row" style="flex-wrap:wrap;gap:8px">
        <div class="pref-copy"><span class="pref-title">Predefinições de velocidade</span><span class="pref-sub">Lista separada por vírgula (0.25 a 4.0)</span></div>
        <div style="display:flex;gap:6px;align-items:center">
          <input class="nox-input" style="width:220px" bind:value={speedPresetsDraft} onblur={() => saveSpeedPresets(speedPresetsDraft)} />
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => saveSpeedPresets(DEFAULT_SPEED_PRESETS.join(', '))}>Padrão</button>
        </div>
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Proporção de tela</span></div>
        <NoxSelect
          value={prefs['player.aspect']}
          options={[
            { value: 'auto', label: 'Automática' },
            { value: 'fit', label: 'Ajustar (Fit)' },
            { value: 'crop', label: 'Cortar (Crop)' },
            { value: 'zoom', label: 'Preencher (Zoom)' },
            { value: 'stretch', label: 'Esticar (Stretch)' },
            { value: '16:9', label: '16:9' },
            { value: '4:3', label: '4:3' },
            { value: '21:9', label: '21:9' },
          ]}
          onchange={(v) => save('player.aspect', String(v))}
        />
      </div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Lembrar volume</span><span class="pref-sub">{prefs['player.lastVolume'] !== null && prefs['player.lastVolume'] !== undefined ? `Último salvo: ${Math.round(Number(prefs['player.lastVolume']))}%` : 'Usando padrão'}</span></div><div style="display:flex;gap:8px;align-items:center">{#if prefs['player.lastVolume'] !== null && prefs['player.lastVolume'] !== undefined}<button type="button" class="btn btn-ghost btn-sm" onclick={() => save('player.lastVolume', null)}>Limpar</button>{/if}<button role="switch" aria-checked={prefs['player.rememberVolume']} type="button" aria-label="Lembrar volume" class="nox-switch" class:on={prefs['player.rememberVolume']} onclick={() => save('player.rememberVolume', !prefs['player.rememberVolume'])}></button></div></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Lembrar brilho do vídeo</span><span class="pref-sub">{prefs['player.lastBrightness'] !== null && prefs['player.lastBrightness'] !== undefined ? `Último salvo: ${Math.round(Number(prefs['player.lastBrightness']))}` : 'Filtro mpv padrão (0)'}</span></div><div style="display:flex;gap:8px;align-items:center">{#if prefs['player.lastBrightness'] !== null && prefs['player.lastBrightness'] !== undefined}<button type="button" class="btn btn-ghost btn-sm" onclick={() => save('player.lastBrightness', null)}>Limpar</button>{/if}<button role="switch" aria-checked={prefs['player.rememberBrightness']} type="button" aria-label="Lembrar brilho do vídeo" class="nox-switch" class:on={prefs['player.rememberBrightness']} onclick={() => save('player.rememberBrightness', !prefs['player.rememberBrightness'])}></button></div></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Opacidade dos controles ({prefs['player.panelOpacity']}%)</span></div><input type="range" min="10" max="100" value={prefs['player.panelOpacity']} oninput={(e) => save('player.panelOpacity', Number((e.currentTarget as HTMLInputElement).value))} /></div>
    </div>

    <div class="group-label">Pular abertura / AniSkip (local)</div>
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Botão pular abertura (intro)</span></div><button type="button" role="switch" aria-checked={prefs['player.skipIntro']} class="nox-switch" class:on={prefs['player.skipIntro']} onclick={() => save('player.skipIntro', !prefs['player.skipIntro'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Detectar abertura por capítulos locais (AniSkip local)</span><span class="pref-sub">Identifica capítulos OP/Opening/Abertura/Intro no vídeo (sem consulta externa devido à política CSP)</span></div><button type="button" role="switch" aria-checked={prefs['player.aniSkipEnabled']} class="nox-switch" class:on={prefs['player.aniSkipEnabled']} onclick={() => save('player.aniSkipEnabled', !prefs['player.aniSkipEnabled'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pular abertura automaticamente</span></div><button type="button" role="switch" aria-checked={prefs['player.autoSkipIntro']} class="nox-switch" class:on={prefs['player.autoSkipIntro']} onclick={() => save('player.autoSkipIntro', !prefs['player.autoSkipIntro'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Contagem estilo Netflix antes de pular</span></div><button type="button" role="switch" aria-checked={prefs['player.netflixIntroSkip']} class="nox-switch" class:on={prefs['player.netflixIntroSkip']} onclick={() => save('player.netflixIntroSkip', !prefs['player.netflixIntroSkip'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Tempo de espera para auto-pulo ({prefs['player.waitingTimeIntroSkip']}s)</span></div><input type="range" min="1" max="15" value={prefs['player.waitingTimeIntroSkip']} oninput={(e) => save('player.waitingTimeIntroSkip', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Desativar fallback de abertura quando houver capítulos</span></div><button type="button" role="switch" aria-checked={prefs['player.disableAniSkipOnChapters']} class="nox-switch" class:on={prefs['player.disableAniSkipOnChapters']} onclick={() => save('player.disableAniSkipOnChapters', !prefs['player.disableAniSkipOnChapters'])}></button></div>
    </div>
  {:else if sub === 'gestures'}
    <div class="group-label">Busca e gestos no desktop</div>
    <div class="more-group-card">
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Salto rápido (setas ← / →)</span></div>
        <NoxSelect
          value={prefs['player.skipLength']}
          options={[5, 10, 15, 30].map((s) => ({ value: s, label: `${s} seg` }))}
          onchange={(v) => save('player.skipLength', Number(v))}
        />
      </div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Duração padrão da abertura ({prefs['player.defaultIntroLen']}s)</span></div><input type="range" min="30" max="180" value={prefs['player.defaultIntroLen']} oninput={(e) => save('player.defaultIntroLen', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Busca suave (smooth seek)</span></div><button type="button" role="switch" aria-checked={prefs['player.smoothSeek']} class="nox-switch" class:on={prefs['player.smoothSeek']} onclick={() => save('player.smoothSeek', !prefs['player.smoothSeek'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Roda do mouse para brilho e volume</span><span class="pref-sub">Metade esquerda controla brilho do vídeo (filtro mpv); direita controla volume</span></div><button type="button" role="switch" aria-checked={prefs['player.gestureVolumeBrightness']} class="nox-switch" class:on={prefs['player.gestureVolumeBrightness']} onclick={() => save('player.gestureVolumeBrightness', !prefs['player.gestureVolumeBrightness'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Inverter lados de volume e brilho</span></div><button type="button" role="switch" aria-checked={prefs['player.swapVolumeBrightness']} class="nox-switch" class:on={prefs['player.swapVolumeBrightness']} onclick={() => save('player.swapVolumeBrightness', !prefs['player.swapVolumeBrightness'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Arraste horizontal / roda lateral para buscar tempo</span><span class="pref-sub">Clique simples continua alternando exclusivamente os controles</span></div><button type="button" role="switch" aria-checked={prefs['player.gestureHorizontalSeek']} class="nox-switch" class:on={prefs['player.gestureHorizontalSeek']} onclick={() => save('player.gestureHorizontalSeek', !prefs['player.gestureHorizontalSeek'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir barra fina de progresso com HUD oculto</span></div><button type="button" role="switch" aria-checked={prefs['player.showSeekBar']} class="nox-switch" class:on={prefs['player.showSeekBar']} onclick={() => save('player.showSeekBar', !prefs['player.showSeekBar'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Permitir gestos com painéis abertos</span></div><button type="button" role="switch" aria-checked={prefs['player.allowGesturesInPanels']} class="nox-switch" class:on={prefs['player.allowGesturesInPanels']} onclick={() => save('player.allowGesturesInPanels', !prefs['player.allowGesturesInPanels'])}></button></div>
    </div>

    <div class="group-label">Clique duplo por zona</div>
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Esquerda</span></div><NoxSelect value={prefs['player.leftDoubleClick']} options={DOUBLE_CLICK_OPTS} onchange={(v) => save('player.leftDoubleClick', String(v))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Centro</span></div><NoxSelect value={prefs['player.centerDoubleClick']} options={DOUBLE_CLICK_OPTS} onchange={(v) => save('player.centerDoubleClick', String(v))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Direita</span></div><NoxSelect value={prefs['player.rightDoubleClick']} options={DOUBLE_CLICK_OPTS} onchange={(v) => save('player.rightDoubleClick', String(v))} /></div>
    </div>

    <div class="group-label">Teclas de mídia (SO / teclado)</div>
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Anterior</span></div><NoxSelect value={prefs['player.mediaPrevious']} options={MEDIA_KEY_OPTS} onchange={(v) => save('player.mediaPrevious', String(v))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Reproduzir / Pausar</span></div><NoxSelect value={prefs['player.mediaPlayPause']} options={MEDIA_KEY_OPTS} onchange={(v) => save('player.mediaPlayPause', String(v))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Próximo</span></div><NoxSelect value={prefs['player.mediaNext']} options={MEDIA_KEY_OPTS} onchange={(v) => save('player.mediaNext', String(v))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Atalhos de teclado</span><span class="pref-sub">Espaço: pausar • ↑/↓: volume • ←/→: avançar/voltar • [ / ]: velocidade • M: mudo • F: tela cheia • I: estatísticas • S: captura • Esc: sair</span></div></div>
    </div>
  {:else if sub === 'decoder'}
    <div class="group-label">Decodificação e renderização</div>
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Decodificação por hardware (HWDec)</span><span class="pref-sub">VA-API (Linux AMD/Intel) • D3D11VA (Windows 11)</span></div><button type="button" role="switch" aria-checked={prefs['player.hwdec']} class="nox-switch" class:on={prefs['player.hwdec']} onclick={() => save('player.hwdec', !prefs['player.hwdec'])}></button></div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Perfil de desempenho</span><span class="pref-sub">Ajusta escalonadores, debanding e buffer conforme a GPU (com guarda SW automática)</span></div>
        <NoxSelect
          value={prefs['player.qualityProfile']}
          options={[
            { value: 'auto', label: 'Automático' },
            { value: 'eco', label: 'Economia de recursos' },
            { value: 'balanced', label: 'Equilibrado' },
            { value: 'high', label: 'Alta qualidade' },
          ]}
          onchange={(v) => save('player.qualityProfile', String(v))}
        />
      </div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Renderizador gpu-next</span></div><button type="button" role="switch" aria-checked={prefs['player.gpuNext']} class="nox-switch" class:on={prefs['player.gpuNext']} onclick={() => save('player.gpuNext', !prefs['player.gpuNext'])}></button></div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Anime4K (upscale)</span></div>
        <NoxSelect
          value={prefs['player.anime4k']}
          options={[{ value: 'OFF', label: 'Desativado' }, { value: 'FAST', label: 'Rápido' }, { value: 'QUALITY', label: 'Alta qualidade' }]}
          onchange={(v) => save('player.anime4k', String(v))}
        />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Debanding</span></div>
        <NoxSelect
          value={prefs['player.debanding']}
          options={[{ value: 'NONE', label: 'Desativado' }, { value: 'CPU', label: 'CPU' }, { value: 'GPU', label: 'GPU' }]}
          onchange={(v) => save('player.debanding', String(v))}
        />
      </div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Usar formato YUV420p</span></div><button type="button" role="switch" aria-checked={prefs['player.yuv420p']} class="nox-switch" class:on={prefs['player.yuv420p']} onclick={() => save('player.yuv420p', !prefs['player.yuv420p'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Buffer / Cache ({prefs['player.cacheSec']}s)</span></div><input type="range" min="15" max="600" step="15" value={prefs['player.cacheSec']} oninput={(e) => save('player.cacheSec', Number((e.currentTarget as HTMLInputElement).value))} /></div>
    </div>

    <div class="group-label">Filtros de vídeo (mpv)</div>
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Brilho ({prefs['player.brightness']})</span></div><input type="range" min="-100" max="100" value={prefs['player.brightness']} oninput={(e) => save('player.brightness', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Contraste ({prefs['player.contrast']})</span></div><input type="range" min="-100" max="100" value={prefs['player.contrast']} oninput={(e) => save('player.contrast', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Saturação ({prefs['player.saturation']})</span></div><input type="range" min="-100" max="100" value={prefs['player.saturation']} oninput={(e) => save('player.saturation', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Gama ({prefs['player.gamma']})</span></div><input type="range" min="-100" max="100" value={prefs['player.gamma']} oninput={(e) => save('player.gamma', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Matiz ({prefs['player.hue']})</span></div><input type="range" min="-100" max="100" value={prefs['player.hue']} oninput={(e) => save('player.hue', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Restaurar filtros de imagem</span></div><button type="button" class="btn btn-tonal btn-sm" onclick={resetVideoFilters}>Zerar todos</button></div>
    </div>
  {:else if sub === 'subtitle'}
    <div class="group-label">Seleção e fontes</div>
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Idiomas preferidos</span></div><input class="nox-input" style="max-width:240px" value={prefs['player.subLang']} onblur={(e) => save('player.subLang', (e.currentTarget as HTMLInputElement).value)} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Lista branca de legendas</span><span class="pref-sub">Palavras/idiomas separados por vírgula para priorizar</span></div><input class="nox-input" style="max-width:240px" placeholder="pt-br, por, full" value={prefs['player.subWhitelist']} onblur={(e) => save('player.subWhitelist', (e.currentTarget as HTMLInputElement).value)} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Lista negra de legendas</span><span class="pref-sub">Ignorar automaticamente trilhas que contenham estes termos</span></div><input class="nox-input" style="max-width:240px" placeholder="signs, songs, forced" value={prefs['player.subBlacklist']} onblur={(e) => save('player.subBlacklist', (e.currentTarget as HTMLInputElement).value)} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Usar fontes do sistema</span><span class="pref-sub">Permite fallback via fontconfig / DirectWrite além das fontes embutidas</span></div><button type="button" role="switch" aria-checked={prefs['player.subSystemFonts']} class="nox-switch" class:on={prefs['player.subSystemFonts']} onclick={() => save('player.subSystemFonts', !prefs['player.subSystemFonts'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Incluir legendas nas capturas de tela (S)</span></div><button type="button" role="switch" aria-checked={prefs['player.screenshotSubtitles']} class="nox-switch" class:on={prefs['player.screenshotSubtitles']} onclick={() => save('player.screenshotSubtitles', !prefs['player.screenshotSubtitles'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Fonte padrão</span></div><input class="nox-input" style="max-width:220px" value={prefs['player.subFont']} onblur={(e) => save('player.subFont', (e.currentTarget as HTMLInputElement).value)} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Tamanho da fonte ({prefs['player.subFontSize']})</span></div><input type="range" min="24" max="96" value={prefs['player.subFontSize']} oninput={(e) => save('player.subFontSize', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Posição vertical ({prefs['player.subPos']}%)</span></div><input type="range" min="20" max="100" value={prefs['player.subPos']} oninput={(e) => save('player.subPos', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Alinhamento / justificação</span></div>
        <NoxSelect
          value={prefs['player.subJustify']}
          options={[
            { value: 'auto', label: 'Automático' },
            { value: 'left', label: 'Esquerda' },
            { value: 'center', label: 'Centro' },
            { value: 'right', label: 'Direita' },
          ]}
          onchange={(v) => save('player.subJustify', String(v))}
        />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Sobrescrever estilo ASS</span></div>
        <NoxSelect
          value={prefs['player.subAssOverride']}
          options={[
            { value: 'no', label: 'Não' },
            { value: 'yes', label: 'Sim' },
            { value: 'scale', label: 'Apenas escala' },
            { value: 'force', label: 'Forçar' },
            { value: 'strip', label: 'Remover tags' },
          ]}
          onchange={(v) => save('player.subAssOverride', String(v))}
        />
      </div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Negrito</span></div><button type="button" role="switch" aria-checked={prefs['player.subBold']} class="nox-switch" class:on={prefs['player.subBold']} onclick={() => save('player.subBold', !prefs['player.subBold'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Itálico</span></div><button type="button" role="switch" aria-checked={prefs['player.subItalic']} class="nox-switch" class:on={prefs['player.subItalic']} onclick={() => save('player.subItalic', !prefs['player.subItalic'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir nas faixas pretas</span></div><button type="button" role="switch" aria-checked={prefs['player.subBlackBars']} class="nox-switch" class:on={prefs['player.subBlackBars']} onclick={() => save('player.subBlackBars', !prefs['player.subBlackBars'])}></button></div>
    </div>

    <div class="group-label">Cores, borda e sincronia</div>
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Cor do texto</span></div><div style="display:flex;gap:8px;align-items:center"><input type="color" value={hexRgbPart(prefs['player.subTextColor'])} oninput={(e) => save('player.subTextColor', (e.currentTarget as HTMLInputElement).value.toUpperCase())} /><button type="button" class="btn btn-ghost btn-sm" onclick={() => save('player.subTextColor', '#FFFFFF')}>Padrão</button></div></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Cor da borda</span></div><div style="display:flex;gap:8px;align-items:center"><input type="color" value={hexRgbPart(prefs['player.subBorderColor'])} oninput={(e) => save('player.subBorderColor', (e.currentTarget as HTMLInputElement).value.toUpperCase())} /><button type="button" class="btn btn-ghost btn-sm" onclick={() => save('player.subBorderColor', '#000000')}>Padrão</button></div></div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Estilo da borda</span></div>
        <NoxSelect
          value={prefs['player.subBorderStyle']}
          options={[
            { value: 'outline-and-shadow', label: 'Contorno e sombra' },
            { value: 'opaque-box', label: 'Caixa opaca' },
            { value: 'background-box', label: 'Caixa de fundo' },
          ]}
          onchange={(v) => save('player.subBorderStyle', String(v))}
        />
      </div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Espessura da borda ({prefs['player.subBorderSize']})</span></div><input type="range" min="0" max="10" step="1" value={prefs['player.subBorderSize']} oninput={(e) => save('player.subBorderSize', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Deslocamento da sombra ({prefs['player.subShadowOffset']})</span></div><input type="range" min="0" max="10" step="1" value={prefs['player.subShadowOffset']} oninput={(e) => save('player.subShadowOffset', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row" style="flex-wrap:wrap;gap:8px">
        <div class="pref-copy"><span class="pref-title">Cor de fundo ({hexAlphaPct(prefs['player.subBgColor'])}%)</span></div>
        <div style="display:flex;gap:8px;align-items:center">
          <input type="color" value={hexRgbPart(prefs['player.subBgColor'])} oninput={(e) => save('player.subBgColor', composeArgb((e.currentTarget as HTMLInputElement).value, hexAlphaPct(prefs['player.subBgColor'])))} />
          <input type="range" min="0" max="100" value={hexAlphaPct(prefs['player.subBgColor'])} oninput={(e) => save('player.subBgColor', composeArgb(hexRgbPart(prefs['player.subBgColor']), Number((e.currentTarget as HTMLInputElement).value)))} />
          <button type="button" class="btn btn-ghost btn-sm" onclick={() => save('player.subBgColor', '#00000000')}>Limpar</button>
        </div>
      </div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Atraso da legenda ({Number(prefs['player.subDelay']).toFixed(1)}s / {Math.round(Number(prefs['player.subDelay']) * 1000)} ms)</span></div><div style="display:flex;gap:6px;align-items:center"><input type="range" min="-30" max="30" step="0.1" value={prefs['player.subDelay']} oninput={(e) => save('player.subDelay', Number((e.currentTarget as HTMLInputElement).value))} /><button type="button" class="btn btn-ghost btn-sm" onclick={() => save('player.subDelay', 0)}>0</button></div></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Atraso da legenda secundária ({Number(prefs['player.subSecondaryDelay']).toFixed(1)}s)</span></div><div style="display:flex;gap:6px;align-items:center"><input type="range" min="-30" max="30" step="0.1" value={prefs['player.subSecondaryDelay']} oninput={(e) => save('player.subSecondaryDelay', Number((e.currentTarget as HTMLInputElement).value))} /><button type="button" class="btn btn-ghost btn-sm" onclick={() => save('player.subSecondaryDelay', 0)}>0</button></div></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Velocidade da legenda ({Number(prefs['player.subSpeed']).toFixed(2)}x)</span></div><div style="display:flex;gap:6px;align-items:center"><input type="range" min="0.5" max="2.0" step="0.05" value={prefs['player.subSpeed']} oninput={(e) => save('player.subSpeed', Number((e.currentTarget as HTMLInputElement).value))} /><button type="button" class="btn btn-ghost btn-sm" onclick={() => save('player.subSpeed', 1.0)}>1.0x</button></div></div>
    </div>
  {:else if sub === 'audio'}
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Idiomas de áudio preferidos</span></div><input class="nox-input" style="max-width:240px" value={prefs['player.audioLang']} onblur={(e) => save('player.audioLang', (e.currentTarget as HTMLInputElement).value)} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Corrigir tom ao acelerar áudio</span></div><button type="button" role="switch" aria-checked={prefs['player.audioPitch']} class="nox-switch" class:on={prefs['player.audioPitch']} onclick={() => save('player.audioPitch', !prefs['player.audioPitch'])}></button></div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Configuração de canais</span></div>
        <NoxSelect
          value={prefs['player.audioChannels']}
          options={[
            { value: 'auto-safe', label: 'Automático seguro' },
            { value: 'auto', label: 'Automático' },
            { value: 'stereo', label: 'Estéreo' },
            { value: 'mono', label: 'Mono' },
          ]}
          onchange={(v) => save('player.audioChannels', String(v))}
        />
      </div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Limite máximo de amplificação ({prefs['player.volumeBoostCap']}%)</span></div><input type="range" min="100" max="200" step="10" value={prefs['player.volumeBoostCap']} oninput={(e) => save('player.volumeBoostCap', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir volume em porcentagem (%)</span><span class="pref-sub">Desativado exibe em decibéis (dB)</span></div><button type="button" role="switch" aria-checked={prefs['player.displayVolPer']} class="nox-switch" class:on={prefs['player.displayVolPer']} onclick={() => save('player.displayVolPer', !prefs['player.displayVolPer'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Atraso de áudio ({Number(prefs['player.audioDelay'])} ms)</span></div><div style="display:flex;gap:6px;align-items:center"><input type="range" min="-5000" max="5000" step="50" value={prefs['player.audioDelay']} oninput={(e) => save('player.audioDelay', Number((e.currentTarget as HTMLInputElement).value))} /><button type="button" class="btn btn-ghost btn-sm" onclick={() => save('player.audioDelay', 0)}>0 ms</button></div></div>
    </div>
  {:else if sub === 'advanced'}
    <div class="group-label">Abrir link ou arquivo local</div>
    <div class="more-group-card">
      <div class="pref-row" style="flex-wrap:wrap;gap:10px">
        <div class="pref-copy"><span class="pref-title">Testar URL ou vídeo local no player imersivo</span></div>
        <div style="display:flex;gap:8px;flex:1;min-width:240px">
          <input class="nox-input" style="flex:1;height:36px" placeholder="https://... ou caminho local (.mp4, .mkv, .m3u8)" bind:value={testUrl} />
          <button class="btn btn-primary btn-sm" onclick={() => testUrl.trim() ? (onOpenUrlInPlayer ? onOpenUrlInPlayer(testUrl.trim(), 'Vídeo') : invoke('mpv_load', { source: testUrl.trim(), title: 'Vídeo', startSeconds: 0, subtitlePaths: [], headers: {} }).catch((e) => onNotify(String(e), 'err'))) : onNotify('Informe uma URL.', 'err')}>Abrir</button>
        </div>
      </div>
    </div>

    <div class="group-label">Player externo</div>
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Sempre usar player externo</span><span class="pref-sub">{extCaps?.mpvAvailable ? `mpv detectado em ${extCaps.mpvPath}` : 'mpv do sistema não encontrado no PATH (fallback via aplicativo padrão do SO)'}</span></div><button type="button" role="switch" aria-checked={prefs['player.alwaysExternal']} class="nox-switch" class:on={prefs['player.alwaysExternal']} onclick={() => save('player.alwaysExternal', !prefs['player.alwaysExternal'])}></button></div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Player externo preferido</span></div>
        <NoxSelect
          value={prefs['player.externalPlayer']}
          options={[
            { value: '', label: 'Automático (mpv se disponível)' },
            { value: 'mpv', label: 'mpv externo' },
            { value: 'system', label: 'Aplicativo padrão do sistema' },
          ]}
          onchange={(v) => save('player.externalPlayer', String(v))}
        />
      </div>
    </div>

    <div class="group-label">Streaming P2P (BitTorrent — opcional)</div>
    <div class="more-group-card">
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Permitir streaming P2P (BitTorrent)</span><span class="pref-sub">Desativado por padrão. Seu IP fica visível para outros pares quando ativado.</span></div>
        <button type="button" role="switch" aria-checked={p2pEnabled} class="nox-switch" class:on={p2pEnabled} onclick={() => applyP2p(!p2pEnabled)}></button>
      </div>
      {#if !p2pEnabled}
        <label style="display:flex;align-items:center;gap:8px;padding:0 16px 14px;font-size:0.84rem;color:var(--text-dim)">
          <input type="checkbox" bind:checked={p2pAck} /> Compreendo que BitTorrent expõe meu IP aos demais pares e desejo habilitar manualmente.
        </label>
      {/if}
    </div>

    <div class="group-label">Componentes / Downloads opcionais</div>
    <div class="more-group-card">
      <div class="pref-row">
        <div class="pref-copy">
          <span class="pref-title">Recursos essenciais já estão embutidos</span>
          <span class="pref-sub">Player de vídeo, motor de extensões e OCR base já vêm no pacote. Os itens abaixo são grandes e opcionais.</span>
        </div>
        <button type="button" class="btn btn-tonal btn-sm" onclick={refreshComponents}>Atualizar</button>
      </div>
      {#each optComponents as comp (compId(comp))}
        {@const cid = compId(comp)}
        {@const cname = compName(comp)}
        {@const cdesc = compDesc(comp)}
        {@const cver = compVersion(comp)}
        {@const partial = compHasPartial(comp)}
        {@const prog = compProgress[cid]}
        {@const isBusy = compBusyId === cid}
        {@const showBar = isBusy || Boolean(prog && prog.phase && prog.phase !== 'done' && prog.phase !== 'cancelled' && prog.phase !== 'error' && prog.phase !== 'idle')}
        <div class="pref-row" style="flex-wrap:wrap;gap:10px">
          <div class="pref-copy" style="flex:1;min-width:220px">
            <span class="pref-title">{cname}</span>
            <span class="pref-sub">{cdesc} • {comp.installed ? `Instalado (${comp.installedVersion || cver})` : (partial ? `Download parcial (${fmtMb(Number(comp.partBytes || 0))})` : (comp.downloadAvailable ? 'Disponível para download' : (comp.unavailableReason || 'Indisponível no momento')))}</span>
            {#if showBar}
              <div style="display:flex;align-items:center;gap:8px;margin-top:6px">
                <div class="comp-bar"><div class="comp-bar-fill" style={`width:${Math.max(0, Math.min(100, Number(prog?.percent ?? 0)))}%`}></div></div>
                <span style="font-size:0.75rem;color:var(--text-dim);white-space:nowrap">
                  {Math.round(Number(prog?.percent ?? 0))}%{#if prog?.totalBytes} · {fmtMb(prog.downloadedBytes)} / {fmtMb(prog.totalBytes)}{:else if prog?.downloadedBytes} · {fmtMb(prog.downloadedBytes)}{/if}
                </span>
              </div>
            {/if}
          </div>
          <div style="display:flex;gap:6px;flex-wrap:wrap">
            {#if isBusy}
              <button type="button" class="btn btn-danger btn-sm" onclick={async () => {
                try { await invoke('components_cancel', { id: cid }); onNotify(`Cancelando ${cname}...`, 'ok'); }
                catch (e) { onNotify(String(e), 'err'); }
              }}>Cancelar</button>
            {:else if comp.installed}
              <button type="button" class="btn btn-tonal btn-sm" disabled={Boolean(compBusyId)} onclick={async () => {
                compBusyId = cid;
                try { await invoke('components_repair', { id: cid }); onNotify(`${cname}: integridade verificada.`, 'ok'); }
                catch (e) { onNotify(String(e), 'err'); }
                finally { compBusyId = ''; await refreshComponents(); }
              }}>Reparar</button>
              <button type="button" class="btn btn-danger btn-sm" disabled={Boolean(compBusyId)} onclick={async () => {
                compBusyId = cid;
                try { await invoke('components_remove', { id: cid }); onNotify(`${cname} removido.`, 'ok'); }
                catch (e) { onNotify(String(e), 'err'); }
                finally { compBusyId = ''; await refreshComponents(); }
              }}>Remover</button>
            {:else}
              <button type="button" class="btn btn-primary btn-sm" disabled={!comp.downloadAvailable || Boolean(compBusyId)} onclick={async () => {
                compBusyId = cid;
                try { await invoke('components_install_or_resume', { id: cid }); onNotify(`${cname} instalado.`, 'ok'); }
                catch (e) { onNotify(String(e), 'err'); }
                finally { compBusyId = ''; await refreshComponents(); }
              }}>{partial ? 'Retomar' : 'Instalar'}</button>
              <button type="button" class="btn btn-ghost btn-sm" onclick={async () => {
                try { await invoke('components_set_declined', { id: cid, declined: true }); onNotify('Adiado. Você pode instalar quando quiser.', 'ok'); }
                catch {}
              }}>Agora não</button>
            {/if}
          </div>
        </div>
      {/each}
    </div>

    <div class="group-label">Configuração avançada MPV</div>
    <div class="more-group-card">
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Página de estatísticas inicial (tecla I)</span></div>
        <NoxSelect
          value={prefs['player.statsPage']}
          options={[
            { value: 0, label: 'Oculto' },
            { value: 1, label: '1 — Vídeo / Reprodução' },
            { value: 2, label: '2 — Decodificador / Cache' },
            { value: 3, label: '3 — Áudio / Legendas' },
            { value: 4, label: '4 — Resumo completo' },
          ]}
          onchange={(v) => save('player.statsPage', Number(v))}
        />
      </div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Scripts personalizados do MPV</span></div><button type="button" role="switch" aria-checked={prefs['player.mpvScripts']} class="nox-switch" class:on={prefs['player.mpvScripts']} onclick={() => save('player.mpvScripts', !prefs['player.mpvScripts'])}></button></div>
      <div style="padding:0 16px 16px;display:flex;flex-direction:column;gap:8px">
        <span style="font-size:0.88rem;font-weight:600">Linhas personalizadas (mpv.conf)</span>
        <textarea class="nox-input" rows="4" placeholder="ex.: profile=high-quality" value={prefs['player.mpvConf']} onblur={(e) => save('player.mpvConf', (e.currentTarget as HTMLTextAreaElement).value)}></textarea>
        <span style="font-size:0.88rem;font-weight:600;margin-top:6px">Atalhos personalizados (input.conf seguro)</span>
        <span style="font-size:0.78rem;color:var(--text-dim)">Comandos suportados: cycle pause, cycle mute, seek &lt;s&gt;, add volume &lt;n&gt;, add speed &lt;n&gt;, add sub-delay &lt;s&gt;, add audio-delay &lt;s&gt;, screenshot, stats, chapter-next, chapter-prev</span>
        <textarea class="nox-input" rows="4" placeholder="ex.: j seek -10&#10;l seek 10&#10;s screenshot" value={prefs['player.mpvInput']} onblur={(e) => save('player.mpvInput', (e.currentTarget as HTMLTextAreaElement).value)}></textarea>
      </div>
    </div>
  {/if}
</div>

<style>
  .set-col { display: flex; flex-direction: column; gap: 14px; }
  .sub-nav { display: flex; gap: 6px; flex-wrap: wrap; justify-content: center; }
  .group-label { font-size: 0.82rem; font-weight: 750; letter-spacing: 0.04em; text-transform: uppercase; color: var(--accent-text, var(--accent)); margin-top: 6px; padding-left: 4px; }
  .comp-bar { flex: 1; max-width: 240px; height: 6px; border-radius: 99px; background: rgba(var(--primary-rgb, 147, 51, 234), 0.22); overflow: hidden; }
  .comp-bar-fill { height: 100%; background: var(--accent); transition: width 120ms ease; }
</style>
