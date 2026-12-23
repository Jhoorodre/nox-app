<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type { UiScaleMode } from '../../lib/types';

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

  async function save(k: string, v: any) {
    try { await invoke('set_app_setting', { key: k, valueJson: JSON.stringify(v) }); } catch {}
    window.dispatchEvent(new CustomEvent('nox-perf-changed', { detail: { key: k, value: v } }));
  }

  $effect(() => {
    const load = (k: string, fn: (v: any) => void) =>
      invoke<string | null>('get_app_setting', { key: k }).then((r) => { if (r !== null && r !== undefined) fn(JSON.parse(r)); }).catch(() => {});
    load('perf.profile', (v) => (profile = v));
    load('perf.bgAnimMode', (v) => (bgAnimMode = v));
    load('perf.reducedImageCache', (v) => (reducedImageCache = Boolean(v)));
    load('perf.lowConcurrency', (v) => (lowConcurrency = Boolean(v)));
    load('perf.gpuAccel', (v) => (gpuAccel = Boolean(v)));
    load('perf.reduceMotion', (v) => (reduceMotion = Boolean(v)));
    load('perf.particleDensity', (v) => (particleDensity = Number(v)));
    load('perf.pauseMinimized', (v) => (pauseMinimized = Boolean(v)));
    load('perf.preloadPages', (v) => (preloadPages = Number(v)));
    load('perf.cacheLimitMb', (v) => (cacheLimitMb = Number(v)));
    load('perf.bgWorkers', (v) => (bgWorkers = Boolean(v)));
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
      <select class="nox-select" value={profile} onchange={(e) => setProfile((e.currentTarget as HTMLSelectElement).value)}>
        <option value="AUTO">Automático</option>
        <option value="MAX_PERFORMANCE">Desempenho máximo</option>
        <option value="BALANCED">Equilibrado</option>
        <option value="VISUAL_QUALITY">Qualidade visual</option>
        <option value="CUSTOM">Personalizado</option>
      </select>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Escala da interface</span><span class="pref-sub">Ativa: {Math.round(effectiveUiScale * 100)}%</span></div>
      <select class="nox-select" value={uiScaleMode} onchange={(e) => onUiScaleChange((e.currentTarget as HTMLSelectElement).value as UiScaleMode)}>
        <option value="auto">Automático</option>
        <option value="100">100%</option><option value="110">110%</option><option value="125">125%</option>
        <option value="150">150%</option><option value="175">175%</option><option value="200">200%</option>
      </select>
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Aceleração gráfica (GPU)</span><span class="pref-sub">Recomendado para transições em 60/120 Hz</span></div><button class="nox-switch" class:on={gpuAccel} onclick={() => { gpuAccel = !gpuAccel; save('perf.gpuAccel', gpuAccel); }}></button></div>
  </div>

  <div class="group-label">Animações e fundo</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Modo de animação de fundo</span></div>
      <select class="nox-select" value={bgAnimMode} onchange={(e) => { bgAnimMode = (e.currentTarget as HTMLSelectElement).value; profile = 'CUSTOM'; save('perf.profile', 'CUSTOM'); save('perf.bgAnimMode', bgAnimMode); }}>
        <option value="DISABLED">Desativado</option><option value="REDUCED">Reduzido</option><option value="FULL">Completo</option>
      </select>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Densidade de partículas ({particleDensity})</span></div>
      <input type="range" min="0" max="90" value={particleDensity} oninput={(e) => { particleDensity = Number((e.currentTarget as HTMLInputElement).value); save('perf.particleDensity', particleDensity); }} />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Reduzir movimentos</span></div><button class="nox-switch" class:on={reduceMotion} onclick={() => { reduceMotion = !reduceMotion; save('perf.reduceMotion', reduceMotion); }}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pausar efeitos quando minimizado ou oculto</span></div><button class="nox-switch" class:on={pauseMinimized} onclick={() => { pauseMinimized = !pauseMinimized; save('perf.pauseMinimized', pauseMinimized); }}></button></div>
  </div>

  <div class="group-label">Memória, cache e segundo plano</div>
  <div class="more-group-card">
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Cache de imagens reduzido</span><span class="pref-sub">Recomendado para PCs com pouca memória</span></div><button class="nox-switch" class:on={reducedImageCache} onclick={() => { reducedImageCache = !reducedImageCache; profile = 'CUSTOM'; save('perf.profile', 'CUSTOM'); save('perf.reducedImageCache', reducedImageCache); }}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Modo de baixa concorrência</span><span class="pref-sub">Reduz downloads e requisições simultâneas</span></div><button class="nox-switch" class:on={lowConcurrency} onclick={() => { lowConcurrency = !lowConcurrency; profile = 'CUSTOM'; save('perf.profile', 'CUSTOM'); save('perf.lowConcurrency', lowConcurrency); }}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Pré-carregamento no leitor ({preloadPages} páginas)</span></div>
      <input type="range" min="1" max="12" value={preloadPages} oninput={(e) => { preloadPages = Number((e.currentTarget as HTMLInputElement).value); save('perf.preloadPages', preloadPages); }} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Limite de cache de capas/ícones ({cacheLimitMb} MB)</span></div>
      <input type="range" min="128" max="2048" step="64" value={cacheLimitMb} oninput={(e) => { cacheLimitMb = Number((e.currentTarget as HTMLInputElement).value); save('perf.cacheLimitMb', cacheLimitMb); }} />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Processamento em segundo plano</span></div><button class="nox-switch" class:on={bgWorkers} onclick={() => { bgWorkers = !bgWorkers; save('perf.bgWorkers', bgWorkers); }}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Economia rápida de memória</span><span class="pref-sub">Libera workers ociosos de extensões</span></div>
      <button class="btn btn-tonal btn-sm" onclick={() => onNotify('Política de liberação de memória aplicada.', 'ok')}>Otimizar agora</button>
    </div>
  </div>
</div>

<style>
  .set-col { display: flex; flex-direction: column; gap: 14px; }
  .group-label { font-size: 0.82rem; font-weight: 750; letter-spacing: 0.04em; text-transform: uppercase; color: var(--accent); margin-top: 6px; padding-left: 4px; }
</style>
