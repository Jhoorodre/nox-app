<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type { ReaderFitMode, ReaderMode } from '../lib/types';
  import { toFriendlyError, type FriendlyError } from '../lib/errors';
  import Icon from './Icon.svelte';
  import StatusState from './StatusState.svelte';

  interface PageItem {
    index: number;
    url: string;
    imageUrl?: string;
  }

  interface Props {
    title: string;
    chapterName: string;
    pkgName: string;
    sourceId: string;
    pages: PageItem[];
    initialIndex?: number;
    initialMode?: ReaderMode;
    initialFit?: ReaderFitMode;
    initialWidthPct?: number;
    onClose: () => void;
    onPageChange?: (pageIndex: number) => void;
    onModeChange?: (mode: ReaderMode, fit: ReaderFitMode, widthPct: number) => void;
    onOpenWebView?: () => void;
  }

  let {
    title,
    chapterName,
    pkgName,
    sourceId,
    pages,
    initialIndex = 0,
    initialMode = 'webtoon',
    initialFit = 'auto',
    initialWidthPct = 68,
    onClose,
    onPageChange,
    onModeChange,
    onOpenWebView,
  }: Props = $props();

  let mode = $state<ReaderMode>(initialMode);
  let fit = $state<ReaderFitMode>(initialFit);
  let widthPct = $state(initialWidthPct);
  let currentIndex = $state(Math.max(0, Math.min(initialIndex, Math.max(0, pages.length - 1))));
  let zoom = $state(1);
  let panX = $state(0);
  let panY = $state(0);
  let brightness = $state(100);
  let contrast = $state(100);
  let saturate = $state(100);
  let hudVisible = $state(true);
  let settingsOpen = $state(false);
  let fullscreen = $state(false);

  // Bounded LRU-like cache of page data URLs
  let imgCache = $state<Record<number, string>>({});
  let imgErrors = $state<Record<number, FriendlyError>>({});
  let loadingSet = $state<Record<number, boolean>>({});
  let naturalRatios = $state<Record<number, number>>({});
  let inFlight = new Set<number>();
  let scrollEl: HTMLElement | undefined = $state();
  let dragging = false;
  let dragStartX = 0;
  let dragStartY = 0;
  let hideTimer: ReturnType<typeof setTimeout> | null = null;

  const isContinuous = $derived(mode === 'webtoon' || mode === 'vertical_paged');
  const activeFilter = $derived(`brightness(${brightness}%) contrast(${contrast}%) saturate(${saturate}%)`);

  function effectiveFitFor(idx: number): ReaderFitMode {
    if (fit !== 'auto') return fit;
    if (mode === 'webtoon') return 'width';
    const ratio = naturalRatios[idx];
    if (ratio && ratio > 2.0) return 'width';
    return 'page';
  }

  function scheduleHudHide() {
    if (hideTimer) clearTimeout(hideTimer);
    if (settingsOpen) return;
    hideTimer = setTimeout(() => {
      hudVisible = false;
    }, 3200);
  }

  function showHud() {
    hudVisible = true;
    scheduleHudHide();
  }

  async function loadPage(idx: number) {
    if (idx < 0 || idx >= pages.length) return;
    if (imgCache[idx] || inFlight.has(idx)) return;
    inFlight.add(idx);
    loadingSet = { ...loadingSet, [idx]: true };
    const nextErrs = { ...imgErrors };
    delete nextErrs[idx];
    imgErrors = nextErrs;
    try {
      const p = pages[idx];
      const dto = await invoke<{ mime: string; dataBase64: string }>('fetch_page_image', {
        pkgName,
        sourceId,
        page: { index: idx, url: p.url, imageUrl: p.imageUrl || '' },
      });
      const src = `data:${dto.mime};base64,${dto.dataBase64}`;
      const nextCache: Record<number, string> = { ...imgCache, [idx]: src };
      // Bound cache to ~40 decoded data URLs around current index
      const keys = Object.keys(nextCache).map(Number);
      if (keys.length > 42) {
        keys.sort((a, b) => Math.abs(b - currentIndex) - Math.abs(a - currentIndex));
        for (const k of keys.slice(0, keys.length - 36)) {
          delete nextCache[k];
        }
      }
      imgCache = nextCache;
    } catch (e) {
      imgErrors = { ...imgErrors, [idx]: toFriendlyError(e) };
    } finally {
      inFlight.delete(idx);
      const nextL = { ...loadingSet };
      delete nextL[idx];
      loadingSet = nextL;
    }
  }

  // Prefetch window around currentIndex
  $effect(() => {
    const idx = currentIndex;
    const ahead = isContinuous ? 4 : 2;
    loadPage(idx);
    for (let i = 1; i <= ahead; i++) loadPage(idx + i);
    if (mode === 'double_page') loadPage(idx + 1);
    if (idx > 0) loadPage(idx - 1);
    onPageChange?.(idx);
  });

  // Notify mode/fit changes so parent persists per work/category
  function updateMode(next: ReaderMode) {
    mode = next;
    zoom = 1;
    panX = 0;
    panY = 0;
    onModeChange?.(mode, fit, widthPct);
  }
  function updateFit(next: ReaderFitMode) {
    fit = next;
    zoom = 1;
    panX = 0;
    panY = 0;
    onModeChange?.(mode, fit, widthPct);
  }
  function updateWidth(val: number) {
    widthPct = Math.max(35, Math.min(100, val));
    onModeChange?.(mode, fit, widthPct);
  }

  function stepPage(delta: number) {
    const step = mode === 'double_page' ? 2 : 1;
    const next = Math.max(0, Math.min(pages.length - 1, currentIndex + delta * step));
    currentIndex = next;
    panX = 0;
    panY = 0;
    if (isContinuous && scrollEl) {
      const target = scrollEl.querySelector(`[data-page-idx="${next}"]`) as HTMLElement | null;
      target?.scrollIntoView({ behavior: 'smooth', block: 'start' });
    }
  }

  function onWheel(e: WheelEvent) {
    if (e.ctrlKey || e.metaKey) {
      e.preventDefault();
      const factor = e.deltaY < 0 ? 1.12 : 0.89;
      zoom = Math.max(0.5, Math.min(4.0, +(zoom * factor).toFixed(2)));
      if (zoom === 1) { panX = 0; panY = 0; }
      showHud();
    }
  }

  function onPointerDown(e: PointerEvent) {
    if (zoom <= 1 && e.button !== 1) return;
    dragging = true;
    dragStartX = e.clientX - panX;
    dragStartY = e.clientY - panY;
  }
  function onPointerMove(e: PointerEvent) {
    if (!dragging) return;
    panX = e.clientX - dragStartX;
    panY = e.clientY - dragStartY;
  }
  function onPointerUp() { dragging = false; }

  function onKeydown(e: KeyboardEvent) {
    if (e.key === 'Escape') {
      if (settingsOpen) { settingsOpen = false; return; }
      onClose();
    } else if (e.key === 'ArrowRight') {
      stepPage(mode === 'rtl' ? -1 : 1);
    } else if (e.key === 'ArrowLeft') {
      stepPage(mode === 'rtl' ? 1 : -1);
    } else if (e.key === '+' || e.key === '=') {
      zoom = Math.min(4, +(zoom + 0.15).toFixed(2));
    } else if (e.key === '-') {
      zoom = Math.max(0.5, +(zoom - 0.15).toFixed(2));
    } else if (e.key === '0') {
      zoom = 1; panX = 0; panY = 0;
    } else if (e.key.toLowerCase() === 'f') {
      toggleFullscreen();
    }
    showHud();
  }

  function toggleFullscreen() {
    if (!document.fullscreenElement) {
      document.documentElement.requestFullscreen?.().then(() => (fullscreen = true)).catch(() => {});
    } else {
      document.exitFullscreen?.().then(() => (fullscreen = false)).catch(() => {});
    }
  }

  function onWebtoonScroll() {
    if (!scrollEl || !isContinuous) return;
    const rect = scrollEl.getBoundingClientRect();
    const mid = rect.top + rect.height * 0.35;
    const nodes = scrollEl.querySelectorAll('[data-page-idx]');
    let best = currentIndex;
    for (const el of nodes) {
      const r = el.getBoundingClientRect();
      if (r.top <= mid && r.bottom >= mid) {
        best = Number((el as HTMLElement).dataset.pageIdx || 0);
        break;
      }
    }
    if (best !== currentIndex) currentIndex = best;
  }

  function recordImgLoad(idx: number, e: Event) {
    const img = e.currentTarget as HTMLImageElement;
    if (img.naturalWidth > 0 && img.naturalHeight > 0) {
      const ratio = img.naturalHeight / img.naturalWidth;
      if (naturalRatios[idx] !== ratio) {
        naturalRatios = { ...naturalRatios, [idx]: ratio };
      }
    }
  }
</script>

<svelte:window onkeydown={onKeydown} />

<div
  class="reader-root"
  class:hud-hidden={!hudVisible && !settingsOpen}
  onmousemove={showHud}
  onwheel={onWheel}
  role="region"
  aria-label={`Leitor: ${title} - ${chapterName}`}
>
  <!-- Top HUD -->
  <header class="reader-hud top">
    <div class="hud-left">
      <button type="button" class="icon-btn" onclick={onClose} aria-label="Fechar leitor">
        <Icon name="back" size={22} />
      </button>
      <div class="hud-titles">
        <div class="hud-title">{title}</div>
        <div class="hud-sub">{chapterName} · {currentIndex + 1}/{pages.length}</div>
      </div>
    </div>
    <div class="hud-right">
      <button type="button" class="btn btn-tonal btn-sm" onclick={() => (settingsOpen = !settingsOpen)}>
        <Icon name="settings" size={16} /> Opções
      </button>
      <button type="button" class="icon-btn" onclick={toggleFullscreen} aria-label="Tela cheia">
        <Icon name="fullscreen" size={20} />
      </button>
    </div>
  </header>

  <!-- Settings Popover -->
  {#if settingsOpen}
    <aside class="reader-settings">
      <div class="rs-section">
        <span class="rs-label">Modo de leitura</span>
        <div class="rs-chips">
          {#each [
            ['webtoon', 'Webtoon'],
            ['rtl', 'DIR → ESQ'],
            ['ltr', 'ESQ → DIR'],
            ['vertical_paged', 'Vertical'],
            ['double_page', 'Página dupla'],
          ] as [m, lbl]}
            <button type="button" class="chip" class:active={mode === m} onclick={() => updateMode(m as ReaderMode)}>{lbl}</button>
          {/each}
        </div>
      </div>

      <div class="rs-section">
        <span class="rs-label">Ajuste da imagem</span>
        <div class="rs-chips">
          {#each [
            ['auto', 'Automático'],
            ['width', 'Largura'],
            ['height', 'Altura'],
            ['page', 'Página'],
            ['original', 'Original'],
          ] as [f, lbl]}
            <button type="button" class="chip" class:active={fit === f} onclick={() => updateFit(f as ReaderFitMode)}>{lbl}</button>
          {/each}
        </div>
      </div>

      <div class="rs-section">
        <label class="rs-slider-row">
          <span>Largura de leitura</span>
          <span class="rs-val">{widthPct}%</span>
          <input type="range" min="35" max="100" step="1" value={widthPct} oninput={(e) => updateWidth(Number((e.currentTarget as HTMLInputElement).value))} />
        </label>
        <label class="rs-slider-row">
          <span>Zoom (Ctrl+Scroll)</span>
          <span class="rs-val">{Math.round(zoom * 100)}%</span>
          <input type="range" min="50" max="300" step="5" value={Math.round(zoom * 100)} oninput={(e) => (zoom = Number((e.currentTarget as HTMLInputElement).value) / 100)} />
        </label>
      </div>

      <div class="rs-section">
        <span class="rs-label">Cor e imagem</span>
        <label class="rs-slider-row">
          <span>Brilho</span>
          <span class="rs-val">{brightness}%</span>
          <input type="range" min="40" max="180" step="5" bind:value={brightness} />
        </label>
        <label class="rs-slider-row">
          <span>Contraste</span>
          <span class="rs-val">{contrast}%</span>
          <input type="range" min="50" max="200" step="5" bind:value={contrast} />
        </label>
        <label class="rs-slider-row">
          <span>Saturação</span>
          <span class="rs-val">{saturate}%</span>
          <input type="range" min="0" max="200" step="5" bind:value={saturate} />
        </label>
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => { brightness = 100; contrast = 100; saturate = 100; zoom = 1; panX = 0; panY = 0; }}>
          Restaurar padrões
        </button>
      </div>
    </aside>
  {/if}

  <!-- Stage -->
  <div
    class="reader-stage"
    class:continuous={isContinuous}
    class:double={mode === 'double_page'}
    bind:this={scrollEl}
    onscroll={onWebtoonScroll}
    onpointerdown={onPointerDown}
    onpointermove={onPointerMove}
    onpointerup={onPointerUp}
    onpointercancel={onPointerUp}
  >
    {#if isContinuous}
      <div
        class="webtoon-stack"
        style={`width: ${widthPct}%; max-width: ${mode === 'webtoon' ? '1280px' : '100%'}; transform: scale(${zoom}) translate(${panX / zoom}px, ${panY / zoom}px); transform-origin: top center; filter: ${activeFilter};`}
      >
        {#each pages as p, idx (idx)}
          <div class="webtoon-slot" data-page-idx={idx}>
            {#if imgCache[idx]}
              <img
                src={imgCache[idx]}
                alt={`Página ${idx + 1}`}
                class="webtoon-img"
                class:gapless={mode === 'webtoon'}
                decoding="async"
                onload={(e) => recordImgLoad(idx, e)}
              />
            {:else if imgErrors[idx]}
              <StatusState mode="error" error={imgErrors[idx]} onRetry={() => loadPage(idx)} onOpenWebView={onOpenWebView} />
            {:else}
              <div class="page-placeholder" onclick={() => loadPage(idx)} role="button" tabindex="0" onkeydown={() => loadPage(idx)}>
                <div class="nox-spinner-sm"></div>
                <span>Carregando página {idx + 1}...</span>
              </div>
            {/if}
          </div>
        {/each}
      </div>
    {:else}
      {@const shown = mode === 'double_page' && currentIndex + 1 < pages.length ? [currentIndex, currentIndex + 1] : [currentIndex]}
      {@const ef = effectiveFitFor(currentIndex)}
      <div
        class="paged-wrap fit-{ef}"
        style={`transform: scale(${zoom}) translate(${panX / zoom}px, ${panY / zoom}px); filter: ${activeFilter};`}
      >
        {#each shown as idx (idx)}
          {#if imgCache[idx]}
            <img
              src={imgCache[idx]}
              alt={`Página ${idx + 1}`}
              class="paged-img fit-{ef}"
              style={ef === 'width' ? `width: ${widthPct}%; max-width: 100%; height: auto;` : ''}
              onload={(e) => recordImgLoad(idx, e)}
              ondblclick={() => { zoom = zoom > 1 ? 1 : 1.75; panX = 0; panY = 0; }}
            />
          {:else if imgErrors[idx]}
            <StatusState mode="error" error={imgErrors[idx]} onRetry={() => loadPage(idx)} onOpenWebView={onOpenWebView} />
          {:else}
            <StatusState mode="loading" title={`Carregando página ${idx + 1}...`} />
          {/if}
        {/each}
      </div>
    {/if}
  </div>

  <!-- Bottom HUD -->
  <footer class="reader-hud bottom">
    <button type="button" class="btn btn-tonal btn-sm" disabled={currentIndex === 0} onclick={() => stepPage(-1)}>
      ← Anterior
    </button>
    <input
      type="range"
      class="page-scrubber"
      min="0"
      max={Math.max(0, pages.length - 1)}
      value={currentIndex}
      oninput={(e) => {
        const target = Number((e.currentTarget as HTMLInputElement).value);
        currentIndex = target;
        if (isContinuous && scrollEl) {
          (scrollEl.querySelector(`[data-page-idx="${target}"]`) as HTMLElement | null)?.scrollIntoView({ behavior: 'auto', block: 'start' });
        }
      }}
    />
    <span class="hud-page-counter">{currentIndex + 1} / {pages.length}</span>
    <button type="button" class="btn btn-primary btn-sm" disabled={currentIndex >= pages.length - 1} onclick={() => stepPage(1)}>
      Próxima →
    </button>
  </footer>
</div>

<style>
  .reader-root {
    position: fixed;
    inset: 0;
    z-index: 80;
    background: #000000;
    color: #f5f2ff;
    display: flex;
    flex-direction: column;
  }
  .reader-hud {
    position: fixed;
    left: 0;
    right: 0;
    z-index: 90;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 14px;
    padding: 12px 20px;
    background: rgba(10, 6, 18, 0.9);
    backdrop-filter: blur(14px);
    transition: transform 200ms ease, opacity 200ms ease;
  }
  .reader-hud.top { top: 0; border-bottom: 1px solid rgba(139, 116, 184, 0.25); }
  .reader-hud.bottom { bottom: 0; border-top: 1px solid rgba(139, 116, 184, 0.25); }
  .reader-root.hud-hidden .reader-hud.top { transform: translateY(-100%); opacity: 0; pointer-events: none; }
  .reader-root.hud-hidden .reader-hud.bottom { transform: translateY(100%); opacity: 0; pointer-events: none; }

  .hud-left, .hud-right { display: flex; align-items: center; gap: 12px; min-width: 0; }
  .hud-titles { min-width: 0; }
  .hud-title { font-size: 1rem; font-weight: 700; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .hud-sub { font-size: 0.82rem; color: var(--text-dim); }
  .page-scrubber { flex: 1; accent-color: var(--accent); max-width: 640px; }
  .hud-page-counter { font-size: 0.88rem; font-weight: 700; min-width: 62px; text-align: center; }

  .reader-settings {
    position: fixed;
    top: 66px;
    right: 18px;
    z-index: 95;
    width: min(360px, 92vw);
    max-height: calc(100vh - 140px);
    overflow-y: auto;
    background: rgba(18, 11, 32, 0.96);
    border: 1px solid rgba(147, 51, 234, 0.38);
    border-radius: 18px;
    padding: 16px;
    display: flex;
    flex-direction: column;
    gap: 16px;
    box-shadow: 0 20px 50px rgba(0, 0, 0, 0.78);
  }
  .rs-section { display: flex; flex-direction: column; gap: 8px; }
  .rs-label { font-size: 0.82rem; font-weight: 700; color: var(--secondary); text-transform: uppercase; letter-spacing: 0.04em; }
  .rs-chips { display: flex; flex-wrap: wrap; gap: 6px; }
  .rs-slider-row { display: grid; grid-template-columns: 1fr auto; gap: 4px 10px; font-size: 0.86rem; color: var(--text-muted); }
  .rs-slider-row input { grid-column: 1 / -1; width: 100%; accent-color: var(--accent); }
  .rs-val { font-weight: 700; color: var(--accent); }

  .reader-stage {
    flex: 1;
    overflow: auto;
    display: flex;
    align-items: center;
    justify-content: center;
    background: #000000;
  }
  .reader-stage.continuous {
    align-items: flex-start;
    padding: 62px 0 76px;
  }
  .webtoon-stack {
    display: flex;
    flex-direction: column;
    align-items: stretch;
    gap: 0;
    margin: 0 auto;
    min-width: 320px;
  }
  .webtoon-slot {
    width: 100%;
    margin: 0;
    padding: 0;
    line-height: 0;
  }
  .webtoon-img {
    width: 100%;
    height: auto;
    max-height: none !important;
    display: block;
    user-select: none;
    margin: 0 auto;
  }
  .webtoon-img:not(.gapless) {
    margin-bottom: 18px;
  }
  .page-placeholder {
    min-height: 360px;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 10px;
    color: var(--text-dim);
    background: #090610;
    line-height: 1.4;
    font-size: 0.9rem;
  }
  .nox-spinner-sm {
    width: 28px;
    height: 28px;
    border-radius: 50%;
    border: 3px solid rgba(147, 51, 234, 0.25);
    border-top-color: var(--accent);
    animation: rspin 0.8s linear infinite;
  }
  @keyframes rspin { to { transform: rotate(360deg); } }

  .paged-wrap {
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 8px;
    width: 100%;
    min-height: 100%;
    padding: 64px 16px 76px;
  }
  .paged-wrap.fit-width {
    align-items: flex-start;
  }
  .paged-img {
    display: block;
    user-select: none;
    transition: transform 120ms ease;
  }
  .paged-img.fit-page {
    max-width: 100%;
    max-height: calc(100vh - 144px);
    width: auto;
    height: auto;
    object-fit: contain;
  }
  .paged-img.fit-height {
    height: calc(100vh - 144px);
    width: auto;
    max-width: none;
    object-fit: contain;
  }
  .paged-img.fit-width {
    width: 100%;
    height: auto;
    max-height: none;
  }
  .paged-img.fit-original {
    width: auto;
    height: auto;
    max-width: none;
    max-height: none;
  }
</style>
