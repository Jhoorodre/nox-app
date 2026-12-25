<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import Icon from './Icon.svelte';
  import NoxSelect from './ui/NoxSelect.svelte';

  interface Props {
    workTitle: string;
    chapterTitle: string;
    text: string;
    initialScrollRatio?: number;
    hasPrev?: boolean;
    hasNext?: boolean;
    loading?: boolean;
    runtimeLabel?: string;
    onBack: () => void;
    onPrev?: () => void;
    onNext?: () => void;
    onProgress?: (scrollRatio: number) => void;
  }

  let {
    workTitle,
    chapterTitle,
    text,
    initialScrollRatio = 0,
    hasPrev = false,
    hasNext = false,
    loading = false,
    runtimeLabel = '',
    onBack,
    onPrev,
    onNext,
    onProgress,
  }: Props = $props();

  let fontFamily = $state<'serif' | 'sans' | 'mono'>('serif');
  let fontSize = $state(19);
  let lineHeight = $state(1.75);
  let maxWidth = $state(740);
  let readerTheme = $state<'amoled' | 'obsidian' | 'sepia' | 'light'>('amoled');
  let controlsOpen = $state(false);
  let scrollEl: HTMLElement | undefined = $state();
  let progressPct = $state(0);
  let lastSaved = 0;

  const paragraphs = $derived(
    text
      .split(/\n{2,}|\r\n\r\n/)
      .map((p) => p.trim())
      .filter(Boolean)
  );
  const estMinutes = $derived(Math.max(1, Math.round(text.split(/\s+/).filter(Boolean).length / 220)));

  $effect(() => {
    invoke<Record<string, string>>('get_all_app_settings')
      .then((m) => {
        if (m['novel.fontFamily']) fontFamily = JSON.parse(m['novel.fontFamily']);
        if (m['novel.fontSize']) fontSize = Number(JSON.parse(m['novel.fontSize']));
        if (m['novel.lineHeight']) lineHeight = Number(JSON.parse(m['novel.lineHeight']));
        if (m['novel.maxWidth']) maxWidth = Number(JSON.parse(m['novel.maxWidth']));
        if (m['novel.theme']) readerTheme = JSON.parse(m['novel.theme']);
      })
      .catch(() => {});
  });

  function savePref(key: string, val: any) {
    invoke('set_app_setting', { key, valueJson: JSON.stringify(val) }).catch(() => {});
  }

  $effect(() => {
    if (!scrollEl || loading || !text) return;
    if (initialScrollRatio > 0.01 && initialScrollRatio < 0.99) {
      requestAnimationFrame(() => {
        if (!scrollEl) return;
        const maxS = scrollEl.scrollHeight - scrollEl.clientHeight;
        if (maxS > 0) scrollEl.scrollTop = maxS * initialScrollRatio;
      });
    } else {
      scrollEl.scrollTop = 0;
    }
  });

  function onScroll() {
    if (!scrollEl) return;
    const maxS = Math.max(1, scrollEl.scrollHeight - scrollEl.clientHeight);
    const ratio = Math.max(0, Math.min(1, scrollEl.scrollTop / maxS));
    progressPct = Math.round(ratio * 100);
    const now = Date.now();
    if (now - lastSaved > 2000) {
      lastSaved = now;
      onProgress?.(ratio);
    }
  }

  function onKey(e: KeyboardEvent) {
    if (e.key === 'Escape') {
      if (controlsOpen) controlsOpen = false;
      else onBack();
    } else if (e.key === 'ArrowLeft' && hasPrev) {
      onPrev?.();
    } else if (e.key === 'ArrowRight' && hasNext) {
      onNext?.();
    }
  }
</script>

<svelte:window onkeydown={onKey} />

<div class="nr-root nr-{readerTheme}" role="region" aria-label="Leitor de Light Novel">
  <header class="nr-top">
    <button type="button" class="icon-btn" onclick={onBack} title="Voltar (Esc)">
      <Icon name="back" size={20} />
    </button>
    <div class="nr-titles">
      <div class="nr-work">{workTitle}</div>
      <div class="nr-ch">{chapterTitle} · ~{estMinutes} min{runtimeLabel ? ` · ${runtimeLabel}` : ''}</div>
    </div>
    <button type="button" class="icon-btn" onclick={() => (controlsOpen = !controlsOpen)} title="Configurações de leitura">
      <Icon name="palette" size={20} />
    </button>
  </header>

  {#if controlsOpen}
    <div class="nr-settings">
      <label class="nr-ctl">
        <span>Fonte</span>
        <NoxSelect
          value={fontFamily}
          options={[
            { value: 'serif', label: 'Serifa (Livro)' },
            { value: 'sans', label: 'Sans-serif' },
            { value: 'mono', label: 'Monoespaçada' },
          ]}
          onchange={(v) => { fontFamily = v; savePref('novel.fontFamily', v); }}
        />
      </label>
      <label class="nr-ctl">
        <span>Tema</span>
        <NoxSelect
          value={readerTheme}
          options={[
            { value: 'amoled', label: 'Preto AMOLED' },
            { value: 'obsidian', label: 'Roxo Obsidiana' },
            { value: 'sepia', label: 'Sépia' },
            { value: 'light', label: 'Claro' },
          ]}
          onchange={(v) => { readerTheme = v; savePref('novel.theme', v); }}
        />
      </label>
      <label class="nr-ctl">
        <span>Tamanho ({fontSize}px)</span>
        <input type="range" min="14" max="30" step="1" bind:value={fontSize} oninput={() => savePref('novel.fontSize', fontSize)} />
      </label>
      <label class="nr-ctl">
        <span>Entrelinha ({lineHeight.toFixed(2)})</span>
        <input type="range" min="1.3" max="2.3" step="0.05" bind:value={lineHeight} oninput={() => savePref('novel.lineHeight', lineHeight)} />
      </label>
      <label class="nr-ctl">
        <span>Largura ({maxWidth}px)</span>
        <input type="range" min="520" max="1100" step="20" bind:value={maxWidth} oninput={() => savePref('novel.maxWidth', maxWidth)} />
      </label>
    </div>
  {/if}

  <main class="nr-scroll" bind:this={scrollEl} onscroll={onScroll}>
    <article
      class="nr-article font-{fontFamily}"
      style={`max-width:${maxWidth}px;font-size:${fontSize}px;line-height:${lineHeight}`}
    >
      {#if loading}
        <p class="nr-loading">Carregando capítulo...</p>
      {:else if paragraphs.length === 0}
        <p class="nr-loading">Nenhum texto encontrado para este capítulo.</p>
      {:else}
        <h1 class="nr-h1">{chapterTitle}</h1>
        {#each paragraphs as p, i (i)}
          <p class="nr-p">{p}</p>
        {/each}
        <div class="nr-end-nav">
          <button type="button" class="btn btn-tonal" disabled={!hasPrev} onclick={onPrev}>
            <Icon name="back" size={16} /> Anterior
          </button>
          <button type="button" class="btn btn-primary" disabled={!hasNext} onclick={onNext}>
            Próximo <Icon name="forward" size={16} />
          </button>
        </div>
      {/if}
    </article>
  </main>

  <footer class="nr-foot">
    <div class="nr-bar"><div class="nr-bar-fill" style={`width:${progressPct}%`}></div></div>
    <span>{progressPct}%</span>
  </footer>
</div>

<style>
  .nr-root {
    position: fixed;
    inset: 0;
    z-index: 1950;
    display: flex;
    flex-direction: column;
  }
  .nr-amoled { background: #000000; color: #eceaf5; }
  .nr-obsidian { background: #0c0716; color: #f1ecff; }
  .nr-sepia { background: #f4ecd8; color: #3a2d1d; }
  .nr-light { background: #ffffff; color: #1b1625; }

  .nr-top {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 10px 18px;
    border-bottom: 1px solid rgba(147, 51, 234, 0.25);
    background: inherit;
    flex-shrink: 0;
  }
  .nr-titles { flex: 1; min-width: 0; }
  .nr-work { font-size: 0.85rem; opacity: 0.72; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .nr-ch { font-size: 0.98rem; font-weight: 700; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }

  .nr-settings {
    display: flex;
    flex-wrap: wrap;
    gap: 14px;
    padding: 12px 20px;
    border-bottom: 1px solid rgba(147, 51, 234, 0.25);
    background: rgba(18, 11, 32, 0.96);
    color: #fff;
    align-items: center;
    justify-content: center;
  }
  .nr-ctl {
    display: flex;
    flex-direction: column;
    gap: 4px;
    font-size: 0.78rem;
    color: #cfc4e8;
    min-width: 140px;
  }

  .nr-scroll {
    flex: 1;
    overflow-y: auto;
    padding: 36px 28px 80px;
    -webkit-overflow-scrolling: touch;
  }
  .nr-article { margin: 0 auto; }
  .font-serif { font-family: "Georgia", "Liberation Serif", "Noto Serif", serif; }
  .font-sans { font-family: var(--font-sans); }
  .font-mono { font-family: var(--font-mono); }

  .nr-h1 { font-size: 1.5em; margin: 0 0 1.2em; line-height: 1.25; }
  .nr-p { margin: 0 0 1.05em; text-align: justify; hyphens: auto; }
  .nr-loading { opacity: 0.7; text-align: center; padding: 64px 0; }
  .nr-end-nav {
    display: flex;
    justify-content: space-between;
    gap: 12px;
    margin-top: 40px;
    padding-top: 20px;
    border-top: 1px solid rgba(147, 51, 234, 0.25);
  }
  .nr-foot {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 8px 18px;
    font-size: 0.76rem;
    opacity: 0.75;
    border-top: 1px solid rgba(147, 51, 234, 0.2);
  }
  .nr-bar { flex: 1; height: 4px; border-radius: 99px; background: rgba(147, 51, 234, 0.22); overflow: hidden; }
  .nr-bar-fill { height: 100%; background: var(--accent, #fbbf24); }
</style>
