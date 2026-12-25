<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type { FriendlyError } from '../lib/errors';
  import Icon from './Icon.svelte';
  import StatusState from './StatusState.svelte';

  interface Props {
    work: any;
    mediaTab: 'manga' | 'anime' | 'novel';
    sourceId: string;
    sourcePkg: string;
    sourceName: string;
    sourceBaseUrl: string;
    sourceLang?: string;
    coverSrc: string;
    inLibrary: boolean;
    trackerCount?: number;
    hideMissingChapters?: boolean;
    chapters: any[];
    detailsLoading: boolean;
    chaptersError: FriendlyError | null;
    chapterFilter: string;
    chapterSortAsc: boolean;
    lastReadChapterUrl?: string;
    recommendations?: any[];
    onBack: () => void;
    onToggleLibrary: () => void;
    onOpenTracker: () => void;
    onOpenWebView: () => void;
    onOpenWebViewExternal: () => void;
    onOpenChapter: (ch: any) => void;
    onDownloadChapter: (ch: any) => void;
    onRefresh: () => void;
    onFilterChange: (v: string) => void;
    onToggleSort: () => void;
    onSelectRecommendation?: (item: any) => void;
    onNotify: (msg: string, kind?: 'ok' | 'err' | 'info') => void;
  }

  let {
    work,
    mediaTab,
    sourceId,
    sourcePkg,
    sourceName,
    sourceBaseUrl,
    sourceLang = '',
    coverSrc,
    inLibrary,
    trackerCount = 0,
    hideMissingChapters = false,
    chapters,
    detailsLoading,
    chaptersError,
    chapterFilter,
    chapterSortAsc,
    lastReadChapterUrl = '',
    recommendations = [],
    onBack,
    onToggleLibrary,
    onOpenTracker,
    onOpenWebView,
    onOpenWebViewExternal,
    onOpenChapter,
    onDownloadChapter,
    onRefresh,
    onFilterChange,
    onToggleSort,
    onSelectRecommendation,
    onNotify,
  }: Props = $props();

  let synopsisExpanded = $state(false);
  let customIntervalDays = $state<number | null>(null);
  let showIntervalDialog = $state(false);
  let visibleChCount = $state(80);
  let coverBroken = $state(false);
  let coverFallbackFull = $state('');
  $effect(() => {
    void coverSrc;
    coverBroken = false;
    coverFallbackFull = '';
  });
  const effectiveCoverSrc = $derived(coverFallbackFull || coverSrc);

  const statusLabel = $derived(
    work?.status === 1 ? 'Em andamento'
      : work?.status === 2 ? 'Concluído'
      : work?.status === 3 ? 'Licenciado'
      : work?.status === 4 ? 'Encerrado'
      : work?.status === 5 ? 'Cancelado'
      : work?.status === 6 ? 'Hiato'
      : 'Desconhecido'
  );

  // Exact Android FetchInterval.kt median calculation!
  const fetchIntervalLabel = $derived.by(() => {
    if (customIntervalDays !== null && customIntervalDays > 0) {
      return `${customIntervalDays} dias`;
    }
    const dated = chapters
      .map((c) => Number(c.dateUpload || 0))
      .filter((d) => d > 0)
      .map((d) => Math.floor(d / 86_400_000));
    const uniqueDays = Array.from(new Set(dated)).sort((a, b) => b - a);
    const windowSize = chapters.length <= 8 ? 3 : 10;
    const sample = uniqueDays.slice(0, windowSize);
    if (sample.length < 3) return 'N/A';
    const gaps: number[] = [];
    for (let i = 0; i < sample.length - 1; i++) {
      gaps.push(Math.max(1, sample[i] - sample[i + 1]));
    }
    gaps.sort((a, b) => a - b);
    const median = Math.min(28, Math.max(1, gaps[Math.floor((gaps.length - 1) / 2)]));
    return median === 1 ? '1 dia' : `${median} dias`;
  });

  const filteredChapters = $derived.by(() => {
    const q = chapterFilter.trim().toLowerCase();
    const list = chapters.filter((c) => !q || String(c.name || '').toLowerCase().includes(q));
    return chapterSortAsc ? [...list].reverse() : list;
  });

  // MissingChapters.kt gap computation
  function missingGapAfter(idx: number): number {
    if (hideMissingChapters || chapterSortAsc || idx >= filteredChapters.length - 1) return 0;
    const cur = Number(filteredChapters[idx]?.chapterNumber ?? -1);
    const nxt = Number(filteredChapters[idx + 1]?.chapterNumber ?? -1);
    if (cur < 0 || nxt < 0) return 0;
    const diff = Math.floor(cur) - Math.floor(nxt) - 1;
    return diff > 0 && diff < 500 ? diff : 0;
  }

  const missingTotal = $derived.by(() => {
    if (hideMissingChapters || chapters.length < 2) return 0;
    const nums = chapters.map((c) => Number(c.chapterNumber ?? -1)).filter((n) => n >= 0).sort((a, b) => b - a);
    let m = 0;
    for (let i = 0; i < nums.length - 1; i++) {
      const d = Math.floor(nums[i]) - Math.floor(nums[i + 1]) - 1;
      if (d > 0 && d < 500) m += d;
    }
    return m;
  });

  const nextToRead = $derived.by(() => {
    if (chapters.length === 0) return null;
    if (lastReadChapterUrl) {
      const found = chapters.find((c) => c.url === lastReadChapterUrl);
      if (found) return found;
    }
    return chapters[chapters.length - 1];
  });
</script>

<div class="wd-shell">
  <div class="wd-topbar">
    <button class="btn btn-ghost btn-sm" onclick={onBack}>
      <Icon name="back" size={18} /> <span>Voltar</span>
    </button>
    <button class="btn btn-ghost btn-sm" onclick={onRefresh} disabled={detailsLoading} aria-label="Atualizar obra">
      <Icon name="refresh" size={16} /> <span>Atualizar</span>
    </button>
  </div>

  <!-- Editorial Hero matching Android MangaInfoHeader.kt with ambient halo -->
  <div class="wd-hero">
    {#if effectiveCoverSrc}
      <div class="wd-ambient" style={`background-image:url(${effectiveCoverSrc})`}></div>
    {/if}
    <div class="wd-hero-inner">
      <div class="wd-cover-frame">
        {#if effectiveCoverSrc && !coverBroken}
          <img
            src={effectiveCoverSrc}
            alt={work.title}
            decoding="async"
            onerror={() => {
              if (!coverFallbackFull && effectiveCoverSrc.includes('noxthumb')) {
                coverFallbackFull = effectiveCoverSrc.replace('noxthumb', 'noxcover');
              } else {
                coverBroken = true;
              }
            }}
          />
        {:else}
          <div class="wd-cover-fallback">{(work.title || '?').slice(0, 1)}</div>
        {/if}
      </div>
      <div class="wd-info">
        <h1 class="wd-title">{work.title}</h1>
        <div class="wd-byline">
          {#if work.author}<span>{work.author}</span>{/if}
          {#if work.artist && work.artist !== work.author}<span>• {work.artist}</span>{/if}
        </div>
        <div class="wd-pills">
          <span class="wd-pill status">{statusLabel}</span>
          {#if sourceName}<span class="wd-pill source">{sourceName}</span>{/if}
          {#if sourceLang}<span class="wd-pill lang">{sourceLang.toUpperCase()}</span>{/if}
          {#if missingTotal > 0}
            <span class="wd-pill warn">{missingTotal} ausente(s)</span>
          {/if}
        </div>

        <!-- EXACT 4 Android MangaActionRow Buttons -->
        <div class="wd-action-row">
          <button
            class="wd-action-btn"
            class:active={inLibrary}
            onclick={onToggleLibrary}
          >
            <Icon name={inLibrary ? 'heart' : 'heartOutline'} size={20} />
            <span>{inLibrary ? 'Na biblioteca' : 'Adicionar'}</span>
          </button>
          <button
            class="wd-action-btn"
            class:active={customIntervalDays !== null}
            onclick={() => (showIntervalDialog = true)}
            title="Intervalo médio de atualização"
          >
            <Icon name="clock" size={20} />
            <span>{fetchIntervalLabel}</span>
          </button>
          <button
            class="wd-action-btn"
            class:active={trackerCount > 0}
            onclick={onOpenTracker}
          >
            <Icon name="sync" size={20} />
            <span>{trackerCount > 0 ? `${trackerCount} trackers` : 'Rastreamento'}</span>
          </button>
          <button
            class="wd-action-btn"
            onclick={onOpenWebView}
            oncontextmenu={(e) => { e.preventDefault(); onOpenWebViewExternal(); }}
            title="Clique para abrir WebView interna; clique direito para navegador externo"
          >
            <Icon name="globe" size={20} />
            <span>WebView</span>
          </button>
        </div>

        {#if work.description}
          <p class="wd-synopsis">
            {synopsisExpanded ? work.description : work.description.slice(0, 320) + (work.description.length > 320 ? '…' : '')}
          </p>
          {#if work.description.length > 320}
            <button class="btn btn-ghost btn-sm" style="align-self:flex-start" onclick={() => (synopsisExpanded = !synopsisExpanded)}>
              {synopsisExpanded ? 'Mostrar menos' : 'Mostrar mais'}
            </button>
          {/if}
        {/if}
        {#if work.genre}
          <div class="wd-tags">
            {#each String(work.genre).split(',').map((g) => g.trim()).filter(Boolean).slice(0, 14) as tag}
              <span class="chip">{tag}</span>
            {/each}
          </div>
        {/if}
      </div>
    </div>
  </div>

  <!-- Recommendations Shelf -->
  {#if recommendations.length > 0}
    <div class="wd-recs">
      <div class="section-heading" style="margin-top:8px">
        <span>Recomendações</span>
      </div>
      <div class="wd-recs-row">
        {#each recommendations.slice(0, 12) as rec (rec.url)}
          <button class="wd-rec-card" onclick={() => onSelectRecommendation?.(rec)}>
            <div class="wd-rec-cover">{(rec.title || '?').slice(0, 1)}</div>
            <div class="wd-rec-title">{rec.title}</div>
          </button>
        {/each}
      </div>
    </div>
  {/if}

  <!-- Chapter / Episode List -->
  <div class="section-heading">
    <span>{mediaTab === 'anime' ? 'Episódios' : 'Capítulos'} {!detailsLoading && !chaptersError ? `(${chapters.length})` : ''}</span>
    <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap">
      {#if nextToRead}
        <button class="btn btn-accent btn-sm" onclick={() => onOpenChapter(nextToRead)}>
          <Icon name="play" size={14} /> <span>{lastReadChapterUrl ? 'Continuar' : 'Iniciar'}</span>
        </button>
      {/if}
      <input class="nox-input" style="max-width:200px;height:34px;font-size:0.86rem" placeholder="Filtrar..." value={chapterFilter} oninput={(e) => onFilterChange((e.currentTarget as HTMLInputElement).value)} />
      <button class="btn btn-ghost btn-sm" onclick={onToggleSort}>
        {chapterSortAsc ? '↑ Crescente' : '↓ Recentes'}
      </button>
    </div>
  </div>

  {#if detailsLoading}
    <StatusState mode="loading" title="Carregando obra e capítulos..." message="Aguardando resposta da fonte..." />
  {:else if chaptersError}
    <StatusState
      mode="error"
      error={chaptersError}
      onRetry={onRefresh}
      onOpenWebView={onOpenWebView}
    />
  {:else if filteredChapters.length === 0}
    <StatusState mode="empty" icon="inbox" title="Nenhum capítulo disponível" message="A fonte retornou uma lista vazia para esta obra." onRetry={onRefresh} />
  {:else}
    <div class="chapter-list">
      {#each filteredChapters.slice(0, visibleChCount) as ch, idx (ch.url)}
        {@const gap = missingGapAfter(idx)}
        <div class="chapter-row">
          <button class="ch-main" onclick={() => onOpenChapter(ch)}>
            <span class="ch-name">{ch.name}</span>
            <span class="ch-sub">
              {[ch.scanlator, ch.dateUpload > 0 ? new Date(ch.dateUpload).toLocaleDateString() : ''].filter(Boolean).join(' • ') || 'Disponível'}
            </span>
          </button>
          <button class="icon-btn" title="Baixar offline" aria-label="Baixar offline" onclick={(e) => { e.stopPropagation(); onDownloadChapter(ch); }}>
            <Icon name="download" size={18} />
          </button>
          <button class="icon-btn" aria-label="Abrir" onclick={() => onOpenChapter(ch)}>
            <Icon name="forward" size={18} />
          </button>
        </div>
        {#if gap > 0}
          <div class="missing-sep">— {gap} capítulo(s) ausente(s) —</div>
        {/if}
      {/each}
    </div>
    {#if visibleChCount < filteredChapters.length}
      <div style="text-align:center;margin:14px 0">
        <button class="btn btn-tonal btn-sm" onclick={() => (visibleChCount += 120)}>
          Mostrar mais {mediaTab === 'anime' ? 'episódios' : 'capítulos'} ({filteredChapters.length - visibleChCount} restantes)
        </button>
      </div>
    {/if}
  {/if}
</div>

{#if showIntervalDialog}
  <div class="modal-backdrop" role="dialog" aria-modal="true">
    <div class="modal-card" style="width:min(420px,92vw);display:flex;flex-direction:column;gap:12px">
      <h3 style="margin:0">Intervalo de atualização</h3>
      <p style="margin:0;color:var(--text-dim);font-size:0.88rem">Estimativa atual: <strong>{fetchIntervalLabel}</strong>. Defina um intervalo manual ou deixe automático.</p>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        {#each [null, 1, 3, 7, 14, 28] as d}
          <button class="chip" class:active={customIntervalDays === d} onclick={() => { customIntervalDays = d; showIntervalDialog = false; onNotify(d ? `Intervalo definido para ${d} dia(s).` : 'Intervalo voltou ao cálculo automático.', 'ok'); }}>
            {d === null ? 'Automático' : `${d}d`}
          </button>
        {/each}
      </div>
      <button class="btn btn-ghost" onclick={() => (showIntervalDialog = false)}>Fechar</button>
    </div>
  </div>
{/if}

<style>
  .wd-shell { max-width: min(1680px, 100%); width: 100%; margin: 0 auto; display: flex; flex-direction: column; gap: 14px; padding-bottom: 110px; }
  .wd-topbar { display: flex; justify-content: space-between; align-items: center; }
  .wd-hero { position: relative; border-radius: 22px; overflow: hidden; border: 1px solid var(--outline-variant); background: rgba(12, 8, 22, 0.72); }
  .wd-ambient { position: absolute; inset: -30px; background-size: cover; background-position: center; filter: blur(42px) saturate(1.4) brightness(0.32); opacity: 0.65; pointer-events: none; }
  .wd-hero-inner { position: relative; z-index: 1; display: flex; gap: 26px; padding: 26px; align-items: flex-start; flex-wrap: wrap; }
  .wd-cover-frame { width: 205px; aspect-ratio: 2/3; border-radius: 16px; overflow: hidden; flex-shrink: 0; box-shadow: 0 18px 40px rgba(0,0,0,0.65); background: #1e0f34; }
  .wd-cover-frame img { width: 100%; height: 100%; object-fit: cover; display: block; }
  .wd-cover-fallback { width: 100%; height: 100%; display: flex; align-items: center; justify-content: center; font-size: 3rem; font-weight: 800; color: var(--accent); }
  .wd-info { flex: 1; min-width: 280px; display: flex; flex-direction: column; gap: 12px; }
  .wd-title { margin: 0; font-size: 1.85rem; font-weight: 800; line-height: 1.2; }
  .wd-byline { font-size: 0.94rem; color: var(--text-dim); display: flex; gap: 8px; flex-wrap: wrap; }
  .wd-pills { display: flex; gap: 8px; flex-wrap: wrap; }
  .wd-pill { padding: 4px 10px; border-radius: 999px; font-size: 0.78rem; font-weight: 700; background: rgba(147,51,234,0.22); border: 1px solid rgba(147,51,234,0.4); color: var(--text); }
  .wd-pill.warn { background: rgba(245,158,11,0.2); border-color: rgba(245,158,11,0.5); color: #fbbf24; }
  .wd-action-row { display: grid; grid-template-columns: repeat(4, minmax(100px, 1fr)); gap: 10px; max-width: 620px; }
  .wd-action-btn { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6px; padding: 12px 8px; border-radius: 14px; border: 1px solid var(--outline-variant); background: rgba(255,255,255,0.04); color: var(--text); font-size: 0.8rem; font-weight: 600; cursor: pointer; transition: all 150ms ease; }
  .wd-action-btn:hover { border-color: rgba(147,51,234,0.6); background: rgba(147,51,234,0.16); }
  .wd-action-btn.active { background: #2e1065; border-color: #facc15; color: #facc15; }
  .wd-synopsis { margin: 0; font-size: 0.95rem; line-height: 1.55; color: rgba(245,243,255,0.92); max-width: 78ch; }
  .wd-tags { display: flex; gap: 6px; flex-wrap: wrap; }
  .wd-recs-row { display: flex; gap: 12px; overflow-x: auto; padding-bottom: 6px; }
  .wd-rec-card { all: unset; cursor: pointer; width: 112px; flex-shrink: 0; display: flex; flex-direction: column; gap: 6px; }
  .wd-rec-cover { width: 112px; height: 158px; border-radius: 12px; background: linear-gradient(145deg,#2e1065,#120720); display: flex; align-items: center; justify-content: center; font-size: 1.6rem; font-weight: 800; color: var(--accent); border: 1px solid var(--outline-variant); }
  .wd-rec-title { font-size: 0.8rem; color: var(--text); line-height: 1.25; }
  .chapter-row { display: flex; align-items: center; gap: 8px; }
  .ch-main { all: unset; cursor: pointer; flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 3px; }
  .ch-name { font-weight: 600; font-size: 0.96rem; }
  .ch-sub { font-size: 0.8rem; color: var(--text-dim); }
  .missing-sep { text-align: center; font-size: 0.78rem; color: var(--accent); opacity: 0.85; padding: 6px 0; }
</style>
