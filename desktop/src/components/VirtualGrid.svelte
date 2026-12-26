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

  let offsetMeasured = false;

  function measureMetrics(target: HTMLElement | null, measureLayout = false) {
    if (!rootEl) return;
    if (target) {
      const nextScroll = target.scrollTop;
      if (Math.abs(nextScroll - scrollTop) >= 1) scrollTop = nextScroll;
      if (measureLayout || !offsetMeasured) {
        const gridRect = rootEl.getBoundingClientRect();
        const targetRect = target.getBoundingClientRect();
        const nextViewport = target.clientHeight || window.innerHeight || 720;
        const nextOffset = gridRect.top - targetRect.top + nextScroll;
        if (Math.abs(nextViewport - viewportHeight) >= 1) viewportHeight = nextViewport;
        if (Math.abs(nextOffset - gridOffset) >= 1) gridOffset = nextOffset;
        offsetMeasured = true;
      }
    } else {
      const nextScroll = window.scrollY || 0;
      if (Math.abs(nextScroll - scrollTop) >= 1) scrollTop = nextScroll;
      if (measureLayout || !offsetMeasured) {
        const gridRect = rootEl.getBoundingClientRect();
        const nextViewport = window.innerHeight || 720;
        const nextOffset = gridRect.top + nextScroll;
        if (Math.abs(nextViewport - viewportHeight) >= 1) viewportHeight = nextViewport;
        if (Math.abs(nextOffset - gridOffset) >= 1) gridOffset = nextOffset;
        offsetMeasured = true;
      }
    }
  }

  $effect(() => {
    const el = rootEl;
    if (!el) return;
    const initialW = el.clientWidth;
    if (initialW > 0 && initialW !== containerWidth) containerWidth = initialW;
    let roRaf = 0;
    const ro = new ResizeObserver((entries) => {
      const width = entries[0]?.contentRect.width ?? el.clientWidth;
      if (roRaf) return;
      roRaf = requestAnimationFrame(() => {
        roRaf = 0;
        if (Math.abs(width - containerWidth) >= 1) {
          containerWidth = width;
        }
        measureMetrics(scrollEl, true);
      });
    });
    ro.observe(el);
    return () => {
      if (roRaf) cancelAnimationFrame(roRaf);
      ro.disconnect();
    };
  });

  $effect(() => {
    // Re-measure when items length changes (e.g. filters/tabs toggled)
    void items.length;
    measureMetrics(scrollEl, true);
  });

  $effect(() => {
    const target = scrollEl;
    let rafId = 0;
    offsetMeasured = false;

    const scheduleScroll = () => {
      if (rafId !== 0) return;
      rafId = requestAnimationFrame(() => {
        rafId = 0;
        measureMetrics(target, false);
      });
    };

    const scheduleResize = () => {
      if (rafId !== 0) return;
      rafId = requestAnimationFrame(() => {
        rafId = 0;
        measureMetrics(target, true);
      });
    };

    measureMetrics(target, true);
    const eventTarget: EventTarget = target ?? window;
    eventTarget.addEventListener('scroll', scheduleScroll, { passive: true });
    window.addEventListener('resize', scheduleResize, { passive: true });

    return () => {
      if (rafId !== 0) cancelAnimationFrame(rafId);
      eventTarget.removeEventListener('scroll', scheduleScroll);
      window.removeEventListener('resize', scheduleResize);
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
    contain: layout style paint;
  }
</style>
