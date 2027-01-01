<script lang="ts">
  interface OptionItem {
    value: string | number;
    label: string;
    disabled?: boolean;
  }

  interface Props {
    value: string | number;
    options: OptionItem[];
    onchange?: (val: any) => void;
    placeholder?: string;
    ariaLabel?: string;
    compact?: boolean;
    disabled?: boolean;
    minWidth?: string;
  }

  let {
    value,
    options,
    onchange,
    placeholder = 'Selecionar...',
    ariaLabel = 'Seletor',
    compact = false,
    disabled = false,
    minWidth = '150px',
  }: Props = $props();

  let open = $state(false);
  let openUp = $state(false);
  let alignLeft = $state(false);
  let focusIdx = $state(-1);
  let rootEl: HTMLDivElement | undefined = $state();

  const selectedLabel = $derived(
    options.find((o) => String(o.value) === String(value))?.label ?? placeholder
  );

  function toggle() {
    if (disabled) return;
    open = !open;
    if (open) {
      if (rootEl && typeof window !== 'undefined') {
        const rect = rootEl.getBoundingClientRect();
        openUp = compact || (window.innerHeight - rect.bottom < 260 && rect.top > 240);
        alignLeft = rect.right < 260 && window.innerWidth - rect.left > 240;
      }
      focusIdx = Math.max(0, options.findIndex((o) => String(o.value) === String(value)));
    }
  }

  function pick(opt: OptionItem) {
    if (opt.disabled) return;
    open = false;
    onchange?.(opt.value);
  }

  function onKey(e: KeyboardEvent) {
    if (!open) {
      if (e.key === 'Enter' || e.key === ' ' || e.key === 'ArrowDown') {
        e.preventDefault();
        toggle();
      }
      return;
    }
    if (e.key === 'Escape') {
      e.preventDefault();
      open = false;
    } else if (e.key === 'ArrowDown') {
      e.preventDefault();
      focusIdx = (focusIdx + 1) % Math.max(1, options.length);
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      focusIdx = (focusIdx - 1 + options.length) % Math.max(1, options.length);
    } else if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      const opt = options[focusIdx];
      if (opt) pick(opt);
    }
  }

  $effect(() => {
    if (!open) return;
    const onDocClick = (ev: MouseEvent) => {
      if (rootEl && !rootEl.contains(ev.target as Node)) open = false;
    };
    const onEscCapture = (ev: KeyboardEvent) => {
      if (ev.key === 'Escape') {
        ev.preventDefault();
        ev.stopPropagation();
        open = false;
        rootEl?.querySelector<HTMLButtonElement>('.nox-dd-trigger')?.focus();
      }
    };
    window.addEventListener('mousedown', onDocClick);
    window.addEventListener('keydown', onEscCapture, true);
    return () => {
      window.removeEventListener('mousedown', onDocClick);
      window.removeEventListener('keydown', onEscCapture, true);
    };
  });
</script>

<div
  class="nox-dd"
  class:compact
  class:open
  bind:this={rootEl}
  style={`min-width:${minWidth}`}
>
  <button
    type="button"
    class="nox-dd-trigger"
    aria-haspopup="listbox"
    aria-expanded={open}
    aria-label={ariaLabel}
    {disabled}
    onclick={toggle}
    onkeydown={onKey}
  >
    <span class="nox-dd-label">{selectedLabel}</span>
    <svg class="nox-dd-chev" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <polyline points="6 9 12 15 18 9" />
    </svg>
  </button>

  {#if open}
    <div class="nox-dd-menu" class:open-up={openUp} class:align-left={alignLeft} role="listbox" aria-label={ariaLabel}>
      {#each options as opt, i (String(opt.value))}
        <button
          type="button"
          role="option"
          class="nox-dd-opt"
          class:selected={String(opt.value) === String(value)}
          class:focused={i === focusIdx}
          disabled={opt.disabled}
          aria-selected={String(opt.value) === String(value)}
          onclick={() => pick(opt)}
          onmouseenter={() => (focusIdx = i)}
        >
          <span>{opt.label}</span>
          {#if String(opt.value) === String(value)}
            <span class="nox-dd-check">●</span>
          {/if}
        </button>
      {/each}
    </div>
  {/if}
</div>

<style>
  .nox-dd {
    position: relative;
    display: inline-block;
    max-width: 100%;
  }
  .nox-dd-trigger {
    width: 100%;
    display: inline-flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    padding: 8px 12px;
    border-radius: var(--radius-sm, 10px);
    background: var(--surface-high);
    border: 1px solid var(--outline-variant);
    color: var(--text);
    font-size: var(--type-body-md, 0.875rem);
    font-weight: 500;
    cursor: pointer;
    transition: border-color 140ms ease, background 140ms ease;
    text-align: start;
  }
  .nox-dd.compact .nox-dd-trigger {
    padding: 5px 10px;
    font-size: var(--type-label-md, 0.78rem);
    background: var(--surface-glass-strong);
    border-color: rgba(var(--primary-rgb, 147, 51, 234), 0.42);
  }
  .nox-dd-trigger:hover:not(:disabled),
  .nox-dd.open .nox-dd-trigger {
    border-color: var(--active-color, var(--accent));
    background: var(--surface-highest);
  }
  .nox-dd-trigger:disabled {
    opacity: 0.45;
    cursor: not-allowed;
  }
  .nox-dd-label {
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .nox-dd-chev {
    color: var(--text-dim);
    flex-shrink: 0;
    display: block;
    transition: transform 140ms ease, color 140ms ease;
  }
  .nox-dd.open .nox-dd-chev {
    transform: rotate(180deg);
    color: var(--active-color, var(--accent));
  }
  .nox-dd-menu {
    position: absolute;
    top: calc(100% + 4px);
    inset-inline-end: 0;
    min-width: 100%;
    max-width: min(320px, 85vw);
    max-height: 280px;
    overflow-y: auto;
    z-index: 2500;
    background: var(--surface-high);
    border: 1px solid rgba(var(--primary-rgb, 147, 51, 234), 0.42);
    border-radius: var(--radius-sm, 12px);
    box-shadow: var(--shadow-pop);
    padding: 4px;
    display: flex;
    flex-direction: column;
    gap: 2px;
  }
  .nox-dd-menu.align-left {
    inset-inline-end: auto;
    inset-inline-start: 0;
  }
  .nox-dd-menu.open-up,
  .nox-dd.compact .nox-dd-menu {
    top: auto;
    bottom: calc(100% + 6px);
  }
  .nox-dd-opt {
    width: 100%;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    padding: 8px 10px;
    border: none;
    border-radius: 8px;
    background: transparent;
    color: var(--text);
    font-size: var(--type-body-md, 0.875rem);
    text-align: start;
    cursor: pointer;
    white-space: nowrap;
  }
  .nox-dd-opt:hover:not(:disabled),
  .nox-dd-opt.focused:not(:disabled) {
    background: rgba(var(--primary-rgb, 147, 51, 234), 0.20);
  }
  .nox-dd-opt.selected {
    background: var(--primary-container);
    color: var(--active-color, var(--accent));
    font-weight: 600;
  }
  .nox-dd-check {
    font-size: 0.55rem;
    color: var(--active-color, var(--accent));
    flex-shrink: 0;
  }
</style>
