<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type { RepoExtension } from '../lib/types';
  import { langBadge, langDisplayName } from '../lib/lang';
  import Icon from './Icon.svelte';

  interface Props {
    ext: RepoExtension;
    isInstalled: boolean;
    hasUpdate?: boolean;
    busy?: boolean;
    installLabel: string;
    updateLabel: string;
    removeLabel: string;
    onInstall: (ext: RepoExtension) => void;
    onRemove: (pkgName: string) => void;
  }

  let {
    ext,
    isInstalled,
    hasUpdate = false,
    busy = false,
    installLabel,
    updateLabel,
    removeLabel,
    onInstall,
    onRemove,
  }: Props = $props();

  let iconSrc = $state('');
  let failed = $state(false);

  // Lazy-fetch extension icon via Rust proxy so icons display reliably without CORS issues
  $effect(() => {
    const url = ext.iconUrl;
    if (!url || failed) return;
    let alive = true;
    invoke<string>('fetch_extension_icon', { url })
      .then((dataUrl) => {
        if (alive && dataUrl) iconSrc = dataUrl;
      })
      .catch(() => {
        if (alive) failed = true;
      });
    return () => {
      alive = false;
    };
  });

  const monogram = $derived((ext.name || '?').trim().slice(0, 1).toUpperCase());
</script>

<div class="ext-card">
  <div class="ext-icon-box">
    {#if iconSrc}
      <img src={iconSrc} alt={ext.name} loading="lazy" />
    {:else}
      <span class="ext-monogram">{monogram}</span>
    {/if}
  </div>

  <div class="ext-meta">
    <div class="ext-title-row">
      <span class="ext-name" title={ext.name}>{ext.name}</span>
      {#if ext.isPrivate}
        <span class="mini-badge private" title="Privada">
          <Icon name="lock" size={11} />
        </span>
      {/if}
      {#if ext.isNsfw}
        <span class="mini-badge nsfw">18+</span>
      {/if}
    </div>
    <div class="ext-sub-row">
      <span class="lang-chip" title={langDisplayName(ext.lang)}>{langBadge(ext.lang)}</span>
      <span class="ext-ver">v{ext.versionName}</span>
    </div>
    {#if ext.repoName}
      <div class="ext-repo" title={ext.repoName}>{ext.repoName}</div>
    {/if}
  </div>

  <div class="ext-actions">
    {#if isInstalled && !hasUpdate}
      <button class="btn btn-tonal btn-sm" onclick={() => onRemove(ext.pkgName)} disabled={busy}>
        {removeLabel}
      </button>
    {:else if hasUpdate}
      <button class="btn btn-accent btn-sm" onclick={() => onInstall(ext)} disabled={busy}>
        {updateLabel}
      </button>
    {:else}
      <button class="btn btn-primary btn-sm" onclick={() => onInstall(ext)} disabled={busy}>
        {installLabel}
      </button>
    {/if}
  </div>
</div>

<style>
  .ext-card {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 11px 13px;
    border-radius: var(--radius-md);
    background: var(--surface-glass);
    border: 1px solid var(--outline-variant);
    transition: border-color var(--transition-fast), background var(--transition-fast);
  }
  .ext-card:hover {
    border-color: rgba(147, 51, 234, 0.45);
    background: var(--surface-high);
  }
  .ext-icon-box {
    width: 42px;
    height: 42px;
    border-radius: 10px;
    overflow: hidden;
    flex-shrink: 0;
    background: linear-gradient(145deg, rgba(147, 51, 234, 0.35), rgba(46, 16, 101, 0.7));
    display: flex;
    align-items: center;
    justify-content: center;
  }
  .ext-icon-box img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    display: block;
  }
  .ext-monogram {
    font-size: 17px;
    font-weight: 800;
    color: var(--on-primary);
  }
  .ext-meta {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 4px;
  }
  .ext-title-row {
    display: flex;
    align-items: center;
    gap: 6px;
    min-width: 0;
  }
  .ext-name {
    font-size: 14px;
    font-weight: 600;
    color: var(--text);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .ext-sub-row {
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: 12px;
    color: var(--text-dim);
    min-width: 0;
  }
  .lang-chip {
    display: inline-flex;
    align-items: center;
    padding: 1px 6px;
    border-radius: 5px;
    background: rgba(147, 51, 234, 0.22);
    color: var(--secondary);
    font-size: 10.5px;
    font-weight: 700;
    letter-spacing: 0.02em;
    flex-shrink: 0;
  }
  .ext-ver {
    font-weight: 500;
    flex-shrink: 0;
  }
  .ext-repo {
    font-size: 11px;
    color: var(--text-dim);
    opacity: 0.82;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .mini-badge {
    display: inline-flex;
    align-items: center;
    padding: 1px 5px;
    border-radius: 4px;
    font-size: 10px;
    font-weight: 800;
    flex-shrink: 0;
  }
  .mini-badge.nsfw {
    background: var(--error-container);
    color: var(--on-error-container);
  }
  .mini-badge.private {
    background: var(--accent-soft);
    color: var(--accent);
  }
  .ext-actions {
    flex-shrink: 0;
  }
</style>
