<!--
  Adapted selectively from kiritsuguxs/yomotsu v0.24.0 (Apache License 2.0)
  https://github.com/kiritsuguxs/yomotsu
-->
<script lang="ts">
  interface Props {
    effectId?: number;
    intensity?: number;
    paused?: boolean;
    preview?: boolean;
  }

  let {
    effectId = 0,
    intensity = 2,
    paused = false,
    preview = false,
  }: Props = $props();

  let canvas: HTMLCanvasElement | undefined = $state();

  const density = $derived(intensity <= 1 ? 0.5 : intensity >= 3 ? 1.55 : 1.0);
  const strength = $derived(intensity <= 1 ? 0.65 : intensity >= 3 ? 1.25 : 1.0);

  // ADENDO 02 §01: Keep animation clock & playback controller independent of scroll/pause toggles
  // so scroll never resets particles and intentional pauses (reader/player) resume seamlessly.
  let ambientElapsed = 0;
  let ambientFrames = 0;
  let ambientResetCount = 0;
  let ambientSeedKey = '';
  let ambientIsPaused = false;
  let ambientResumeFn: (() => void) | null = null;
  let ambientStopFn: (() => void) | null = null;
  let frameTimes: number[] = [];

  function updateAmbientTelemetry(effId: number, sampleX: number, sampleY: number, dtMs?: number) {
    if (preview || typeof window === 'undefined') return;
    if (typeof dtMs === 'number' && dtMs > 0 && dtMs < 500) {
      frameTimes.push(dtMs);
      if (frameTimes.length > 180) frameTimes.shift();
    }
    const sorted = frameTimes.length > 0 ? [...frameTimes].sort((a, b) => a - b) : [16.67];
    const avgMs = sorted.reduce((s, v) => s + v, 0) / sorted.length;
    const p95Ms = sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * 0.95))];
    const w = window as any;
    const prev = w.__noxAnimTelemetry || {};
    w.__noxAnimTelemetry = {
      ...prev,
      ambientEffectId: effId,
      ambientElapsed,
      ambientFrames,
      ambientFps: Number((1000 / Math.max(1, avgMs)).toFixed(1)),
      ambientAvgFrameMs: Number(avgMs.toFixed(2)),
      ambientP95FrameMs: Number(p95Ms.toFixed(2)),
      ambientResetCount,
      ambientPaused: ambientIsPaused,
      ambientSampleX: Number(sampleX.toFixed(2)),
      ambientSampleY: Number(sampleY.toFixed(2)),
      ambientLastTs: performance.now(),
    };
  }

  function createFireflySprite(): HTMLCanvasElement {
    const off = document.createElement('canvas');
    off.width = 64;
    off.height = 64;
    const octx = off.getContext('2d');
    if (octx) {
      const g = octx.createRadialGradient(32, 32, 0, 32, 32, 32);
      g.addColorStop(0, 'rgba(253,224,71,0.95)');
      g.addColorStop(0.35, 'rgba(253,224,71,0.45)');
      g.addColorStop(1, 'rgba(253,224,71,0)');
      octx.fillStyle = g;
      octx.fillRect(0, 0, 64, 64);
    }
    return off;
  }

  function createAuroraStrip(rgb: [number, number, number]): HTMLCanvasElement {
    const off = document.createElement('canvas');
    off.width = 32;
    off.height = 256;
    const octx = off.getContext('2d');
    if (octx) {
      const g = octx.createLinearGradient(0, 0, 0, 256);
      g.addColorStop(0, `rgba(${rgb[0]},${rgb[1]},${rgb[2]},0)`);
      g.addColorStop(0.28, `rgba(${rgb[0]},${rgb[1]},${rgb[2]},0.85)`);
      g.addColorStop(0.58, `rgba(${rgb[0]},${rgb[1]},${rgb[2]},1)`);
      g.addColorStop(1, `rgba(${rgb[0]},${rgb[1]},${rgb[2]},0)`);
      octx.fillStyle = g;
      octx.fillRect(0, 0, 32, 256);
    }
    return off;
  }

  function parseAccentRgb(el: HTMLElement): [number, number, number] {
    const styles = getComputedStyle(el);
    const raw = (styles.getPropertyValue('--accent') || styles.getPropertyValue('--primary')).trim();
    if (raw.startsWith('#')) {
      const hex = raw.slice(1);
      if (hex.length === 3 || hex.length === 4) {
        return [parseInt(hex[0] + hex[0], 16), parseInt(hex[1] + hex[1], 16), parseInt(hex[2] + hex[2], 16)];
      }
      if (hex.length === 6 || hex.length === 8) {
        return [parseInt(hex.slice(0, 2), 16), parseInt(hex.slice(2, 4), 16), parseInt(hex.slice(4, 6), 16)];
      }
    }
    const m = raw.match(/rgba?\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)/i);
    if (m) {
      return [
        Math.max(0, Math.min(255, Math.round(Number(m[1])))),
        Math.max(0, Math.min(255, Math.round(Number(m[2])))),
        Math.max(0, Math.min(255, Math.round(Number(m[3])))),
      ];
    }
    return [147, 51, 234];
  }

  $effect(() => {
    const nextPaused = paused;
    ambientIsPaused = nextPaused;
    if (nextPaused) ambientStopFn?.();
    else ambientResumeFn?.();
  });

  $effect(() => {
    const el = canvas;
    if (!el || effectId === 0 || effectId < 0) {
      ambientResumeFn = null;
      ambientStopFn = null;
      return;
    }

    const ctx = el.getContext('2d');
    if (!ctx) return;

    const nextKey = `${effectId}:${preview ? 'p' : 'm'}:${density}`;
    if (ambientSeedKey && ambientSeedKey !== nextKey) {
      ambientResetCount += 1;
      ambientElapsed = 0;
    }
    ambientSeedKey = nextKey;

    let raf = 0;
    let disposed = false;
    let last = performance.now();
    let width = 0;
    let height = 0;
    let hidden = typeof document !== 'undefined' && document.hidden;
    let accentRgb = parseAccentRgb(el);

    const refreshAccent = () => { accentRgb = parseAccentRgb(el); };
    const observer = typeof MutationObserver !== 'undefined'
      ? new MutationObserver(refreshAccent)
      : null;
    observer?.observe(document.documentElement, { attributes: true, attributeFilter: ['style', 'class'] });

    const lite = typeof document !== 'undefined' && document.documentElement.dataset.noxPerfLite === 'true';
    const fireflySprite = createFireflySprite();
    const auroraSprites: HTMLCanvasElement[] = [
      createAuroraStrip([52, 211, 153]),
      createAuroraStrip([accentRgb[0], accentRgb[1], accentRgb[2]]),
      createAuroraStrip([56, 189, 248]),
    ];

    const resize = () => {
      const rect = preview
        ? el.getBoundingClientRect()
        : { width: window.innerWidth, height: window.innerHeight };
      const dpr = preview ? Math.min(window.devicePixelRatio || 1, 1.5) : (lite ? 1 : Math.min(window.devicePixelRatio || 1, 2));
      width = Math.max(1, Math.round(rect.width));
      height = Math.max(1, Math.round(rect.height));
      el.width = Math.round(width * dpr);
      el.height = Math.round(height * dpr);
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    };
    resize();

    const baseCount = preview ? 16 : 38;
    const count = Math.max(6, Math.round(baseCount * density * (lite && !preview ? 0.65 : 1)));
    const seed = Array.from({ length: count }, (_, i) => ({
      x: ((i * 73.13 + 17) % 100) / 100,
      y: ((i * 41.77 + 29) % 100) / 100,
      s: 0.55 + ((i * 19.3) % 10) / 10,
      p: (i * 1.37) % (Math.PI * 2),
      hue: i % 3,
    }));

    const drawFrame = (t: number) => {
      ctx.clearRect(0, 0, width, height);
      const a = Math.min(1, (preview ? 0.85 : 0.54) * strength);

      if (effectId === 1) {
        // Snow
        ctx.fillStyle = `rgba(255,255,255,${0.72 * a})`;
        for (const p of seed) {
          const py = ((p.y + t * (0.045 + p.s * 0.04)) % 1) * height;
          const px = (p.x * width + Math.sin(t * 1.1 + p.p) * (preview ? 8 : 22) + width) % width;
          ctx.beginPath();
          ctx.arc(px, py, (preview ? 1.4 : 2.1) * p.s, 0, Math.PI * 2);
          ctx.fill();
        }
      } else if (effectId === 2) {
        // Sakura petals
        for (const p of seed) {
          const py = ((p.y + t * (0.055 + p.s * 0.035)) % 1) * height;
          const px = (p.x * width + t * 18 + Math.sin(t * 1.8 + p.p) * (preview ? 10 : 30) + width * 4) % width;
          ctx.save();
          ctx.translate(px, py);
          ctx.rotate(t * 1.4 + p.p);
          ctx.fillStyle = p.hue === 0 ? `rgba(255,192,216,${0.78 * a})` : `rgba(255,148,194,${0.66 * a})`;
          ctx.beginPath();
          ctx.ellipse(0, 0, (preview ? 3.2 : 5.2) * p.s, (preview ? 1.7 : 2.8) * p.s, 0, 0, Math.PI * 2);
          ctx.fill();
          ctx.restore();
        }
      } else if (effectId === 3) {
        // Pre-rendered offscreen Aurora strips (zero per-frame gradient allocations)
        const curtains = preview ? 5 : 10;
        const maxH = height * (preview ? 0.92 : 0.72);
        for (let i = 0; i < curtains; i++) {
          const frac = (i + 0.5) / curtains;
          const sprite = auroraSprites[i % auroraSprites.length];
          const cx = width * frac + Math.sin(t * (0.45 + (i % 3) * 0.12) + i * 1.1) * (preview ? 5 : 34);
          const colW = (width / curtains) * (preview ? 1.5 : 1.75);
          const edgeFade = Math.sin(frac * Math.PI);
          const waveAlpha = (0.55 + 0.45 * Math.sin(t * 0.75 + i * 0.9)) * edgeFade;
          const peakA = (preview ? 0.42 : 0.20) * waveAlpha * a;
          ctx.save();
          ctx.translate(cx, -height * 0.04);
          ctx.transform(1, 0, Math.sin(t * 0.35 + i) * 0.14, 1, 0, 0);
          const strips = preview ? 5 : 7;
          for (let s = 0; s < strips; s++) {
            const u = (s + 0.5) / strips - 0.5;
            const bell = Math.exp(-u * u * 8.0);
            ctx.globalAlpha = bell * peakA;
            ctx.drawImage(sprite, u * colW - (colW / strips) * 0.65, 0, (colW / strips) * 1.3, maxH);
          }
          ctx.restore();
        }
        ctx.globalAlpha = 1;
      } else if (effectId === 4) {
        // Pre-rendered Fireflies sprite (zero per-frame radial gradient allocations)
        for (const p of seed) {
          const px = ((p.x + Math.sin(t * 0.35 + p.p) * 0.06 + 1) % 1) * width;
          const py = ((p.y + Math.cos(t * 0.28 + p.p * 1.4) * 0.06 + 1) % 1) * height;
          const pulse = 0.35 + 0.65 * Math.abs(Math.sin(t * (1.2 + p.s * 0.6) + p.p));
          const r = (preview ? 3.5 : 6.5) * p.s * 2.1;
          ctx.globalAlpha = Math.min(1, 0.85 * pulse * a);
          ctx.drawImage(fireflySprite, px - r, py - r, r * 2, r * 2);
        }
        ctx.globalAlpha = 1;
      } else if (effectId === 5) {
        // Rain
        ctx.strokeStyle = `rgba(191,219,254,${0.48 * a})`;
        ctx.lineWidth = preview ? 1 : 1.3;
        const rainCount = Math.round(count * 1.3);
        ctx.beginPath();
        for (let i = 0; i < rainCount; i++) {
          const p = seed[i % seed.length];
          const py = ((p.y + i * 0.13 + t * (0.85 + p.s * 0.4)) % 1) * height;
          const px = ((p.x * width + py * 0.14) % width + width) % width;
          const len = (preview ? 10 : 20) * p.s;
          ctx.moveTo(px, py);
          ctx.lineTo(px + len * 0.14, py + len);
        }
        ctx.stroke();
      } else if (effectId === 6) {
        // Shooting stars
        const stars = preview ? 2 : 4;
        for (let i = 0; i < stars; i++) {
          const cycle = (t * 0.32 + i * 0.37) % 1;
          if (cycle > 0.42) continue;
          const prog = cycle / 0.42;
          const x = width * (0.15 + i * 0.22 + prog * 0.45);
          const y = height * (0.08 + (i % 2) * 0.18 + prog * 0.35);
          const tail = (preview ? 36 : 95) * (1 - prog * 0.35);
          const grad = ctx.createLinearGradient(x - tail, y - tail * 0.6, x, y);
          grad.addColorStop(0, 'rgba(255,255,255,0)');
          grad.addColorStop(1, `rgba(255,255,255,${(1 - prog) * 0.85 * a})`);
          ctx.strokeStyle = grad;
          ctx.lineWidth = preview ? 1.4 : 2.1;
          ctx.beginPath();
          ctx.moveTo(x - tail, y - tail * 0.6);
          ctx.lineTo(x, y);
          ctx.stroke();
        }
      } else if (effectId === 7) {
        // Embers
        for (const p of seed) {
          const py = ((1 - ((p.y + t * (0.08 + p.s * 0.06)) % 1))) * height;
          const px = (p.x * width + Math.sin(t * 1.9 + p.p) * (preview ? 6 : 18) + width) % width;
          const fade = Math.min(1, py / Math.max(1, height * 0.45));
          ctx.fillStyle = p.hue === 0
            ? `rgba(251,146,60,${0.72 * fade * a})`
            : `rgba(${accentRgb[0]},${accentRgb[1]},${accentRgb[2]},${0.58 * fade * a})`;
          ctx.beginPath();
          ctx.arc(px, py, (preview ? 1.3 : 2.2) * p.s, 0, Math.PI * 2);
          ctx.fill();
        }
      } else if (effectId === 8) {
        // Fireworks
        const bursts = preview ? 2 : 3;
        for (let b = 0; b < bursts; b++) {
          const cycle = (t * 0.45 + b * 0.33) % 1;
          const cx = width * (0.24 + b * 0.28);
          const cy = height * (0.26 + (b % 2) * 0.16);
          const radius = cycle * (preview ? 26 : 86);
          const alpha = (1 - cycle) * 0.85 * a;
          const rgb = b === 0 ? '251,191,36' : b === 1 ? '192,132,252' : '96,165,250';
          ctx.fillStyle = `rgba(${rgb},${alpha})`;
          const rays = preview ? 10 : 18;
          for (let r = 0; r < rays; r++) {
            const ang = (r / rays) * Math.PI * 2 + b * 0.3;
            const px = cx + Math.cos(ang) * radius;
            const py = cy + Math.sin(ang) * radius + cycle * cycle * (preview ? 12 : 36);
            ctx.beginPath();
            ctx.arc(px, py, preview ? 1.5 : 2.3, 0, Math.PI * 2);
            ctx.fill();
          }
        }
      }
      if (!preview && seed.length > 0) {
        const sp = seed[0];
        const sy = ((sp.y + t * (0.045 + sp.s * 0.04)) % 1) * height;
        const sx = (sp.x * width + Math.sin(t * 1.1 + sp.p) * 22 + width) % width;
        updateAmbientTelemetry(effectId, sx, sy, lastDtMs);
      }
    };

    let lastDtMs = 16.67;
    const stopLoop = () => {
      if (raf) {
        cancelAnimationFrame(raf);
        raf = 0;
      }
    };

    const tick = (now: number) => {
      raf = 0;
      if (disposed || ambientIsPaused || hidden) return;
      const rawDtMs = now - last;
      lastDtMs = rawDtMs;
      const dt = Math.min(0.05, Math.max(0, rawDtMs / 1000));
      last = now;
      ambientElapsed += dt;
      ambientFrames += 1;
      drawFrame(ambientElapsed);
      raf = requestAnimationFrame(tick);
    };

    const startLoop = () => {
      if (disposed || ambientIsPaused || hidden || raf) return;
      last = performance.now();
      raf = requestAnimationFrame(tick);
    };

    ambientResumeFn = startLoop;
    ambientStopFn = stopLoop;

    const onVis = () => {
      hidden = document.hidden;
      if (hidden) stopLoop();
      else startLoop();
    };

    drawFrame(ambientElapsed);
    startLoop();

    window.addEventListener('resize', resize);
    document.addEventListener('visibilitychange', onVis);
    return () => {
      disposed = true;
      ambientResumeFn = null;
      ambientStopFn = null;
      observer?.disconnect();
      stopLoop();
      window.removeEventListener('resize', resize);
      document.removeEventListener('visibilitychange', onVis);
    };
  });
</script>

{#if effectId > 0}
  <canvas
    bind:this={canvas}
    class="ambient-overlay"
    class:preview
    aria-hidden="true"
  ></canvas>
{/if}

<style>
  .ambient-overlay {
    position: fixed;
    inset: 0;
    width: 100%;
    height: 100%;
    pointer-events: none;
    z-index: -1;
  }
  .ambient-overlay.preview {
    position: absolute;
    inset: 0;
    z-index: 1;
  }
</style>
