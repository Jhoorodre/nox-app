<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type { RepoExtension } from '../lib/types';
  import { langBadge, langDisplayName } from '../lib/lang';
  import Icon from './Icon.svelte';

  interface Props {
    ext: RepoExtension;
    isInstalled: boolean;
    installedIcon?: string;
    hasUpdate?: boolean;
    busy?: boolean;
    installLabel: string;
    updateLabel: string;
    removeLabel: string;
    onInstall: (ext: RepoExtension) => void;
    onRemove: (pkgName: string) => void;
    onSettings?: (ext: RepoExtension) => void;
  }

  let {
    ext,
    isInstalled,
    installedIcon = '',
    hasUpdate = false,
    busy = false,
    installLabel,
    updateLabel,
    removeLabel,
    onInstall,
    onRemove,
    onSettings,
  }: Props = $props();

  let iconSrc = $state('');
  let failedForUrl = $state('');

  $effect(() => {
    const local = installedIcon;
    const url = ext.iconUrl || '';
    if (local) {
      iconSrc = local;
      return;
    }
    if (isInstalled && ext.pkgName) {
      let alive = true;
      invoke<string>('get_installed_extension_icon', { pkgName: ext.pkgName })
        .then((dataUrl) => {
          if (alive && dataUrl) iconSrc = dataUrl;
          else if (alive && url && failedForUrl !== url) {
            invoke<string>('fetch_extension_icon', { url })
              .then((du) => { if (alive && du) iconSrc = du; })
              .catch(() => { if (alive) failedForUrl = url; });
          }
        })
        .catch(() => {
          if (alive && url && failedForUrl !== url) {
            invoke<string>('fetch_extension_icon', { url })
              .then((du) => { if (alive && du) iconSrc = du; })
              .catch(() => { if (alive) failedForUrl = url; });
          }
        });
      return () => { alive = false; };
    }
    if (!url || failedForUrl === url) {
      if (!url) iconSrc = '';
      return;
    }
    let alive = true;
    invoke<string>('fetch_extension_icon', { url })
      .then((dataUrl) => {
        if (alive && dataUrl) iconSrc = dataUrl;
      })
      .catch(() => {
        if (alive) failedForUrl = url;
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
      <img src={iconSrc} alt={ext.name} loading="lazy" onerror={() => { iconSrc = ''; if (ext.iconUrl) failedForUrl = ext.iconUrl; }} />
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
    {#if isInstalled && onSettings}
      <button class="icon-btn" title="Configurações da extensão" aria-label="Configurações da extensão" onclick={() => onSettings?.(ext)}>
        <Icon name="settings" size={18} />
      </button>
    {/if}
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
    gap: 14px;
    padding: 14px 16px;
    border-radius: 16px;
    background: var(--surface-glass);
    border: 1px solid var(--outline-variant);
    transition: border-color var(--transition-fast), background var(--transition-fast);
  }
  .ext-card:hover { border-color: rgba(147, 51, 234, 0.48); background: var(--surface-high); }
  .ext-icon-box {
    width: 52px; height: 52px; border-radius: 13px; overflow: hidden; flex-shrink: 0;
    background: linear-gradient(145deg, rgba(147, 51, 234, 0.35), rgba(46, 16, 101, 0.7));
    display: flex; align-items: center; justify-content: center;
  }
  .ext-icon-box img { width: 100%; height: 100%; object-fit: cover; display: block; }
  .ext-monogram { font-size: 1.25rem; font-weight: 800; color: var(--on-primary); }
  .ext-meta { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4px; }
  .ext-title-row { display: flex; align-items: center; gap: 7px; min-width: 0; }
  .ext-name { font-size: 1rem; font-weight: 650; color: var(--text); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .ext-sub-row { display: flex; align-items: center; gap: 8px; font-size: 0.84rem; color: var(--text-dim); min-width: 0; }
  .lang-chip { display: inline-flex; align-items: center; padding: 2px 7px; border-radius: 6px; background: rgba(147, 51, 234, 0.24); color: var(--secondary); font-size: 0.74rem; font-weight: 700; letter-spacing: 0.02em; flex-shrink: 0; }
  .ext-ver { font-weight: 500; flex-shrink: 0; }
  .ext-repo { font-size: 0.78rem; color: var(--text-dim); opacity: 0.86; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .mini-badge { display: inline-flex; align-items: center; padding: 2px 6px; border-radius: 5px; font-size: 0.68rem; font-weight: 800; flex-shrink: 0; }
  .mini-badge.nsfw { background: var(--error-container); color: var(--on-error-container); }
  .mini-badge.private { background: var(--accent-soft); color: var(--accent); }
  .ext-actions { flex-shrink: 0; display: flex; align-items: center; gap: 8px; }
</style>
