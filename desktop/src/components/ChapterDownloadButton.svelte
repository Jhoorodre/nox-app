<script lang="ts">
  import type { DownloadStateItem } from '../lib/downloadStore.svelte';

  interface Props {
    state?: DownloadStateItem | null;
    label?: string;
    onStart: () => void;
    onPause?: () => void;
    onResume?: () => void;
    onCancel?: () => void;
    onRetry?: () => void;
    onDelete?: () => void;
  }

  let {
    state = null,
    label = 'Baixar',
    onStart,
    onPause,
    onResume,
    onCancel,
    onRetry,
    onDelete,
  }: Props = $props();

  const status = $derived(state?.status ?? 'none');
  const pct = $derived(
    typeof state?.progressPct === 'number' && Number.isFinite(state.progressPct)
      ? Math.max(0, Math.min(100, state.progressPct))
      : null
  );
  const radius = 11.5;
  const circumference = 2 * Math.PI * radius;
  const dashOffset = $derived(pct !== null ? circumference * (1 - pct / 100) : circumference * 0.72);

  const tooltip = $derived.by(() => {
    if (status === 'queued') return 'Na fila — clique para cancelar';
    if (status === 'preparing') return 'Preparando download...';
    if (status === 'downloading') return pct !== null ? `Baixando ${Math.round(pct)}% — clique para pausar` : 'Baixando... — clique para pausar';
    if (status === 'paused') return pct !== null ? `Pausado (${Math.round(pct)}%) — clique para retomar` : 'Pausado — clique para retomar';
    if (status === 'done') return 'Baixado — clique para excluir download';
    if (status === 'error') return `Erro: ${state?.error || 'falha no download'} — clique para tentar novamente`;
    return label;
  });

  function handleClick(e: MouseEvent) {
    e.stopPropagation();
    if (status === 'none' || status === 'canceled') onStart();
    else if (status === 'queued' || status === 'preparing') onCancel?.();
    else if (status === 'downloading') onPause?.();
    else if (status === 'paused') onResume?.();
    else if (status === 'error') (onRetry ?? onStart)();
    else if (status === 'done') onDelete?.();
  }
</script>

<button
  type="button"
  class="dl-ind dl-{status}"
  title={tooltip}
  aria-label={tooltip}
  data-dl-status={status}
  onclick={handleClick}
>
  {#if status === 'none' || status === 'canceled'}
    <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <path d="M12 4v11" />
      <path d="m7.5 10.5 4.5 4.5 4.5-4.5" />
      <path d="M5 19h14" />
    </svg>
  {:else if status === 'queued' || status === 'preparing'}
    <svg class="dl-spin" width="28" height="28" viewBox="0 0 28 28" aria-hidden="true">
      <circle cx="14" cy="14" r={radius} fill="none" stroke="currentColor" stroke-opacity="0.22" stroke-width="2.4" />
      <circle
        cx="14" cy="14" r={radius} fill="none"
        stroke="var(--accent-secondary, var(--accent, #fbbf24))"
        stroke-width="2.4" stroke-linecap="round"
        stroke-dasharray="{circumference}"
        stroke-dashoffset="{circumference * 0.72}"
      />
    </svg>
    <svg class="dl-inner" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <path d="M12 5v11" />
      <path d="m7.5 11.5 4.5 4.5 4.5-4.5" />
    </svg>
  {:else if status === 'downloading'}
    <svg class:dl-spin={pct === null} class="dl-ring" width="28" height="28" viewBox="0 0 28 28" aria-hidden="true">
      <circle cx="14" cy="14" r={radius} fill="none" stroke="currentColor" stroke-opacity="0.2" stroke-width="2.6" />
      <circle
        cx="14" cy="14" r={radius} fill="none"
        stroke="var(--accent-secondary, var(--accent, #fbbf24))"
        stroke-width="2.6" stroke-linecap="round"
        stroke-dasharray="{circumference}"
        stroke-dashoffset="{dashOffset}"
        style="transition: stroke-dashoffset 220ms linear;"
      />
    </svg>
    <svg class="dl-inner" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="var(--accent-secondary, var(--accent, #fbbf24))" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <path d="M12 5v11" />
      <path d="m7.5 11.5 4.5 4.5 4.5-4.5" />
    </svg>
  {:else if status === 'paused'}
    <svg class="dl-ring" width="28" height="28" viewBox="0 0 28 28" aria-hidden="true">
      <circle cx="14" cy="14" r={radius} fill="none" stroke="currentColor" stroke-opacity="0.2" stroke-width="2.4" />
      {#if pct !== null && pct > 0}
        <circle
          cx="14" cy="14" r={radius} fill="none"
          stroke="var(--accent-secondary, var(--accent, #fbbf24))"
          stroke-opacity="0.7"
          stroke-width="2.4" stroke-linecap="round"
          stroke-dasharray="{circumference}"
          stroke-dashoffset="{dashOffset}"
        />
      {/if}
    </svg>
    <svg class="dl-inner" width="11" height="11" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
      <rect x="6" y="4" width="4" height="16" rx="1" />
      <rect x="14" y="4" width="4" height="16" rx="1" />
    </svg>
  {:else if status === 'done'}
    <svg width="20" height="20" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true" style="color: var(--accent-secondary, var(--accent, #fbbf24))">
      <path d="M12 2a10 10 0 1 0 10 10A10 10 0 0 0 12 2Zm-1.15 14.35-3.9-3.9 1.4-1.4 2.5 2.5 5.4-5.4 1.4 1.4Z" />
    </svg>
  {:else if status === 'error'}
    <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#f87171" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <circle cx="12" cy="12" r="9.5" />
      <path d="M12 8v5" />
      <path d="M12 16h.01" />
    </svg>
  {/if}
</button>

<style>
  .dl-ind {
    position: relative;
    width: 32px;
    height: 32px;
    flex-shrink: 0;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    border-radius: 999px;
    border: none;
    background: transparent;
    color: var(--text-dim, #a1a1aa);
    cursor: pointer;
    padding: 0;
    transition: background-color 140ms ease, color 140ms ease;
  }
  .dl-ind:hover {
    background: rgba(255, 255, 255, 0.08);
    color: var(--text, #f4f4f5);
  }
  .dl-ind:focus:not(:focus-visible) {
    outline: none;
  }
  .dl-ring {
    transform: rotate(-90deg);
  }
  .dl-inner {
    position: absolute;
    pointer-events: none;
  }
  .dl-spin {
    animation: nox-dl-spin 1.1s linear infinite;
    transform-origin: 50% 50%;
  }
  @keyframes nox-dl-spin {
    from { transform: rotate(0deg); }
    to { transform: rotate(360deg); }
  }
</style>
