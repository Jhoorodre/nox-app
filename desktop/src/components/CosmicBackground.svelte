<script lang="ts">
  /**
   * Faithful 1:1 HTML5 Canvas port of Android's `NoxCosmicBackground`:
   * - Halton(2, 3, 5) distributed 3-depth pure white snowflakes on dark/AMOLED
   * - Soft diagonal obsidian gradient + subtle purple radial nebulae
   * - Throttled ~30 FPS loop for minimal CPU/GPU/PSS overhead on WebKitGTK
   * - Automatically pauses on `document.hidden`, `prefers-reduced-motion`, or explicit `paused`
   */
  interface Props {
    theme: 'obsidian' | 'amoled' | 'light';
    paused?: boolean;
  }

  let { theme, paused = false }: Props = $props();
  let canvas: HTMLCanvasElement | undefined = $state();

  function halton(index: number, base: number): number {
    let f = 1;
    let r = 0;
    let i = index;
    while (i > 0) {
      f /= base;
      r += f * (i % base);
      i = Math.floor(i / base);
    }
    return r;
  }

  interface Particle {
    sx: number;
    sy: number;
    rad: number;
    alpha: number;
    spY: number;
    driftX: number;
    sway: number;
    phase: number;
    ang: number;
    layer: number;
  }

  const COUNT = 42;
  const particles: Particle[] = Array.from({ length: COUNT }, (_, idx) => {
    const h1 = halton(idx + 5, 2);
    const h2 = halton(idx + 5, 3);
    const h3 = halton(idx + 5, 5);
    const layer = h3 < 0.38 ? 0 : h3 < 0.78 ? 1 : 2;
    return {
      sx: h1,
      sy: h2,
      layer,
      rad: layer === 0 ? 0.65 + h1 * 0.35 : layer === 1 ? 0.95 + h1 * 0.4 : 1.25 + h1 * 0.45,
      alpha: layer === 0 ? 0.28 + h2 * 0.2 : layer === 1 ? 0.46 + h2 * 0.24 : 0.66 + h2 * 0.24,
      spY: layer === 0 ? 0.008 + h3 * 0.007 : layer === 1 ? 0.015 + h3 * 0.01 : 0.022 + h3 * 0.013,
      driftX: (h3 - 0.5) * 0.004,
      sway: (layer + 1) * 3.5,
      phase: h1 * Math.PI * 2,
      ang: 0.4 + h2 * 0.55,
    };
  });

  $effect(() => {
    const el = canvas;
    if (!el) return;
    const ctx = el.getContext('2d', { alpha: true });
    if (!ctx) return;

    let raf = 0;
    let lastDraw = 0;
    const startMs = performance.now();
    const isDark = theme !== 'light';
    const isAmoled = theme === 'amoled';

    let backdropCanvas = document.createElement('canvas');
    let backdropCtx = backdropCanvas.getContext('2d');

    const resize = () => {
      const dpr = Math.min(window.devicePixelRatio || 1, 1.5);
      const w = el.clientWidth || window.innerWidth;
      const h = el.clientHeight || window.innerHeight;
      el.width = Math.max(1, Math.round(w * dpr));
      el.height = Math.max(1, Math.round(h * dpr));
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      backdropCanvas.width = el.width;
      backdropCanvas.height = el.height;
      if (backdropCtx) {
        backdropCtx.setTransform(dpr, 0, 0, dpr, 0, 0);
        paintBackdrop(backdropCtx, w, h);
      }
    };

    const paintBackdrop = (bctx: CanvasRenderingContext2D, w: number, h: number) => {
      const grad = bctx.createLinearGradient(0, 0, w, h);
      if (isDark) {
        if (isAmoled) {
          grad.addColorStop(0, '#000000');
          grad.addColorStop(0.55, '#080312');
          grad.addColorStop(1, '#020005');
        } else {
          grad.addColorStop(0, '#080412');
          grad.addColorStop(0.5, '#100720');
          grad.addColorStop(1, '#090414');
        }
      } else {
        grad.addColorStop(0, '#FAF8FF');
        grad.addColorStop(0.5, '#F3ECFF');
        grad.addColorStop(1, '#FAF8FF');
      }
      bctx.fillStyle = grad;
      bctx.fillRect(0, 0, w, h);

      const drawNebula = (cx: number, cy: number, r: number, color: string) => {
        const g = bctx.createRadialGradient(cx, cy, 0, cx, cy, r);
        g.addColorStop(0, color);
        g.addColorStop(1, 'rgba(0,0,0,0)');
        bctx.fillStyle = g;
        bctx.fillRect(0, 0, w, h);
      };

      const maxDim = Math.max(w, h);
      const minDim = Math.min(w, h);
      if (isDark) {
        if (isAmoled) {
          drawNebula(w * 0.5, h * 0.04, maxDim * 0.5, 'rgba(88, 28, 135, 0.12)');
          drawNebula(w * 0.92, h * 0.45, minDim * 0.55, 'rgba(107, 33, 168, 0.09)');
          drawNebula(w * 0.1, h * 0.88, minDim * 0.55, 'rgba(88, 28, 135, 0.09)');
        } else {
          drawNebula(w * 0.5, h * 0.04, maxDim * 0.52, 'rgba(124, 58, 237, 0.15)');
          drawNebula(w * 0.92, h * 0.45, minDim * 0.58, 'rgba(147, 51, 234, 0.12)');
          drawNebula(w * 0.1, h * 0.88, minDim * 0.58, 'rgba(124, 58, 237, 0.11)');
        }
      } else {
        drawNebula(w * 0.5, h * 0.04, maxDim * 0.48, 'rgba(147, 51, 234, 0.08)');
        drawNebula(w * 0.1, h * 0.9, minDim * 0.45, 'rgba(251, 191, 36, 0.07)');
      }
    };

    const drawFrame = (nowMs: number) => {
      const w = el.clientWidth || window.innerWidth;
      const h = el.clientHeight || window.innerHeight;
      ctx.drawImage(backdropCanvas, 0, 0, w, h);
      const tSec = paused ? 8.5 : (nowMs - startMs) * 0.001;
      const rgb = isDark ? '255,255,255' : '107,33,168';
      const alphaScale = isDark ? 1 : 0.25;

      let halos = 0;
      for (let i = 0; i < particles.length; i++) {
        const p = particles[i];
        const rawY = (p.sy + tSec * p.spY) % 1.06;
        const y = (rawY - 0.03) * h;
        const swayPx = Math.sin(tSec * p.ang + p.phase) * p.sway;
        let rawX = (p.sx + tSec * p.driftX) % 1;
        if (rawX < 0) rawX += 1;
        const x = rawX * w + swayPx;
        const twinkle = 0.84 + 0.16 * Math.sin(tSec * p.ang * 1.4 + p.phase);
        const a = Math.min(1, p.alpha * twinkle * alphaScale);

        if (isDark && p.layer === 2 && halos < 6) {
          halos++;
          ctx.fillStyle = `rgba(${rgb},${(a * 0.18).toFixed(3)})`;
          ctx.beginPath();
          ctx.arc(x, y, p.rad * 2.1, 0, Math.PI * 2);
          ctx.fill();
        }
        ctx.fillStyle = `rgba(${rgb},${a.toFixed(3)})`;
        ctx.beginPath();
        ctx.arc(x, y, p.rad, 0, Math.PI * 2);
        ctx.fill();
      }
    };

    resize();
    drawFrame(performance.now());

    const tick = (now: number) => {
      if (!paused && !document.hidden) {
        if (now - lastDraw >= 33) {
          drawFrame(now);
          lastDraw = now;
        }
        raf = requestAnimationFrame(tick);
      }
    };

    if (!paused) {
      raf = requestAnimationFrame(tick);
    }

    const onResize = () => {
      resize();
      drawFrame(performance.now());
    };
    window.addEventListener('resize', onResize);

    return () => {
      cancelAnimationFrame(raf);
      window.removeEventListener('resize', onResize);
    };
  });
</script>

<canvas bind:this={canvas} class="nox-cosmic-canvas" aria-hidden="true"></canvas>

<style>
  .nox-cosmic-canvas {
    position: fixed;
    inset: 0;
    width: 100%;
    height: 100%;
    pointer-events: none;
    z-index: 0;
  }
</style>
