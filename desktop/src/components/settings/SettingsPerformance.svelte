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
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Aceleração gráfica (GPU)</span><span class="pref-sub">Recomendado para transições em 60/120 Hz</span></div><button class="nox-switch" class:on={gpuAccel} onclick={() => { gpuAccel = !gpuAccel; save('perf.gpuAccel', gpuAccel); }}></button></div>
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
</div>

<style>
  .set-col { display: flex; flex-direction: column; gap: 14px; }
  .group-label { font-size: 0.82rem; font-weight: 750; letter-spacing: 0.04em; text-transform: uppercase; color: var(--accent); margin-top: 6px; padding-left: 4px; }
</style>
