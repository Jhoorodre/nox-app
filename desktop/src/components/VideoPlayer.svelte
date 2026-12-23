<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { tick } from 'svelte';
  import Icon from './Icon.svelte';
  import type { PlayerStatus } from '../lib/types';

  interface Props {
    sourceUrl?: string;
    title?: string;
    onClose?: () => void;
    onProgress?: (posSec: number, durSec: number) => void;
  }

  let { sourceUrl = '', title = '', onClose, onProgress }: Props = $props();

  let inputUrl = $state('');
  let status = $state<PlayerStatus>({
    embeddedAvailable: false,
    backendName: 'libmpv',
    playing: false,
    paused: true,
    title: '',
    positionSec: 0,
    durationSec: 0,
    volume: 100,
    muted: false,
    speed: 1,
    hwdecCurrent: 'auto',
    width: 0,
    height: 0,
    audioTracks: [],
    subtitleTracks: [],
    activeAudio: -1,
    activeSub: -1,
  });

  let canvas: HTMLCanvasElement | undefined = $state();
  let videoEl: HTMLVideoElement | undefined = $state();
  let playerRoot: HTMLDivElement | undefined = $state();
  let useHtml5Fallback = $state(false);
  let errorMsg = $state('');
  let showHud = $state(true);
  let hudTimer: number | undefined;
  let pollTimer: number | undefined;
  let frameActive = false;
  let hwdecMode = $state('auto-copy');
  let audioDelaySec = $state(0);
  let subDelaySec = $state(0);

  $effect(() => {
    if (!playerRoot) return;
    const ro = new ResizeObserver((entries) => {
      const rect = entries[0]?.contentRect;
      if (!rect) return;
      const dpr = Math.min(window.devicePixelRatio || 1, 2);
      const w = Math.max(320, Math.min(3840, Math.round(rect.width * dpr)));
      const h = Math.max(180, Math.min(2160, Math.round(rect.height * dpr)));
      invoke('mpv_set_render_size', { width: w, height: h }).catch(() => {});
    });
    ro.observe(playerRoot);
    return () => ro.disconnect();
  });

  $effect(() => {
    if (sourceUrl) {
      inputUrl = sourceUrl;
      openMedia(sourceUrl, title || 'Project Nox Video');
    }
  });

  $effect(() => {
    invoke<PlayerStatus>('mpv_get_status')
      .then((s) => (status = s))
      .catch(() => {});
    return () => {
      frameActive = false;
      if (pollTimer) clearInterval(pollTimer);
      if (hudTimer) clearTimeout(hudTimer);
    };
  });

  function fmtTime(sec: number): string {
    const s = Math.max(0, Math.floor(sec || 0));
    const h = Math.floor(s / 3600);
    const m = Math.floor((s % 3600) / 60);
    const rem = s % 60;
    const mm = String(m).padStart(2, '0');
    const ss = String(rem).padStart(2, '0');
    return h > 0 ? `${h}:${mm}:${ss}` : `${mm}:${ss}`;
  }

  function pingHud() {
    showHud = true;
    if (hudTimer) clearTimeout(hudTimer);
    hudTimer = window.setTimeout(() => {
      if (status.playing && !status.paused) showHud = false;
    }, 3000);
  }

  async function renderLoop() {
    if (!frameActive) return;
    if (!canvas) {
      requestAnimationFrame(() => renderLoop());
      return;
    }
    const ctx = canvas.getContext('2d');
    if (!ctx) {
      requestAnimationFrame(() => renderLoop());
      return;
    }
    try {
      const raw = await invoke<ArrayBuffer | Uint8Array | number[]>('mpv_get_frame');
      let bytes: Uint8Array | null = null;
      if (raw instanceof ArrayBuffer) {
        bytes = new Uint8Array(raw);
      } else if (raw instanceof Uint8Array) {
        bytes = raw;
      } else if (Array.isArray(raw)) {
        bytes = Uint8Array.from(raw);
      }
      if (bytes && bytes.byteLength > 8) {
        const dv = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
        const w = dv.getUint32(0, true);
        const h = dv.getUint32(4, true);
        if (w > 0 && h > 0 && bytes.byteLength === 8 + w * h * 4) {
          if (canvas.width !== w || canvas.height !== h) {
            canvas.width = w;
            canvas.height = h;
          }
          const pixels = new Uint8ClampedArray(bytes.buffer, bytes.byteOffset + 8, w * h * 4);
          ctx.putImageData(new ImageData(pixels, w, h), 0, 0);
        }
      }
    } catch {
      // Transient frame miss ignored
    }
    if (frameActive) {
      requestAnimationFrame(() => setTimeout(renderLoop, 28));
    }
  }

  async function openMedia(url: string, mediaTitle: string) {
    if (!url.trim()) return;
    errorMsg = '';
    useHtml5Fallback = false;
    try {
      const st = await invoke<PlayerStatus>('mpv_load', {
        source: url.trim(),
        title: mediaTitle,
        startSeconds: 0,
        subtitlePaths: [],
        headers: {},
      });
      status = st;
      if (st.embeddedAvailable) {
        frameActive = true;
        await tick();
        renderLoop();
        if (pollTimer) clearInterval(pollTimer);
        pollTimer = window.setInterval(async () => {
          try {
            const next = await invoke<PlayerStatus>('mpv_get_status');
            status = next;
            onProgress?.(next.positionSec, next.durationSec);
          } catch {}
        }, 500);
      } else {
        // Fallback to integrated WebView HTML5 media element (still inside Project Nox!)
        useHtml5Fallback = true;
      }
    } catch (e) {
      errorMsg = typeof e === 'string' ? e : 'Não foi possível iniciar o vídeo.';
      useHtml5Fallback = true;
    }
  }

  async function togglePlay() {
    if (useHtml5Fallback && videoEl) {
      if (videoEl.paused) await videoEl.play();
      else videoEl.pause();
      return;
    }
    status = await invoke<PlayerStatus>('mpv_command_action', { action: 'toggle_pause', value: '' });
  }

  async function seekDelta(delta: number) {
    if (useHtml5Fallback && videoEl) {
      videoEl.currentTime = Math.max(0, videoEl.currentTime + delta);
      return;
    }
    status = await invoke<PlayerStatus>('mpv_command_action', { action: 'seek_relative', value: String(delta) });
  }

  async function seekTo(sec: number) {
    if (useHtml5Fallback && videoEl) {
      videoEl.currentTime = sec;
      return;
    }
    status = await invoke<PlayerStatus>('mpv_command_action', { action: 'seek_absolute', value: String(sec) });
  }

  async function setSpeed(spd: number) {
    if (useHtml5Fallback && videoEl) videoEl.playbackRate = spd;
    else status = await invoke<PlayerStatus>('mpv_command_action', { action: 'set_speed', value: String(spd) });
  }

  async function setVolume(vol: number) {
    if (useHtml5Fallback && videoEl) videoEl.volume = Math.max(0, Math.min(1, vol / 100));
    else status = await invoke<PlayerStatus>('mpv_command_action', { action: 'set_volume', value: String(vol) });
  }

  async function toggleMute() {
    if (useHtml5Fallback && videoEl) videoEl.muted = !videoEl.muted;
    else status = await invoke<PlayerStatus>('mpv_command_action', { action: 'toggle_mute', value: '' });
  }

  async function setAudioTrack(id: number) {
    status = await invoke<PlayerStatus>('mpv_command_action', { action: 'set_aid', value: String(id) });
  }

  async function setSubTrack(id: number) {
    status = await invoke<PlayerStatus>('mpv_command_action', { action: 'set_sid', value: String(id) });
  }

  async function setHwdec(mode: string) {
    hwdecMode = mode;
    status = await invoke<PlayerStatus>('mpv_command_action', { action: 'set_hwdec', value: mode });
  }

  async function nudgeDelay(kind: 'audio' | 'sub', delta: number) {
    if (kind === 'audio') {
      audioDelaySec = +(audioDelaySec + delta).toFixed(2);
      status = await invoke<PlayerStatus>('mpv_command_action', { action: 'set_audio_delay', value: String(audioDelaySec) });
    } else {
      subDelaySec = +(subDelaySec + delta).toFixed(2);
      status = await invoke<PlayerStatus>('mpv_command_action', { action: 'set_sub_delay', value: String(subDelaySec) });
    }
  }

  function togglePip() {
    if (document.pictureInPictureElement) {
      document.exitPictureInPicture?.().catch(() => {});
    } else if (videoEl && 'requestPictureInPicture' in videoEl) {
      (videoEl as HTMLVideoElement).requestPictureInPicture?.().catch(() => {});
    }
  }

  function toggleFullscreen() {
    if (!document.fullscreenElement) playerRoot?.requestFullscreen?.();
    else document.exitFullscreen?.();
  }

  function onKey(e: KeyboardEvent) {
    if (e.target instanceof HTMLInputElement || e.target instanceof HTMLSelectElement) return;
    if (e.key === ' ') { e.preventDefault(); togglePlay(); }
    else if (e.key === 'ArrowRight') seekDelta(10);
    else if (e.key === 'ArrowLeft') seekDelta(-10);
    else if (e.key === 'ArrowUp') { e.preventDefault(); setVolume(Math.min(130, (status.volume || 100) + 5)); }
    else if (e.key === 'ArrowDown') { e.preventDefault(); setVolume(Math.max(0, (status.volume || 100) - 5)); }
    else if (e.key === '[') setSpeed(Math.max(0.5, +(status.speed - 0.25).toFixed(2)));
    else if (e.key === ']') setSpeed(Math.min(3.0, +(status.speed + 0.25).toFixed(2)));
    else if (e.key === 'm' || e.key === 'M') toggleMute();
    else if (e.key === 'f' || e.key === 'F') toggleFullscreen();
    else if (e.key === 'p' || e.key === 'P') togglePip();
    else if (e.key === 'a') nudgeDelay('audio', 0.1);
    else if (e.key === 'A') nudgeDelay('audio', -0.1);
    else if (e.key === 'z') nudgeDelay('sub', -0.1);
    else if (e.key === 'Z') nudgeDelay('sub', 0.1);
  }
</script>

<svelte:window onkeydown={onKey} />

<div
  class="player-root"
  bind:this={playerRoot}
  onmousemove={pingHud}
  role="region"
  aria-label="Player de vídeo Project Nox"
>
  <div class="player-viewport">
    {#if useHtml5Fallback && inputUrl}
      <video
        bind:this={videoEl}
        src={inputUrl}
        autoplay
        playsinline
        class="player-media"
        ontimeupdate={() => {
          if (!videoEl) return;
          status = { ...status, positionSec: videoEl.currentTime, durationSec: videoEl.duration || 0, paused: videoEl.paused, playing: !videoEl.paused };
          onProgress?.(videoEl.currentTime, videoEl.duration || 0);
        }}
      >
        <track kind="captions" />
      </video>
    {:else if status.playing}
      <canvas bind:this={canvas} class="player-media"></canvas>
    {:else}
      <div class="player-idle">
        <div class="idle-ring"><Icon name="anime" size={38} /></div>
        <p>Cole um link de vídeo ou selecione um episódio</p>
        <div class="idle-open-row">
          <input class="nox-input" placeholder="https://... ou caminho local (.mp4, .mkv, .m3u8)" bind:value={inputUrl} />
          <button class="btn btn-accent" onclick={() => openMedia(inputUrl, title || 'Project Nox')}>
            <Icon name="play" size={16} /> Reproduzir
          </button>
        </div>
      </div>
    {/if}

    {#if errorMsg}
      <div class="player-err">{errorMsg}</div>
    {/if}

    {#if status.playing || useHtml5Fallback}
      <div class={['hud-top', !showHud && 'hidden']}>
        {#if onClose}
          <button class="icon-btn" onclick={onClose} title="Voltar"><Icon name="back" /></button>
        {/if}
        <span class="hud-title">{status.title || title || 'Reproduzindo'}</span>
      </div>

      <div class={['hud-bottom', !showHud && 'hidden']}>
        <input
          type="range"
          min="0"
          max={Math.max(1, status.durationSec)}
          step="0.5"
          value={status.positionSec}
          class="seek-slider"
          oninput={(e) => seekTo(Number((e.target as HTMLInputElement).value))}
        />
        <div class="hud-controls">
          <button class="icon-btn" onclick={() => seekDelta(-10)} title="-10s"><Icon name="skipPrev" /></button>
          <button class="btn-play-round" onclick={togglePlay} title={status.paused ? 'Reproduzir' : 'Pausar'}>
            <Icon name={status.paused ? 'play' : 'pause'} size={22} />
          </button>
          <button class="icon-btn" onclick={() => seekDelta(10)} title="+10s"><Icon name="skipNext" /></button>
          <span class="time-label">{fmtTime(status.positionSec)} / {fmtTime(status.durationSec)}</span>

          <div class="hud-spacer"></div>

          <button class="icon-btn" onclick={toggleMute} title="Mudo">
            <Icon name={status.muted || status.volume === 0 ? 'mute' : 'volume'} />
          </button>
          <input
            type="range"
            min="0"
            max="130"
            value={status.volume}
            class="vol-slider"
            oninput={(e) => setVolume(Number((e.target as HTMLInputElement).value))}
          />

          <select class="hud-select" value={hwdecMode} onchange={(e) => setHwdec((e.target as HTMLSelectElement).value)} title="Aceleração de hardware">
            <option value="auto-copy">HW Auto</option>
            <option value="vaapi-copy">VA-API</option>
            <option value="vulkan-copy">Vulkan</option>
            <option value="d3d11va-copy">D3D11VA</option>
            <option value="dxva2-copy">DXVA2</option>
            <option value="no">SW</option>
          </select>
          <select class="hud-select" value={status.speed} onchange={(e) => setSpeed(Number((e.target as HTMLSelectElement).value))}>
            <option value={0.5}>0.5x</option>
            <option value={0.75}>0.75x</option>
            <option value={1}>1.0x</option>
            <option value={1.25}>1.25x</option>
            <option value={1.5}>1.5x</option>
            <option value={2}>2.0x</option>
          </select>

          {#if status.audioTracks.length > 0}
            <select class="hud-select" value={status.activeAudio > 0 ? status.activeAudio : (status.audioTracks[0]?.id ?? 0)} onchange={(e) => setAudioTrack(Number((e.target as HTMLSelectElement).value))}>
              {#each status.audioTracks as tr}
                <option value={tr.id}>{(tr.lang || tr.title || `Áudio ${tr.id}`).toUpperCase()}</option>
              {/each}
            </select>
          {/if}

          {#if status.subtitleTracks.length > 0}
            <select class="hud-select" value={status.activeSub > 0 ? status.activeSub : 0} onchange={(e) => setSubTrack(Number((e.target as HTMLSelectElement).value))}>
              <option value={0}>Sem leg.</option>
              {#each status.subtitleTracks as tr}
                <option value={tr.id}>{(tr.lang || tr.title || `Leg. ${tr.id}`).toUpperCase()}</option>
              {/each}
            </select>
          {/if}

          <button class="icon-btn" onclick={toggleFullscreen} title="Tela cheia"><Icon name="fullscreen" /></button>
        </div>
      </div>
    {/if}
  </div>
</div>

<style>
  .player-root {
    display: flex;
    flex-direction: column;
    width: 100%;
    height: 100%;
    min-height: 440px;
    background: #000;
    border-radius: var(--radius-lg);
    overflow: hidden;
    border: 1px solid var(--outline-variant);
  }
  .player-viewport {
    position: relative;
    flex: 1;
    display: flex;
    align-items: center;
    justify-content: center;
    background: #000;
    overflow: hidden;
  }
  .player-media {
    width: 100%;
    height: 100%;
    object-fit: contain;
    display: block;
    background: #000;
  }
  .player-idle {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 14px;
    padding: 28px;
    max-width: 560px;
    width: 100%;
    text-align: center;
    color: var(--text-muted);
  }
  .idle-ring {
    width: 72px;
    height: 72px;
    border-radius: 50%;
    background: rgba(147, 51, 234, 0.2);
    border: 1px solid rgba(147, 51, 234, 0.45);
    color: var(--accent);
    display: flex;
    align-items: center;
    justify-content: center;
  }
  .idle-open-row {
    display: flex;
    gap: 8px;
    width: 100%;
  }
  .player-err {
    position: absolute;
    top: 56px;
    padding: 6px 14px;
    border-radius: var(--radius-pill);
    background: var(--error-container);
    color: var(--on-error-container);
    font-size: 12px;
  }
  .hud-top, .hud-bottom {
    position: absolute;
    inset-inline: 0;
    padding: 12px 16px;
    transition: opacity 200ms ease;
    display: flex;
  }
  .hud-top {
    top: 0;
    align-items: center;
    gap: 10px;
    background: linear-gradient(to bottom, rgba(0, 0, 0, 0.8), transparent);
  }
  .hud-bottom {
    bottom: 0;
    flex-direction: column;
    gap: 8px;
    background: linear-gradient(to top, rgba(0, 0, 0, 0.88), transparent);
  }
  .hidden {
    opacity: 0;
    pointer-events: none;
  }
  .hud-title {
    font-size: 14px;
    font-weight: 600;
    color: #fff;
  }
  .hud-controls {
    display: flex;
    align-items: center;
    gap: 6px;
  }
  .btn-play-round {
    width: 40px;
    height: 40px;
    border-radius: 50%;
    border: none;
    background: var(--accent);
    color: var(--on-accent);
    display: inline-flex;
    align-items: center;
    justify-content: center;
  }
  .seek-slider, .vol-slider {
    accent-color: var(--accent);
    cursor: pointer;
  }
  .seek-slider {
    width: 100%;
  }
  .vol-slider {
    width: 78px;
  }
  .time-label {
    font-size: 12px;
    font-variant-numeric: tabular-nums;
    color: #fff;
    margin-inline-start: 4px;
  }
  .hud-spacer {
    flex: 1;
  }
  .hud-select {
    color-scheme: dark;
    background: rgba(18, 10, 31, 0.92);
    color: #fff;
    border: 1px solid rgba(255, 255, 255, 0.28);
    border-radius: 8px;
    padding: 4px 8px;
    font-size: 12px;
    min-width: 72px;
  }
  .hud-select option {
    background: #120a1f;
    color: #fff;
  }
</style>
