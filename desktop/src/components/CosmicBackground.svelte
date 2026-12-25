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

  // Non-reactive scroll flag so scrolling NEVER tears down/resizes the canvas $effect!
  let isScrolling = false;
  let resumeLoopFn: (() => void) | null = null;

  $effect(() => {
    invoke<Record<string, string>>('get_all_app_settings').then(async (all) => {
      try { if (all['ui.backgroundStyle']) bgStyle = JSON.parse(all['ui.backgroundStyle']); } catch {}
      try { if (all['ui.backgroundAnimationsEnabled'] !== undefined) animEnabled = Boolean(JSON.parse(all['ui.backgroundAnimationsEnabled'])); } catch {}
      try { if (all['perf.particleDensity'] !== undefined) particleDensity = Number(JSON.parse(all['perf.particleDensity'])); } catch {}
      try {
        const p = all['ui.customBgPath'] ? JSON.parse(all['ui.customBgPath']) : '';
        if (p) customDataUrl = await invoke<string>('load_local_image_data_url', { path: p }).catch(() => '');
      } catch {}
    }).catch(() => {});

    let scrollTimer: number | undefined;
    const onScrollAny = () => {
      isScrolling = true;
      if (scrollTimer) clearTimeout(scrollTimer);
      scrollTimer = window.setTimeout(() => {
        isScrolling = false;
        resumeLoopFn?.();
      }, 150);
    };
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
    window.addEventListener('scroll', onScrollAny, { capture: true, passive: true });
    window.addEventListener('wheel', onScrollAny, { passive: true });
    window.addEventListener('nox-bg-changed', onBg);
    window.addEventListener('nox-perf-changed', onPerf);
    return () => {
      if (scrollTimer) clearTimeout(scrollTimer);
      window.removeEventListener('scroll', onScrollAny, { capture: true } as EventListenerOptions);
      window.removeEventListener('wheel', onScrollAny);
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

    const drawFrame = (nowMs: number) => {
      const w = el.clientWidth || window.innerWidth;
      const h = el.clientHeight || window.innerHeight;
      ctx.clearRect(0, 0, w, h);
      if (!isCustom && !STATIC_GRAD[bgStyle]) {
        if (isDark && isAmoled) {
          ctx.fillStyle = '#000000';
          ctx.fillRect(0, 0, w, h);
        } else {
          const grad = ctx.createRadialGradient(w * 0.5, h * 0.35, 0, w * 0.5, h * 0.5, Math.max(w, h) * 0.78);
          if (isDark) { grad.addColorStop(0, '#130926'); grad.addColorStop(0.55, '#0b0518'); grad.addColorStop(1, '#07030f'); }
          else { grad.addColorStop(0, '#FFFFFF'); grad.addColorStop(0.55, '#F5F0FF'); grad.addColorStop(1, '#EDE5FF'); }
          ctx.fillStyle = grad;
          ctx.fillRect(0, 0, w, h);
          if (ditherPat) {
            ctx.fillStyle = ditherPat;
            ctx.fillRect(0, 0, w, h);
          }
        }
      }
      const count = bgStyle === 'NONE' || bgStyle.startsWith('PNG_') ? 0 : Math.max(0, Math.min(90, particleDensity));
      if (count === 0) return;
      const tSec = !useParticles ? 8.5 : (nowMs - startMs) * 0.001;
      const rgb = isDark ? '255,255,255' : '107,33,168';
      const alphaScale = isDark ? 1 : 0.25;
      for (let i = 0; i < count; i++) {
        const p = maxParticles[i];
        const y = (((p.sy + tSec * p.spY) % 1.06) - 0.03) * h;
        let rawX = (p.sx + tSec * p.driftX) % 1;
        if (rawX < 0) rawX += 1;
        const x = rawX * w + Math.sin(tSec * p.ang + p.phase) * p.sway;
        const a = Math.min(1, p.alpha * (0.84 + 0.16 * Math.sin(tSec * p.ang * 1.4 + p.phase)) * alphaScale);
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
      if (isScrolling) return; // paused cleanly until scroll timer calls resumeLoopFn()
      if (now - lastDraw >= 33) {
        drawFrame(now);
        lastDraw = now;
      }
      scheduleTick();
    };

    resumeLoopFn = scheduleTick;
    resize();
    drawFrame(performance.now());
    scheduleTick();
    const onResize = () => { resize(); drawFrame(performance.now()); };
    window.addEventListener('resize', onResize);
    return () => {
      disposed = true;
      resumeLoopFn = null;
      if (raf) cancelAnimationFrame(raf);
      window.removeEventListener('resize', onResize);
    };
  });
</script>

{#if isCustom}
  <div class="nox-custom-bg" style={`background-image:url(${customDataUrl})`} aria-hidden="true"></div>
  <div class="nox-custom-scrim" class:light={theme === 'light'} aria-hidden="true"></div>
{:else if STATIC_GRAD[bgStyle]}
  <div class="nox-custom-bg" style={`background:${STATIC_GRAD[bgStyle]}`} aria-hidden="true"></div>
{/if}
<canvas bind:this={canvas} class="nox-cosmic-canvas" aria-hidden="true"></canvas>

<style>
  .nox-custom-bg { position: fixed; inset: 0; background-size: cover; background-position: center; pointer-events: none; z-index: 0; }
  .nox-custom-scrim { position: fixed; inset: 0; background: rgba(0, 0, 0, 0.30); pointer-events: none; z-index: 0; }
  .nox-custom-scrim.light { background: rgba(255, 255, 255, 0.45); }
  .nox-cosmic-canvas { position: fixed; inset: 0; width: 100%; height: 100%; pointer-events: none; z-index: 0; contain: strict; will-change: auto; }
</style>
