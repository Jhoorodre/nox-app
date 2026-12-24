<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import VideoPlayer from '../VideoPlayer.svelte';

  interface Props {
    playerOpenUrl: string;
    playerOpenTitle: string;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  }
  let { playerOpenUrl, playerOpenTitle, onNotify }: Props = $props();

  let sub = $state<'hub' | 'player' | 'gestures' | 'decoder' | 'subtitle' | 'audio' | 'advanced'>('hub');
  let prefs = $state<Record<string, any>>({
    'player.progressThreshold': 0.85,
    'player.preservePosition': true,
    'player.switchOnFailure': true,
    'player.autoPlayNext': true,
    'player.fullscreen': false,
    'player.hideControls': false,
    'player.timeToDisappear': 4000,
    'player.panelOpacity': 60,
    'player.rememberVolume': true,
    'player.skipSeen': false,
    'player.skipIntro': true,
    'player.defaultIntroLen': 85,
    'player.skipLength': 10,
    'player.smoothSeek': false,
    'player.speed': 1.0,
    'player.aspect': 'auto',
    'player.hwdec': true,
    'player.gpuNext': false,
    'player.anime4k': 'OFF',
    'player.debanding': 'NONE',
    'player.yuv420p': true,
    'player.cacheSec': 120,
    'player.subLang': 'pt-BR,pt,por,eng',
    'player.subFontSize': 55,
    'player.subScale': 1.0,
    'player.subBold': false,
    'player.subItalic': false,
    'player.subPos': 100,
    'player.subBlackBars': false,
    'player.subDelay': 0,
    'player.audioLang': 'jpn,ja,pt-BR,por,eng',
    'player.audioPitch': true,
    'player.audioChannels': 'auto-safe',
    'player.volumeBoostCap': 130,
    'player.mpvConf': '',
    'player.mpvScripts': false,
  });
  let testUrl = $state('');
  let p2pEnabled = $state(false);
  let p2pAck = $state(false);

  async function save(k: string, v: any) {
    prefs = { ...prefs, [k]: v };
    try { await invoke('set_app_setting', { key: k, valueJson: JSON.stringify(v) }); } catch {}
  }

  $effect(() => {
    for (const k of Object.keys(prefs)) {
      invoke<string | null>('get_app_setting', { key: k })
        .then((r) => { if (r !== null && r !== undefined) prefs = { ...prefs, [k]: JSON.parse(r) }; })
        .catch(() => {});
    }
    invoke<any>('torrent_get_policy').then((p) => { if (p) p2pEnabled = Boolean(p.p2pEnabled ?? p.enabled); }).catch(() => {});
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
      ['hub', 'Visão geral'],
      ['player', 'Reprodução'],
      ['gestures', 'Atalhos'],
      ['decoder', 'Decodificador'],
      ['subtitle', 'Legendas'],
      ['audio', 'Áudio'],
      ['advanced', 'Avançado'],
    ] as [id, label]}
      <button class="chip" class:active={sub === id} onclick={() => (sub = id as any)}>{label}</button>
    {/each}
  </div>

  {#if sub === 'hub'}
    <div class="more-group-card">
      <div class="pref-row" style="flex-wrap:wrap;gap:10px">
        <div class="pref-copy"><span class="pref-title">Reprodutor MPV incorporado</span><span class="pref-sub">Abra um arquivo local ou endereço de vídeo autorizado</span></div>
        <div style="display:flex;gap:8px;flex:1;min-width:260px">
          <input class="nox-input" style="flex:1;height:36px" placeholder="URL de vídeo (HTTPS) ou arquivo local..." bind:value={testUrl} />
          <button class="btn btn-primary btn-sm" onclick={() => testUrl.trim() ? invoke('mpv_load', { source: testUrl.trim(), title: 'Vídeo', startSeconds: 0, subtitlePaths: [], headers: {} }).catch((e) => onNotify(String(e), 'err')) : onNotify('Informe uma URL.', 'err')}>Abrir</button>
        </div>
      </div>
    </div>
    {#if playerOpenUrl || testUrl}
      <VideoPlayer sourceUrl={playerOpenUrl || testUrl} title={playerOpenTitle || 'Player MPV'} />
    {/if}
    <div class="group-label">BitTorrent opcional (desativado por padrão)</div>
    <div class="more-group-card">
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Permitir streaming P2P (BitTorrent)</span><span class="pref-sub">Seu IP fica visível para outros pares quando ativado.</span></div>
        <button class="nox-switch" class:on={p2pEnabled} onclick={() => applyP2p(!p2pEnabled)}></button>
      </div>
      {#if !p2pEnabled}
        <label style="display:flex;align-items:center;gap:8px;padding:0 16px 14px;font-size:0.84rem;color:var(--text-dim)">
          <input type="checkbox" bind:checked={p2pAck} /> Compreendo que BitTorrent expõe meu IP aos demais pares e desejo habilitar manualmente.
        </label>
      {/if}
    </div>
  {:else if sub === 'player'}
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Marcar episódio como assistido em</span></div><select class="nox-select" value={String(prefs['player.progressThreshold'])} onchange={(e) => save('player.progressThreshold', Number((e.currentTarget as HTMLSelectElement).value))}><option value="0.7">70%</option><option value="0.75">75%</option><option value="0.8">80%</option><option value="0.85">85% (Padrão)</option><option value="0.9">90%</option><option value="0.95">95%</option><option value="1">100%</option></select></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Retomar posição de reprodução</span></div><button class="nox-switch" class:on={prefs['player.preservePosition']} onclick={() => save('player.preservePosition', !prefs['player.preservePosition'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Reproduzir próximo episódio automaticamente</span></div><button class="nox-switch" class:on={prefs['player.autoPlayNext']} onclick={() => save('player.autoPlayNext', !prefs['player.autoPlayNext'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Trocar servidor automaticamente em falha</span></div><button class="nox-switch" class:on={prefs['player.switchOnFailure']} onclick={() => save('player.switchOnFailure', !prefs['player.switchOnFailure'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Abrir em tela cheia</span></div><button class="nox-switch" class:on={prefs['player.fullscreen']} onclick={() => save('player.fullscreen', !prefs['player.fullscreen'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Velocidade padrão</span></div><select class="nox-select" value={String(prefs['player.speed'])} onchange={(e) => save('player.speed', Number((e.currentTarget as HTMLSelectElement).value))}><option value="0.5">0.5x</option><option value="0.75">0.75x</option><option value="1">1.0x</option><option value="1.25">1.25x</option><option value="1.5">1.5x</option><option value="2">2.0x</option></select></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Proporção de tela</span></div><select class="nox-select" value={prefs['player.aspect']} onchange={(e) => save('player.aspect', (e.currentTarget as HTMLSelectElement).value)}><option value="auto">Automática</option><option value="16:9">16:9</option><option value="4:3">4:3</option><option value="fit">Ajustar</option><option value="zoom">Preencher</option></select></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Lembrar volume</span></div><button class="nox-switch" class:on={prefs['player.rememberVolume']} onclick={() => save('player.rememberVolume', !prefs['player.rememberVolume'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Botão pular abertura (intro)</span></div><button class="nox-switch" class:on={prefs['player.skipIntro']} onclick={() => save('player.skipIntro', !prefs['player.skipIntro'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Opacidade dos controles ({prefs['player.panelOpacity']}%)</span></div><input type="range" min="10" max="100" value={prefs['player.panelOpacity']} oninput={(e) => save('player.panelOpacity', Number((e.currentTarget as HTMLInputElement).value))} /></div>
    </div>
  {:else if sub === 'gestures'}
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Salto rápido (setas ← / →)</span></div><select class="nox-select" value={String(prefs['player.skipLength'])} onchange={(e) => save('player.skipLength', Number((e.currentTarget as HTMLSelectElement).value))}><option value="5">5 seg</option><option value="10">10 seg</option><option value="15">15 seg</option><option value="30">30 seg</option></select></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Duração padrão da abertura ({prefs['player.defaultIntroLen']}s)</span></div><input type="range" min="30" max="180" value={prefs['player.defaultIntroLen']} oninput={(e) => save('player.defaultIntroLen', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Busca suave (smooth seek)</span></div><button class="nox-switch" class:on={prefs['player.smoothSeek']} onclick={() => save('player.smoothSeek', !prefs['player.smoothSeek'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Atalhos ativos</span><span class="pref-sub">Espaço: pausar/reproduzir • F: tela cheia • M: mudo • S: legendas • A: áudio • ESC: sair</span></div></div>
    </div>
  {:else if sub === 'decoder'}
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Decodificação por hardware (HWDec)</span><span class="pref-sub">VA-API (Linux AMD/Intel) • D3D11VA (Windows 11)</span></div><button class="nox-switch" class:on={prefs['player.hwdec']} onclick={() => save('player.hwdec', !prefs['player.hwdec'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Renderizador gpu-next</span></div><button class="nox-switch" class:on={prefs['player.gpuNext']} onclick={() => save('player.gpuNext', !prefs['player.gpuNext'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Anime4K (upscale)</span></div><select class="nox-select" value={prefs['player.anime4k']} onchange={(e) => save('player.anime4k', (e.currentTarget as HTMLSelectElement).value)}><option value="OFF">Desativado</option><option value="FAST">Rápido</option><option value="QUALITY">Alta qualidade</option></select></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Debanding</span></div><select class="nox-select" value={prefs['player.debanding']} onchange={(e) => save('player.debanding', (e.currentTarget as HTMLSelectElement).value)}><option value="NONE">Desativado</option><option value="CPU">CPU</option><option value="GPU">GPU</option></select></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Usar formato YUV420p</span></div><button class="nox-switch" class:on={prefs['player.yuv420p']} onclick={() => save('player.yuv420p', !prefs['player.yuv420p'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Buffer / Cache ({prefs['player.cacheSec']}s)</span></div><input type="range" min="15" max="600" step="15" value={prefs['player.cacheSec']} oninput={(e) => save('player.cacheSec', Number((e.currentTarget as HTMLInputElement).value))} /></div>
    </div>
  {:else if sub === 'subtitle'}
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Idiomas preferidos</span></div><input class="nox-input" style="max-width:240px" value={prefs['player.subLang']} onblur={(e) => save('player.subLang', (e.currentTarget as HTMLInputElement).value)} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Tamanho da fonte ({prefs['player.subFontSize']})</span></div><input type="range" min="24" max="96" value={prefs['player.subFontSize']} oninput={(e) => save('player.subFontSize', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Posição vertical ({prefs['player.subPos']}%)</span></div><input type="range" min="20" max="100" value={prefs['player.subPos']} oninput={(e) => save('player.subPos', Number((e.currentTarget as HTMLInputElement).value))} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Negrito</span></div><button class="nox-switch" class:on={prefs['player.subBold']} onclick={() => save('player.subBold', !prefs['player.subBold'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Itálico</span></div><button class="nox-switch" class:on={prefs['player.subItalic']} onclick={() => save('player.subItalic', !prefs['player.subItalic'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir nas faixas pretas</span></div><button class="nox-switch" class:on={prefs['player.subBlackBars']} onclick={() => save('player.subBlackBars', !prefs['player.subBlackBars'])}></button></div>
    </div>
  {:else if sub === 'audio'}
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Idiomas de áudio preferidos</span></div><input class="nox-input" style="max-width:240px" value={prefs['player.audioLang']} onblur={(e) => save('player.audioLang', (e.currentTarget as HTMLInputElement).value)} /></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Corrigir tom ao acelerar áudio</span></div><button class="nox-switch" class:on={prefs['player.audioPitch']} onclick={() => save('player.audioPitch', !prefs['player.audioPitch'])}></button></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Configuração de canais</span></div><select class="nox-select" value={prefs['player.audioChannels']} onchange={(e) => save('player.audioChannels', (e.currentTarget as HTMLSelectElement).value)}><option value="auto-safe">Automático seguro</option><option value="auto">Automático</option><option value="stereo">Estéreo</option><option value="mono">Mono</option></select></div>
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Limite máximo de amplificação ({prefs['player.volumeBoostCap']}%)</span></div><input type="range" min="100" max="200" step="10" value={prefs['player.volumeBoostCap']} oninput={(e) => save('player.volumeBoostCap', Number((e.currentTarget as HTMLInputElement).value))} /></div>
    </div>
  {:else if sub === 'advanced'}
    <div class="more-group-card">
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Scripts personalizados do MPV</span></div><button class="nox-switch" class:on={prefs['player.mpvScripts']} onclick={() => save('player.mpvScripts', !prefs['player.mpvScripts'])}></button></div>
      <div style="padding:0 16px 16px;display:flex;flex-direction:column;gap:8px">
        <span style="font-size:0.88rem;font-weight:600">Configuração personalizada (mpv.conf)</span>
        <textarea class="nox-input" rows="4" placeholder="ex.: profile=high-quality" value={prefs['player.mpvConf']} onblur={(e) => save('player.mpvConf', (e.currentTarget as HTMLTextAreaElement).value)}></textarea>
      </div>
    </div>
  {/if}
</div>

<style>
  .set-col { display: flex; flex-direction: column; gap: 14px; }
  .sub-nav { display: flex; gap: 6px; flex-wrap: wrap; justify-content: center; }
  .group-label { font-size: 0.82rem; font-weight: 750; letter-spacing: 0.04em; text-transform: uppercase; color: var(--accent); margin-top: 6px; padding-left: 4px; }
</style>
