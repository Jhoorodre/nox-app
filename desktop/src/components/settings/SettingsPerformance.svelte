<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type { UiScaleMode } from '../../lib/types';
  import NoxSelect from '../ui/NoxSelect.svelte';

  interface Props {
    uiScaleMode: UiScaleMode;
    effectiveUiScale: number;
    onUiScaleChange: (v: UiScaleMode) => void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  }
  let { uiScaleMode, effectiveUiScale, onUiScaleChange, onNotify }: Props = $props();

  let profile = $state('AUTO');
  let bgAnimMode = $state('REDUCED');
  let reducedImageCache = $state(false);
  let lowConcurrency = $state(false);
  let gpuAccel = $state(true);
  let reduceMotion = $state(false);
  let particleDensity = $state(42);
  let pauseMinimized = $state(true);
  let preloadPages = $state(4);
  let cacheLimitMb = $state(512);
  let bgWorkers = $state(true);

  interface DiagSummary {
    avgFps: number;
    p50FrameMs: number;
    p95FrameMs: number;
    p99FrameMs: number;
    minFrameMs: number;
    maxFrameMs: number;
    droppedFrames: number;
    jankFrames: number;
    totalFrames: number;
    durationMs: number;
  }

  let diagRunning = $state(false);
  let diagElapsedSec = $state(0);
  let diagLiveFps = $state(0);
  let diagFrameCount = $state(0);
  let diagSavedPath = $state('');
  let diagError = $state('');
  let diagSummary = $state<DiagSummary | null>(null);
  let diagRafId: number | null = null;
  let diagRunToken = 0;

  $effect(() => {
    return () => {
      diagRunToken += 1;
      if (diagRafId !== null) {
        cancelAnimationFrame(diagRafId);
        diagRafId = null;
      }
    };
  });

  function cancelPerfDiagnostic() {
    diagRunToken += 1;
    if (diagRafId !== null) {
      cancelAnimationFrame(diagRafId);
      diagRafId = null;
    }
    diagRunning = false;
    diagElapsedSec = 0;
    diagLiveFps = 0;
    diagFrameCount = 0;
    onNotify('Diagnóstico de desempenho cancelado.', 'ok');
  }

  function runPerfDiagnostic() {
    if (diagRunning) return;
    const token = ++diagRunToken;
    diagRunning = true;
    diagElapsedSec = 0;
    diagLiveFps = 0;
    diagFrameCount = 0;
    diagSavedPath = '';
    diagError = '';
    diagSummary = null;

    const durationMs = 10_000;
    const deltas: number[] = [];
    const start = performance.now();
    let last = start;
    let windowStart = start;
    let windowFrames = 0;

    const finish = async (elapsedMs: number) => {
      diagRafId = null;
      const sorted = [...deltas].sort((a, b) => a - b);
      const totalFrames = deltas.length;
      const avgFrameMs = totalFrames > 0 ? deltas.reduce((acc, v) => acc + v, 0) / totalFrames : 0;
      const avgFps = avgFrameMs > 0 ? Number((1000 / avgFrameMs).toFixed(1)) : 0;
      const pct = (p: number) =>
        sorted.length > 0 ? Number(sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * p))].toFixed(2)) : 0;

      const summary: DiagSummary = {
        avgFps,
        minFrameMs: sorted.length > 0 ? Number(sorted[0].toFixed(2)) : 0,
        p50FrameMs: pct(0.5),
        p95FrameMs: pct(0.95),
        p99FrameMs: pct(0.99),
        maxFrameMs: sorted.length > 0 ? Number(sorted[sorted.length - 1].toFixed(2)) : 0,
        droppedFrames: deltas.filter((d) => d > 20).length,
        jankFrames: deltas.filter((d) => d > 33.4).length,
        totalFrames,
        durationMs: Math.round(elapsedMs),
      };

      const report = {
        ...summary,
        avgFrameMs: Number(avgFrameMs.toFixed(2)),
        viewport: {
          width: window.innerWidth,
          height: window.innerHeight,
          devicePixelRatio: window.devicePixelRatio || 1,
        },
        settings: {
          profile,
          bgAnimMode,
          reducedImageCache,
          lowConcurrency,
          gpuAccel,
          reduceMotion,
          particleDensity,
          pauseMinimized,
          preloadPages,
          cacheLimitMb,
          bgWorkers,
          uiScaleMode,
          effectiveUiScale,
        },
        userAgent: navigator.userAgent,
      };

      try {
        const savedPath = await invoke<string>('save_local_perf_diagnostic', { report });
        if (token !== diagRunToken) return;
        diagSummary = summary;
        diagSavedPath = savedPath;
        onNotify(`Diagnóstico salvo em: ${savedPath}`, 'ok');
      } catch (e) {
        if (token !== diagRunToken) return;
        diagError = typeof e === 'string' ? e : 'Erro ao salvar diagnóstico local de desempenho.';
        onNotify(diagError, 'err');
      } finally {
        if (token === diagRunToken) {
          diagRunning = false;
        }
      }
    };

    const step = (now: number) => {
      if (token !== diagRunToken) return;
      const delta = now - last;
      if (delta > 0 && delta < 5000) deltas.push(delta);
      last = now;
      windowFrames += 1;
      const elapsedMs = now - start;
      diagFrameCount = deltas.length;
      diagElapsedSec = Math.min(10, elapsedMs / 1000);
      const winMs = now - windowStart;
      if (winMs >= 250) {
        diagLiveFps = Math.round((windowFrames * 1000) / winMs);
        windowStart = now;
        windowFrames = 0;
      }
      if (elapsedMs < durationMs) {
        diagRafId = requestAnimationFrame(step);
      } else {
        diagElapsedSec = 10;
        void finish(elapsedMs);
      }
    };

    diagRafId = requestAnimationFrame(step);
  }

  async function save(k: string, v: any) {
    try { await invoke('set_app_setting', { key: k, valueJson: JSON.stringify(v) }); } catch {}
    window.dispatchEvent(new CustomEvent('nox-perf-changed', { detail: { key: k, value: v } }));
  }

  $effect(() => {
    invoke<Record<string, string>>('get_all_app_settings')
      .then((all) => {
        const g = (k: string) => { try { return all[k] !== undefined ? JSON.parse(all[k]) : undefined; } catch { return undefined; } };
        if (g('perf.profile') !== undefined) profile = g('perf.profile');
        if (g('perf.bgAnimMode') !== undefined) bgAnimMode = g('perf.bgAnimMode');
        if (g('perf.reducedImageCache') !== undefined) reducedImageCache = Boolean(g('perf.reducedImageCache'));
        if (g('perf.lowConcurrency') !== undefined) lowConcurrency = Boolean(g('perf.lowConcurrency'));
        if (g('perf.gpuAccel') !== undefined) gpuAccel = Boolean(g('perf.gpuAccel'));
        if (g('perf.reduceMotion') !== undefined) reduceMotion = Boolean(g('perf.reduceMotion'));
        if (g('perf.particleDensity') !== undefined) particleDensity = Number(g('perf.particleDensity'));
        if (g('perf.pauseMinimized') !== undefined) pauseMinimized = Boolean(g('perf.pauseMinimized'));
        if (g('perf.preloadPages') !== undefined) preloadPages = Number(g('perf.preloadPages'));
        if (g('perf.cacheLimitMb') !== undefined) cacheLimitMb = Number(g('perf.cacheLimitMb'));
        if (g('perf.bgWorkers') !== undefined) bgWorkers = Boolean(g('perf.bgWorkers'));
      })
      .catch(() => {});
  });

  function setProfile(p: string) {
    profile = p;
    save('perf.profile', p);
    if (p === 'MAX_PERFORMANCE') {
      bgAnimMode = 'DISABLED'; particleDensity = 0; reducedImageCache = true; lowConcurrency = true;
    } else if (p === 'BALANCED') {
      bgAnimMode = 'REDUCED'; particleDensity = 28; reducedImageCache = false; lowConcurrency = false;
    } else if (p === 'VISUAL_QUALITY') {
      bgAnimMode = 'FULL'; particleDensity = 64; reducedImageCache = false; lowConcurrency = false;
    }
    save('perf.bgAnimMode', bgAnimMode);
    save('perf.particleDensity', particleDensity);
    save('perf.reducedImageCache', reducedImageCache);
    save('perf.lowConcurrency', lowConcurrency);
  }
</script>

<div class="set-col">
  <div class="group-label">Perfil e escala</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Perfil de desempenho</span><span class="pref-sub">Equilibra fluidez visual e consumo de RAM/CPU/GPU</span></div>
      <NoxSelect
        value={profile}
        options={[
          { value: 'AUTO', label: 'Automático' },
          { value: 'MAX_PERFORMANCE', label: 'Desempenho máximo' },
          { value: 'BALANCED', label: 'Equilibrado' },
          { value: 'VISUAL_QUALITY', label: 'Qualidade visual' },
          { value: 'CUSTOM', label: 'Personalizado' },
        ]}
        onchange={(v) => setProfile(String(v))}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Escala da interface</span><span class="pref-sub">Ativa: {Math.round(effectiveUiScale * 100)}%</span></div>
      <NoxSelect
        value={uiScaleMode}
        options={[
          { value: 'auto', label: 'Automático' },
          { value: '100', label: '100%' },
          { value: '110', label: '110%' },
          { value: '125', label: '125%' },
          { value: '150', label: '150%' },
          { value: '175', label: '175%' },
          { value: '200', label: '200%' },
        ]}
        onchange={(v) => onUiScaleChange(String(v) as UiScaleMode)}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Aceleração gráfica (GPU)</span><span class="pref-sub">Recomendado para transições em 60/120 Hz</span></div><button type="button" role="switch" aria-checked={gpuAccel} class="nox-switch" class:on={gpuAccel} onclick={() => { gpuAccel = !gpuAccel; save('perf.gpuAccel', gpuAccel); }}></button></div>
  </div>

  <div class="group-label">Animações e fundo</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Modo de animação de fundo</span></div>
      <NoxSelect
        value={bgAnimMode}
        options={[
          { value: 'DISABLED', label: 'Desativado' },
          { value: 'REDUCED', label: 'Reduzido' },
          { value: 'FULL', label: 'Completo' },
        ]}
        onchange={(v) => { bgAnimMode = String(v); profile = 'CUSTOM'; save('perf.profile', 'CUSTOM'); save('perf.bgAnimMode', bgAnimMode); }}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Densidade de partículas ({particleDensity})</span></div>
      <input type="range" min="0" max="90" value={particleDensity} oninput={(e) => { particleDensity = Number((e.currentTarget as HTMLInputElement).value); save('perf.particleDensity', particleDensity); }} />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Reduzir movimentos</span></div><button type="button" role="switch" aria-checked={reduceMotion} class="nox-switch" class:on={reduceMotion} onclick={() => { reduceMotion = !reduceMotion; save('perf.reduceMotion', reduceMotion); }}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pausar efeitos quando minimizado ou oculto</span></div><button type="button" role="switch" aria-checked={pauseMinimized} class="nox-switch" class:on={pauseMinimized} onclick={() => { pauseMinimized = !pauseMinimized; save('perf.pauseMinimized', pauseMinimized); }}></button></div>
  </div>

  <div class="group-label">Memória, cache e segundo plano</div>
  <div class="more-group-card">
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Cache de imagens reduzido</span><span class="pref-sub">Recomendado para PCs com pouca memória</span></div><button type="button" role="switch" aria-checked={reducedImageCache} class="nox-switch" class:on={reducedImageCache} onclick={() => { reducedImageCache = !reducedImageCache; profile = 'CUSTOM'; save('perf.profile', 'CUSTOM'); save('perf.reducedImageCache', reducedImageCache); }}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Modo de baixa concorrência</span><span class="pref-sub">Reduz downloads e requisições simultâneas</span></div><button type="button" role="switch" aria-checked={lowConcurrency} class="nox-switch" class:on={lowConcurrency} onclick={() => { lowConcurrency = !lowConcurrency; profile = 'CUSTOM'; save('perf.profile', 'CUSTOM'); save('perf.lowConcurrency', lowConcurrency); }}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Pré-carregamento no leitor ({preloadPages} páginas)</span></div>
      <input type="range" min="1" max="12" value={preloadPages} oninput={(e) => { preloadPages = Number((e.currentTarget as HTMLInputElement).value); save('perf.preloadPages', preloadPages); }} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Limite de cache de capas/ícones ({cacheLimitMb} MB)</span></div>
      <input type="range" min="128" max="2048" step="64" value={cacheLimitMb} oninput={(e) => { cacheLimitMb = Number((e.currentTarget as HTMLInputElement).value); save('perf.cacheLimitMb', cacheLimitMb); }} />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Processamento em segundo plano</span></div><button type="button" role="switch" aria-checked={bgWorkers} class="nox-switch" class:on={bgWorkers} onclick={() => { bgWorkers = !bgWorkers; save('perf.bgWorkers', bgWorkers); }}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Economia rápida de memória</span><span class="pref-sub">Libera workers ociosos de extensões e cache temporário</span></div>
      <button class="btn btn-tonal btn-sm" onclick={async () => {
        try {
          const res = await invoke<any>('optimize_memory_now');
          const mb = ((res?.freedBytes || 0) / 1048576).toFixed(2);
          const wk = res?.unloadedWorkers || 0;
          onNotify(`Memória otimizada: ${mb} MB liberados e ${wk} workers ociosos encerrados.`, 'ok');
        } catch (e) {
          onNotify(typeof e === 'string' ? e : 'Erro otimizando memória.', 'err');
        }
      }}>Otimizar agora</button>
    </div>
  </div>

  <div class="group-label">Diagnóstico local</div>
  <div class="more-group-card">
    <div class="pref-row" style="flex-wrap:wrap;gap:10px">
      <div class="pref-copy">
        <span class="pref-title">Diagnóstico de fluidez (10 segundos)</span>
        <span class="pref-sub">Mede quadros (rAF) localmente e salva relatório JSON em disco, sem enviar dados externos</span>
      </div>
      <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap">
        <button type="button" class="btn btn-primary btn-sm" disabled={diagRunning} onclick={runPerfDiagnostic}>
          {diagRunning ? 'Medindo desempenho...' : 'Executar diagnóstico local de desempenho (10s)'}
        </button>
        {#if diagRunning}
          <button type="button" class="btn btn-ghost btn-sm" onclick={cancelPerfDiagnostic}>Cancelar</button>
        {/if}
      </div>
    </div>
    {#if diagRunning}
      <div class="diag-box">
        <div class="diag-progress-track" role="progressbar" aria-valuemin="0" aria-valuemax="10" aria-valuenow={Number(diagElapsedSec.toFixed(1))}>
          <div class="diag-progress-fill" style={`width:${Math.min(100, (diagElapsedSec / 10) * 100)}%`}></div>
        </div>
        <div class="diag-stats-line">
          <span>Progresso: <strong>{diagElapsedSec.toFixed(1)}s / 10.0s</strong></span>
          <span>FPS atual: <strong>{diagLiveFps}</strong></span>
          <span>Quadros medidos: <strong>{diagFrameCount}</strong></span>
        </div>
      </div>
    {/if}
    {#if diagSummary}
      <div class="diag-box">
        <div class="diag-stats-grid">
          <div class="diag-metric"><span>FPS médio</span><strong>{diagSummary.avgFps}</strong></div>
          <div class="diag-metric"><span>p95 frame</span><strong>{diagSummary.p95FrameMs} ms</strong></div>
          <div class="diag-metric"><span>Máx frame</span><strong>{diagSummary.maxFrameMs} ms</strong></div>
          <div class="diag-metric"><span>Quedas (&gt;20ms)</span><strong>{diagSummary.droppedFrames}</strong></div>
          <div class="diag-metric"><span>Quadros</span><strong>{diagSummary.totalFrames}</strong></div>
        </div>
        {#if diagSavedPath}
          <div class="diag-path">Relatório salvo em: <code>{diagSavedPath}</code></div>
        {/if}
      </div>
    {/if}
    {#if diagError}
      <div class="diag-box diag-error" role="alert">{diagError}</div>
    {/if}
  </div>
</div>

<style>
  .set-col { display: flex; flex-direction: column; gap: 14px; }
  .group-label { font-size: 0.82rem; font-weight: 750; letter-spacing: 0.04em; text-transform: uppercase; color: var(--accent-text, var(--accent)); margin-top: 6px; padding-left: 4px; }
  .diag-box { margin: 0 16px 14px; padding: 12px 14px; border-radius: 12px; background: var(--surface-container); border: 1px solid var(--outline-variant); display: flex; flex-direction: column; gap: 10px; }
  .diag-progress-track { width: 100%; height: 8px; border-radius: 999px; background: rgba(var(--primary-rgb, 147, 51, 234), 0.18); overflow: hidden; }
  .diag-progress-fill { height: 100%; border-radius: 999px; background: linear-gradient(90deg, var(--primary), var(--accent)); transition: width 120ms linear; }
  .diag-stats-line { display: flex; flex-wrap: wrap; gap: 14px; font-size: 0.84rem; color: var(--text-muted); }
  .diag-stats-line strong { color: var(--text); font-variant-numeric: tabular-nums; }
  .diag-stats-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(110px, 1fr)); gap: 8px; }
  .diag-metric { display: flex; flex-direction: column; gap: 2px; padding: 8px 10px; border-radius: 10px; background: var(--surface-high); border: 1px solid var(--outline-variant); }
  .diag-metric span { font-size: 0.72rem; color: var(--text-dim); text-transform: uppercase; letter-spacing: 0.04em; }
  .diag-metric strong { font-size: 0.98rem; color: var(--accent); font-variant-numeric: tabular-nums; }
  .diag-path { font-size: 0.8rem; color: var(--text-muted); word-break: break-all; }
  .diag-path code { font-family: var(--font-mono); font-size: 0.78rem; color: var(--text); background: var(--surface-high); padding: 2px 6px; border-radius: 6px; border: 1px solid var(--outline-variant); }
  .diag-error { border-color: var(--error); color: var(--error); font-size: 0.84rem; }
</style>
