<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';

  interface Props {
    theme: 'obsidian' | 'amoled' | 'light';
    paused?: boolean;
  }

  let { theme, paused = false }: Props = $props();
  let canvas: HTMLCanvasElement | undefined = $state();
  let bgStyle = $state('NOX_COSMIC');
  let animEnabled = $state(true);
  let particleDensity = $state(42);
  let customDataUrl = $state('');

  $effect(() => {
    invoke<Record<string, string>>('get_all_app_settings').then(async (all) => {
      try { if (all['ui.backgroundStyle']) bgStyle = JSON.parse(all['ui.backgroundStyle']); } catch {}
      try { if (all['ui.backgroundAnimationsEnabled'] !== undefined) animEnabled = Boolean(JSON.parse(all['ui.backgroundAnimationsEnabled'])); } catch {}
      try { if (all['perf.particleDensity'] !== undefined) particleDensity = Number(JSON.parse(all['perf.particleDensity'])); } catch {}
      try {
        const rawPrimary = all['ui.customBgPath'] ? JSON.parse(all['ui.customBgPath']) : '';
        const rawAlt = !rawPrimary && all['appearance.customBackground'] ? JSON.parse(all['appearance.customBackground']) : '';
        const p = String(rawPrimary || rawAlt || '');
        if (p) customDataUrl = await invoke<string>('load_local_image_data_url', { path: p }).catch(() => '');
      } catch {}
    }).catch(() => {});

    const onBg = (e: Event) => {
      const d = (e as CustomEvent).detail || {};
      if (typeof d.bgStyle === 'string') bgStyle = d.bgStyle;
      if (typeof d.animated === 'boolean') animEnabled = d.animated;
      if (typeof d.customDataUrl === 'string') customDataUrl = d.customDataUrl;
    };
    const onPerf = (e: Event) => {
      const d = (e as CustomEvent).detail || {};
      if (d.key === 'perf.particleDensity') particleDensity = Number(d.value);
      if (d.key === 'perf.bgAnimMode') animEnabled = d.value !== 'DISABLED';
    };
    window.addEventListener('nox-bg-changed', onBg);
    window.addEventListener('nox-perf-changed', onPerf);
    return () => {
      window.removeEventListener('nox-bg-changed', onBg);
      window.removeEventListener('nox-perf-changed', onPerf);
    };
  });

  function halton(index: number, base: number): number {
    let f = 1; let r = 0; let i = index;
    while (i > 0) { f /= base; r += f * (i % base); i = Math.floor(i / base); }
    return r;
  }

  interface Particle {
    sx: number; sy: number; rad: number; alpha: number; spY: number; driftX: number; sway: number; phase: number; ang: number; layer: number;
  }

  const maxParticles: Particle[] = Array.from({ length: 90 }, (_, idx) => {
    const h1 = halton(idx + 5, 2);
    const h2 = halton(idx + 5, 3);
    const h3 = halton(idx + 5, 5);
    const layer = h3 < 0.38 ? 0 : h3 < 0.78 ? 1 : 2;
    return {
      sx: h1, sy: h2, layer,
      rad: layer === 0 ? 0.65 + h1 * 0.35 : layer === 1 ? 0.95 + h1 * 0.4 : 1.25 + h1 * 0.45,
      alpha: layer === 0 ? 0.28 + h2 * 0.2 : layer === 1 ? 0.46 + h2 * 0.24 : 0.66 + h2 * 0.24,
      spY: layer === 0 ? 0.008 + h3 * 0.007 : layer === 1 ? 0.015 + h3 * 0.01 : 0.022 + h3 * 0.013,
      driftX: (h3 - 0.5) * 0.004,
      sway: (layer + 1) * 3.5,
      phase: h1 * Math.PI * 2,
      ang: 0.4 + h2 * 0.55,
    };
  });

  // Precomputed 64x64 subtle dither tile to eliminate 8-bit diagonal gradient banding
  function makeDitherPattern(ctx: CanvasRenderingContext2D): CanvasPattern | null {
    const tile = document.createElement('canvas');
    tile.width = 64;
    tile.height = 64;
    const tctx = tile.getContext('2d');
    if (!tctx) return null;
    const img = tctx.createImageData(64, 64);
    let seed = 1337;
    for (let i = 0; i < img.data.length; i += 4) {
      seed = (seed * 1664525 + 1013904223) >>> 0;
      const v = (seed >>> 24) & 0xff;
      img.data[i] = v;
      img.data[i + 1] = v;
      img.data[i + 2] = v;
      img.data[i + 3] = 5; // ~2% subtle alpha
    }
    tctx.putImageData(img, 0, 0);
    return ctx.createPattern(tile, 'repeat');
  }

  const STATIC_GRAD: Record<string, string> = {
    NONE: '#000000',
    PNG_LATTICE_CITADEL: 'linear-gradient(160deg,#1e1b4b,#312e81,#000)',
    PNG_OBSIDIAN_NEBULA: 'linear-gradient(160deg,#3b0764,#1e0f34,#000)',
    PNG_GOLD_ECLIPSE: 'radial-gradient(circle at 60% 30%,#b45309,#18100a,#000)',
    PNG_AMETHYST_HORIZON: 'linear-gradient(180deg,#581c87,#0f071c)',
    PNG_MIDNIGHT_PRISM: 'linear-gradient(135deg,#0f172a,#4c1d95,#000)',
    AURORA_AMBIENT: 'linear-gradient(135deg,#064e3b,#3b0764,#000)',
    PETAL_STORM: 'linear-gradient(135deg,#4a044e,#1f0a1a,#000)',
    NEON_ORBIT: 'linear-gradient(135deg,#0c4a6e,#4c1d95,#000)',
    EVENT_HORIZON: 'radial-gradient(circle at 50% 50%,#7e22ce,#1e0a3c 45%,#000)',
    VOID_WEEPING_RED: 'radial-gradient(circle at 50% 35%,#7f1d1d,#090304 75%)',
    INK_WATER: 'linear-gradient(135deg,#1e293b,#020617)',
  };

  const isCustom = $derived((bgStyle === 'CUSTOM_PNG' || bgStyle === 'CUSTOM_GIF') && Boolean(customDataUrl));
  const useParticles = $derived(animEnabled && !paused && particleDensity > 0 && bgStyle !== 'NONE' && !bgStyle.startsWith('PNG_'));

  $effect(() => {
    const el = canvas;
    if (!el) return;
    const ctx = el.getContext('2d', { alpha: true });
    if (!ctx) return;

    let raf = 0;
    let lastDraw = 0;
    let disposed = false;
    const startMs = performance.now();
    const isDark = theme !== 'light';
    const isAmoled = theme === 'amoled';
    const ditherPat = makeDitherPattern(ctx);

    const resize = () => {
      const dpr = Math.min(window.devicePixelRatio || 1, 1.5);
      const w = el.clientWidth || window.innerWidth;
      const h = el.clientHeight || window.innerHeight;
      el.width = Math.max(1, Math.round(w * dpr));
      el.height = Math.max(1, Math.round(h * dpr));
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    };

    const backdropCache = new Map<string, HTMLCanvasElement>();

    function getCosmicBackdrop(themeMode: 'obsidian' | 'amoled' | 'light', dither: CanvasPattern | null): HTMLCanvasElement {
      const cached = backdropCache.get(themeMode);
      if (cached) return cached;
      const w = 256;
      const h = 512;
      const off = document.createElement('canvas');
      off.width = w;
      off.height = h;
      const octx = off.getContext('2d');
      if (!octx) return off;

      const d = themeMode !== 'light';
      const a = themeMode === 'amoled';

      const baseGrad = octx.createLinearGradient(0, 0, w, h);
      if (d) {
        if (a) {
          baseGrad.addColorStop(0, '#000000');
          baseGrad.addColorStop(0.5, '#080312');
          baseGrad.addColorStop(1, '#020005');
        } else {
          baseGrad.addColorStop(0, '#080412');
          baseGrad.addColorStop(0.5, '#100720');
          baseGrad.addColorStop(1, '#090414');
        }
      } else {
        baseGrad.addColorStop(0, '#FAF8FF');
        baseGrad.addColorStop(0.5, '#F3ECFF');
        baseGrad.addColorStop(1, '#FAF8FF');
      }
      octx.fillStyle = baseGrad;
      octx.fillRect(0, 0, w, h);

      const maxDim = h;
      const minDim = w;

      const gTop = octx.createRadialGradient(w * 0.5, h * 0.04, 0, w * 0.5, h * 0.04, maxDim * 0.56);
      if (d) {
        if (a) {
          gTop.addColorStop(0, 'rgba(88, 28, 135, 0.157)');
          gTop.addColorStop(0.5, 'rgba(59, 7, 100, 0.078)');
          gTop.addColorStop(1, 'rgba(0, 0, 0, 0)');
        } else {
          gTop.addColorStop(0, 'rgba(124, 58, 237, 0.243)');
          gTop.addColorStop(0.5, 'rgba(76, 29, 149, 0.110)');
          gTop.addColorStop(1, 'rgba(0, 0, 0, 0)');
        }
      } else {
        gTop.addColorStop(0, 'rgba(147, 51, 234, 0.078)');
        gTop.addColorStop(0.5, 'rgba(196, 181, 253, 0.024)');
        gTop.addColorStop(1, 'rgba(0, 0, 0, 0)');
      }
      octx.fillStyle = gTop;
      octx.fillRect(0, 0, w, h);

      const gRight = octx.createRadialGradient(w * 0.94, h * 0.42, 0, w * 0.94, h * 0.42, minDim * 0.62);
      if (d) {
        if (a) {
          gRight.addColorStop(0, 'rgba(107, 33, 168, 0.133)');
          gRight.addColorStop(0.5, 'rgba(59, 7, 100, 0.063)');
          gRight.addColorStop(1, 'rgba(0, 0, 0, 0)');
        } else {
          gRight.addColorStop(0, 'rgba(147, 51, 234, 0.212)');
          gRight.addColorStop(0.5, 'rgba(88, 28, 135, 0.094)');
          gRight.addColorStop(1, 'rgba(0, 0, 0, 0)');
        }
      } else {
        gRight.addColorStop(0, 'rgba(124, 58, 237, 0.055)');
        gRight.addColorStop(1, 'rgba(0, 0, 0, 0)');
      }
      octx.fillStyle = gRight;
      octx.fillRect(0, 0, w, h);

      const gBot = octx.createRadialGradient(w * 0.08, h * 0.88, 0, w * 0.08, h * 0.88, minDim * 0.62);
      if (d) {
        if (a) {
          gBot.addColorStop(0, 'rgba(88, 28, 135, 0.133)');
          gBot.addColorStop(0.5, 'rgba(46, 16, 101, 0.063)');
          gBot.addColorStop(1, 'rgba(0, 0, 0, 0)');
        } else {
          gBot.addColorStop(0, 'rgba(124, 58, 237, 0.196)');
          gBot.addColorStop(0.5, 'rgba(59, 7, 100, 0.086)');
          gBot.addColorStop(1, 'rgba(0, 0, 0, 0)');
        }
      } else {
        gBot.addColorStop(0, 'rgba(251, 191, 36, 0.047)');
        gBot.addColorStop(1, 'rgba(0, 0, 0, 0)');
      }
      octx.fillStyle = gBot;
      octx.fillRect(0, 0, w, h);

      if (d && !a) {
        const vig = octx.createRadialGradient(w * 0.5, h * 0.45, 0, w * 0.5, h * 0.45, maxDim * 0.78);
        vig.addColorStop(0, 'rgba(0, 0, 0, 0)');
        vig.addColorStop(1, 'rgba(4, 3, 9, 0.376)');
        octx.fillStyle = vig;
        octx.fillRect(0, 0, w, h);
      }

      if (dither) {
        octx.fillStyle = dither;
        octx.fillRect(0, 0, w, h);
      }

      backdropCache.set(themeMode, off);
      return off;
    }

    const drawFrame = (nowMs: number) => {
      const w = el.clientWidth || window.innerWidth;
      const h = el.clientHeight || window.innerHeight;
      ctx.clearRect(0, 0, w, h);
      if (!isCustom && !STATIC_GRAD[bgStyle]) {
        const backdrop = getCosmicBackdrop(theme, ditherPat);
        ctx.drawImage(backdrop, 0, 0, w, h);
      }
      const count = bgStyle === 'NONE' || bgStyle.startsWith('PNG_') ? 0 : Math.max(0, Math.min(90, particleDensity));
      if (count === 0) return;
      const tSec = !useParticles ? 8.5 : (nowMs - startMs) * 0.001;
      const rgb = isDark ? '255,255,255' : '107,33,168';
      const alphaScale = isDark ? 1 : 0.25;
      let halosDrawn = 0;
      for (let i = 0; i < count; i++) {
        const p = maxParticles[i];
        const y = (((p.sy + tSec * p.spY) % 1.06) - 0.03) * h;
        let rawX = (p.sx + tSec * p.driftX) % 1;
        if (rawX < 0) rawX += 1;
        const x = rawX * w + Math.sin(tSec * p.ang + p.phase) * p.sway;
        const a = Math.min(1, p.alpha * (0.84 + 0.16 * Math.sin(tSec * p.ang * 1.4 + p.phase)) * alphaScale);
        if (p.layer === 2 && halosDrawn < 6) {
          halosDrawn++;
          ctx.fillStyle = `rgba(${rgb},${(a * 0.18).toFixed(3)})`;
          ctx.beginPath();
          ctx.arc(x, y, p.rad * 1.9, 0, Math.PI * 2);
          ctx.fill();
        }
        ctx.fillStyle = `rgba(${rgb},${a.toFixed(3)})`;
        ctx.beginPath();
        ctx.arc(x, y, p.rad, 0, Math.PI * 2);
        ctx.fill();
      }
    };

    const scheduleTick = () => {
      if (disposed || !useParticles || raf !== 0) return;
      raf = requestAnimationFrame(tick);
    };

    const tick = (now: number) => {
      raf = 0;
      if (disposed || !useParticles || document.hidden) return;
      if (now - lastDraw >= 33) {
        drawFrame(now);
        lastDraw = now;
      }
      scheduleTick();
    };

    resize();
    drawFrame(performance.now());
    scheduleTick();
    const onResize = () => { resize(); drawFrame(performance.now()); };
    window.addEventListener('resize', onResize);
    return () => {
      disposed = true;
      if (raf) cancelAnimationFrame(raf);
      window.removeEventListener('resize', onResize);
    };
  });
</script>

{#if isCustom}
  <img
    src={customDataUrl}
    alt=""
    class="nox-custom-bg-img"
    decoding="async"
    aria-hidden="true"
  />
  <div class="nox-custom-scrim" class:light={theme === 'light'} aria-hidden="true"></div>
{:else if STATIC_GRAD[bgStyle]}
  <div class="nox-custom-bg" style={`background:${STATIC_GRAD[bgStyle]}`} aria-hidden="true"></div>
{/if}
<canvas bind:this={canvas} class="nox-cosmic-canvas" aria-hidden="true"></canvas>

<style>
  .nox-custom-bg { position: fixed; inset: 0; background-size: cover; background-position: center; pointer-events: none; z-index: 0; contain: strict; transform: translateZ(0); }
  .nox-custom-bg-img { position: fixed; inset: 0; width: 100%; height: 100%; object-fit: cover; object-position: center; pointer-events: none; z-index: 0; contain: strict; transform: translateZ(0); will-change: transform; }
  .nox-custom-scrim { position: fixed; inset: 0; background: rgba(0, 0, 0, 0.30); pointer-events: none; z-index: 0; contain: strict; transform: translateZ(0); }
  .nox-custom-scrim.light { background: rgba(255, 255, 255, 0.45); }
  .nox-cosmic-canvas { position: fixed; inset: 0; width: 100%; height: 100%; pointer-events: none; z-index: 0; contain: strict; transform: translateZ(0); }
</style>
