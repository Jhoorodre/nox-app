<script lang="ts" generics="T">
  import type { Snippet } from 'svelte';

  interface Props {
    items: T[];
    minItemWidth?: number;
    itemHeight?: number;
    gap?: number;
    scrollEl?: HTMLElement | null;
    overscanRows?: number;
    columnsOverride?: number;
    className?: string;
    getKey: (item: T) => string;
    children: Snippet<[T]>;
  }

  let {
    items,
    minItemWidth = 176,
    itemHeight = 264,
    gap = 14,
    scrollEl = null,
    overscanRows = 2,
    columnsOverride = 0,
    className = '',
    getKey,
    children,
  }: Props = $props();

  let rootEl: HTMLDivElement | undefined = $state();
  let containerWidth = $state(0);
  let scrollTop = $state(0);
  let viewportHeight = $state(720);
  let gridOffset = $state(0);

  const safeGap = $derived(Math.max(0, gap));
  const safeItemHeight = $derived(Math.max(32, itemHeight));
  const safeMinWidth = $derived(Math.max(60, minItemWidth));
  const safeOverscan = $derived(Math.max(1, Math.floor(overscanRows)));

  const cols = $derived.by(() => {
    if (columnsOverride > 0) return Math.floor(columnsOverride);
    if (containerWidth <= 0) return 1;
    return Math.max(1, Math.floor((containerWidth + safeGap) / (safeMinWidth + safeGap)));
  });

  const rowStride = $derived(safeItemHeight + safeGap);
  const totalRows = $derived(Math.ceil(items.length / cols));
  const totalHeight = $derived(totalRows > 0 ? totalRows * rowStride - safeGap : 0);

  const startRow = $derived.by(() => {
    if (totalRows === 0) return 0;
    const localTop = Math.max(0, scrollTop - gridOffset);
    const raw = Math.floor(localTop / rowStride) - safeOverscan;
    return Math.max(0, Math.min(totalRows - 1, raw));
  });

  const endRow = $derived.by(() => {
    if (totalRows === 0) return 0;
    const localBottom = Math.max(0, scrollTop + viewportHeight - gridOffset);
    const raw = Math.ceil(localBottom / rowStride) + safeOverscan;
    return Math.max(startRow, Math.min(totalRows, raw));
  });

  const startIdx = $derived(startRow * cols);
  const offsetY = $derived(startRow * rowStride);
  const visibleItems = $derived.by(() => {
    if (items.length === 0) return [] as T[];
    return items.slice(startIdx, Math.min(items.length, endRow * cols));
  });

  function measureMetrics(target: HTMLElement | null) {
    if (!rootEl) return;
    const gridRect = rootEl.getBoundingClientRect();
    if (target) {
      const targetRect = target.getBoundingClientRect();
      const nextScroll = target.scrollTop;
      const nextViewport = target.clientHeight || window.innerHeight || 720;
      const nextOffset = gridRect.top - targetRect.top + nextScroll;
      if (Math.abs(nextScroll - scrollTop) >= 1) scrollTop = nextScroll;
      if (Math.abs(nextViewport - viewportHeight) >= 1) viewportHeight = nextViewport;
      if (Math.abs(nextOffset - gridOffset) >= 1) gridOffset = nextOffset;
    } else {
      const nextScroll = window.scrollY || 0;
      const nextViewport = window.innerHeight || 720;
      const nextOffset = gridRect.top + nextScroll;
      if (Math.abs(nextScroll - scrollTop) >= 1) scrollTop = nextScroll;
      if (Math.abs(nextViewport - viewportHeight) >= 1) viewportHeight = nextViewport;
      if (Math.abs(nextOffset - gridOffset) >= 1) gridOffset = nextOffset;
    }
  }

  $effect(() => {
    const el = rootEl;
    if (!el) return;
    const initialW = el.clientWidth;
    if (initialW > 0 && initialW !== containerWidth) containerWidth = initialW;
    const ro = new ResizeObserver((entries) => {
      const width = entries[0]?.contentRect.width ?? el.clientWidth;
      if (Math.abs(width - containerWidth) >= 1) {
        containerWidth = width;
      }
      measureMetrics(scrollEl);
    });
    ro.observe(el);
    return () => ro.disconnect();
  });

  $effect(() => {
    // Re-measure when items length changes (e.g. filters/tabs toggled)
    void items.length;
    measureMetrics(scrollEl);
  });

  $effect(() => {
    const target = scrollEl;
    let rafId = 0;

    const scheduleMeasure = () => {
      if (rafId !== 0) return;
      rafId = requestAnimationFrame(() => {
        rafId = 0;
        measureMetrics(target);
      });
    };

    measureMetrics(target);
    const eventTarget: EventTarget = target ?? window;
    eventTarget.addEventListener('scroll', scheduleMeasure, { passive: true });
    window.addEventListener('resize', scheduleMeasure, { passive: true });

    return () => {
      if (rafId !== 0) cancelAnimationFrame(rafId);
      eventTarget.removeEventListener('scroll', scheduleMeasure);
      window.removeEventListener('resize', scheduleMeasure);
    };
  });
</script>

<div
  class="vgrid-spacer {className}"
  bind:this={rootEl}
  style:height="{totalHeight}px"
>
  <div
    class="vgrid-window"
    role="list"
    style:transform="translate3d(0, {offsetY}px, 0)"
    style:grid-template-columns="repeat({cols}, minmax(0, 1fr))"
    style:gap="{safeGap}px"
    style:grid-auto-rows="{safeItemHeight}px"
  >
    {#each visibleItems as item, idx (getKey(item))}
      <div
        class="vgrid-cell"
        role="listitem"
        aria-setsize={items.length}
        aria-posinset={startIdx + idx + 1}
      >
        {@render children(item)}
      </div>
    {/each}
  </div>
</div>

<style>
  .vgrid-spacer {
    position: relative;
    width: 100%;
    min-width: 0;
    contain: layout style;
  }
  .vgrid-window {
    position: absolute;
    top: 0;
    inset-inline: 0;
    display: grid;
    width: 100%;
    min-width: 0;
    will-change: transform;
  }
  .vgrid-cell {
    min-width: 0;
    min-height: 0;
    height: 100%;
    display: flex;
    flex-direction: column;
    contain: layout style;
  }
</style>
