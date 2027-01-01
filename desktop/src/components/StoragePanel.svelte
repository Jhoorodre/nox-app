<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type {
    IndexedDownloadDto,
    MigrationMode,
    MigrationResultDto,
    StorageStatusDto,
  } from '../lib/types';
  import Icon from './Icon.svelte';

  interface MigrationPreviewDto {
    fromDir: string;
    toDir: string;
    filesCount: number;
    totalBytes: number;
    availableBytes: number;
    enoughSpace: boolean;
    conflictsCount: number;
  }

  interface Props {
    status: StorageStatusDto | null;
    indexed: IndexedDownloadDto[];
    onRefresh: () => Promise<void>;
    onOpenOffline: (item: IndexedDownloadDto) => Promise<void>;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  }

  let { status, indexed, onRefresh, onOpenOffline, onNotify }: Props = $props();

  let busy = $state(false);
  let pendingPath = $state<string | null>(null);
  let preview = $state<MigrationPreviewDto | null>(null);
  let selectedMode = $state<MigrationMode>('migrate_move');
  let lastMigration = $state<MigrationResultDto | null>(null);
  let cacheStats = $state<{
    coversBytes: number; coversCount: number;
    iconsBytes: number; iconsCount: number;
    pagesBytes: number; pagesCount: number;
    tempBytes: number; tempCount: number;
    ramCoversBytes: number; ramPagesBytes: number;
    metadataEntries: number; totalBytes: number;
  } | null>(null);

  async function refreshCacheStats() {
    cacheStats = await invoke<any>('cache_get_stats').catch(() => null);
  }

  async function clearCache(category: string, label: string) {
    try {
      const freed = await invoke<number>('cache_clear', { category });
      await refreshCacheStats();
      onNotify(`Cache de ${label} limpo (${fmtBytes(freed)} liberados). Biblioteca, histórico e downloads preservados.`, 'ok');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao limpar cache.', 'err');
    }
  }

  $effect(() => {
    void refreshCacheStats();
  });

  function fmtBytes(b: number): string {
    if (!Number.isFinite(b) || b <= 0) return '0 B';
    const units = ['B', 'KB', 'MB', 'GB', 'TB'];
    let i = 0;
    let v = b;
    while (v >= 1024 && i < units.length - 1) {
      v /= 1024;
      i++;
    }
    return `${v.toFixed(i === 0 ? 0 : 1)} ${units[i]}`;
  }

  function stateLabel(st: string): { text: string; cls: string } {
    if (st === 'OK') return { text: 'Acessível e gravável', cls: 'ok' };
    if (st === 'PERMISSION_LOST') return { text: 'Sem permissão de escrita', cls: 'err' };
    return { text: 'Indisponível', cls: 'err' };
  }

  async function pickUnifiedFolder() {
    const chosen = await invoke<string | null>('storage_pick_folder', {
      title: 'Selecionar pasta do Project Nox',
      initialDir: status?.config.baseDir || null,
    });
    if (!chosen) return;
    pendingPath = chosen;
    selectedMode = 'migrate_move';
    preview = await invoke<MigrationPreviewDto>('storage_preview_migration', { newDir: chosen }).catch(() => null);
  }

  async function confirmMigration() {
    if (!pendingPath || !pendingPath.trim()) return;
    busy = true;
    try {
      const res = await invoke<MigrationResultDto>('storage_set_unified_dir', {
        newDir: pendingPath.trim(),
        mode: selectedMode,
      });
      lastMigration = res;
      pendingPath = null;
      preview = null;
      await onRefresh();
      onNotify(res.detail, 'ok');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao alterar pasta do Project Nox.', 'err');
    } finally {
      busy = false;
    }
  }

  async function openMainFolder() {
    try {
      await invoke('storage_open_folder', { which: 'base', customPath: null });
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao abrir pasta.', 'err');
    }
  }

  async function openItemFolder(item: IndexedDownloadDto) {
    try {
      const target = item.isArchive ? item.path.replace(/[/\\][^/\\]+$/, '') : item.path;
      await invoke('storage_open_folder', { which: null, customPath: target });
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao abrir pasta.', 'err');
    }
  }

  async function toggleCbz() {
    if (!status) return;
    try {
      await invoke('storage_set_cbz_mode', { saveAsCbz: !status.config.saveAsCbz });
      await onRefresh();
      onNotify(!status.config.saveAsCbz ? 'Downloads de mangá serão salvos como .CBZ.' : 'Downloads de mangá serão salvos em pastas de imagens.');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao salvar formato.', 'err');
    }
  }

  async function restoreDefaults() {
    busy = true;
    try {
      await invoke('storage_restore_defaults');
      await onRefresh();
      onNotify('Pasta padrão restaurada.');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao restaurar pasta padrão.', 'err');
    } finally {
      busy = false;
    }
  }

  async function recoverMigration() {
    busy = true;
    try {
      const msg = await invoke<string>('storage_recover_migration');
      await onRefresh();
      onNotify(msg, 'ok');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro na recuperação.', 'err');
    } finally {
      busy = false;
    }
  }
</script>

{#if !status}
  <div class="surface-card" style="padding:20px">Carregando informações de armazenamento...</div>
{:else}
  {@const baseSt = stateLabel(status.state)}
  <div style="display:flex;flex-direction:column;gap:14px" data-testid="unified-storage-panel">
    {#if status.pendingJournal}
      <div class="surface-card" style="padding:16px;border-color:#f59e0b;display:flex;justify-content:space-between;align-items:center;gap:12px;flex-wrap:wrap">
        <div>
          <strong style="color:#f59e0b">Migração interrompida detectada</strong>
          <div style="font-size:0.84rem;color:var(--text-muted);margin-top:2px">
            Origem preservada: {status.pendingJournal.fromDir} → {status.pendingJournal.toDir} ({status.pendingJournal.phase})
          </div>
        </div>
        <button type="button" class="btn btn-accent btn-sm" disabled={busy} onclick={recoverMigration}>
          <Icon name="refresh" size={14} /> <span>Recuperar com segurança</span>
        </button>
      </div>
    {/if}

    <!-- Single unified folder matching Project Nox Android (AD3-08) -->
    <div class="surface-card" style="padding:20px;display:flex;flex-direction:column;gap:14px">
      <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:14px;flex-wrap:wrap">
        <div style="min-width:0;flex:1">
          <h3 style="margin:0;font-size:1rem">Pasta do Project Nox</h3>
          <div style="font-size:0.9rem;color:var(--text-muted);word-break:break-all;margin-top:6px" data-testid="unified-storage-path">
            {status.config.baseDir}
          </div>
          <div style="font-size:0.8rem;margin-top:5px;color:{baseSt.cls === 'ok' ? 'var(--ok, #34d399)' : 'var(--danger, #f87171)'}">
            ● {baseSt.text}
          </div>
          <div style="font-size:0.78rem;color:var(--text-dim);margin-top:6px">
            Mangás, animes, light novels, streaming, traduções e backups são organizados automaticamente dentro desta pasta.
          </div>
        </div>
        <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
          <button type="button" class="btn btn-primary btn-sm" disabled={busy} onclick={pickUnifiedFolder}>
            <Icon name="folder" size={14} /> <span>Alterar pasta</span>
          </button>
          <button type="button" class="btn btn-tonal btn-sm" onclick={openMainFolder}>
            Abrir pasta
          </button>
        </div>
      </div>

      <div class="pref-divider"></div>

      <div style="display:flex;align-items:center;justify-content:space-between;gap:12px">
        <div>
          <div style="font-weight:600">Salvar capítulos como arquivos .CBZ</div>
          <div style="font-size:0.82rem;color:var(--text-dim)">Compatível diretamente com leitores externos. Quando desligado, salva imagens numeradas.</div>
        </div>
        <button role="switch" aria-checked={status.config.saveAsCbz} type="button" aria-label="Salvar em CBZ" class="nox-switch" class:on={status.config.saveAsCbz} onclick={toggleCbz}></button>
      </div>

      <div class="pref-divider"></div>

      <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:10px">
        <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03)">
          <div style="font-size:0.75rem;color:var(--text-dim)">Espaço livre no disco</div>
          <div style="font-size:1.05rem;font-weight:700;color:var(--accent)">{fmtBytes(status.availableBytes)}</div>
          <div style="font-size:0.72rem;color:var(--text-dim)">de {fmtBytes(status.totalDiskBytes)}</div>
        </div>
        <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03)">
          <div style="font-size:0.75rem;color:var(--text-dim)">Uso total do Project Nox</div>
          <div style="font-size:1.05rem;font-weight:700">{fmtBytes(status.usage.totalNoxBytes)}</div>
        </div>
        <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03)">
          <div style="font-size:0.75rem;color:var(--text-dim)">Mangás / Animes</div>
          <div style="font-size:0.88rem;font-weight:600">{fmtBytes(status.usage.mangaBytes)} • {fmtBytes(status.usage.animeBytes)}</div>
        </div>
        <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03)">
          <div style="font-size:0.75rem;color:var(--text-dim)">Novels / Streaming</div>
          <div style="font-size:0.88rem;font-weight:600">{fmtBytes(status.usage.novelBytes)} • {fmtBytes(status.usage.streamingBytes ?? 0)}</div>
        </div>
        <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03)">
          <div style="font-size:0.75rem;color:var(--text-dim)">Traduções / Backups / Local</div>
          <div style="font-size:0.88rem;font-weight:600">{fmtBytes(status.usage.translationsBytes)} • {fmtBytes(status.usage.backupsBytes)} • {fmtBytes(status.usage.localBytes)}</div>
        </div>
      </div>

      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button type="button" class="btn btn-tonal btn-sm" onclick={onRefresh}>
          <Icon name="refresh" size={14} /> <span>Reconhecer downloads existentes</span>
        </button>
        {#if status.config.baseDir !== status.recommendedDefaultDir}
          <button type="button" class="btn btn-ghost btn-sm" disabled={busy} onclick={restoreDefaults}>Restaurar pasta padrão</button>
        {/if}
      </div>

      {#if lastMigration}
        <div style="font-size:0.82rem;color:var(--ok, #34d399);padding:8px 12px;border-radius:10px;background:rgba(16,185,129,0.08)">
          {lastMigration.detail}
        </div>
      {/if}
    </div>

    <div class="surface-card" style="padding:20px;display:flex;flex-direction:column;gap:12px">
      <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
        <div>
          <h3 style="margin:0">Cache do aplicativo</h3>
          <div style="font-size:0.82rem;color:var(--text-dim)">
            Limpar o cache libera espaço temporário sem apagar biblioteca, histórico ou downloads.
          </div>
        </div>
        <div style="display:flex;gap:8px">
          <button type="button" class="btn btn-ghost btn-sm" onclick={refreshCacheStats}>Atualizar</button>
          <button type="button" class="btn btn-danger btn-sm" onclick={() => clearCache('all_cache', 'todo o aplicativo')}>Limpar todo o cache</button>
        </div>
      </div>
      {#if cacheStats}
        <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(160px,1fr));gap:10px">
          <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03);display:flex;flex-direction:column;gap:6px">
            <span style="font-size:0.75rem;color:var(--text-dim)">Capas ({cacheStats.coversCount})</span>
            <strong>{fmtBytes(cacheStats.coversBytes)}</strong>
            <button type="button" class="btn btn-ghost btn-sm" onclick={() => clearCache('covers', 'capas')}>Limpar</button>
          </div>
          <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03);display:flex;flex-direction:column;gap:6px">
            <span style="font-size:0.75rem;color:var(--text-dim)">Ícones ({cacheStats.iconsCount})</span>
            <strong>{fmtBytes(cacheStats.iconsBytes)}</strong>
            <button type="button" class="btn btn-ghost btn-sm" onclick={() => clearCache('icons', 'ícones')}>Limpar</button>
          </div>
          <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03);display:flex;flex-direction:column;gap:6px">
            <span style="font-size:0.75rem;color:var(--text-dim)">Páginas ({cacheStats.pagesCount})</span>
            <strong>{fmtBytes(cacheStats.pagesBytes)}</strong>
            <button type="button" class="btn btn-ghost btn-sm" onclick={() => clearCache('pages', 'páginas')}>Limpar</button>
          </div>
          <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03);display:flex;flex-direction:column;gap:6px">
            <span style="font-size:0.75rem;color:var(--text-dim)">Metadados / Catálogos</span>
            <strong>{cacheStats.metadataEntries} entrada(s)</strong>
            <button type="button" class="btn btn-ghost btn-sm" onclick={() => clearCache('metadata', 'metadados')}>Limpar</button>
          </div>
          <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03);display:flex;flex-direction:column;gap:6px">
            <span style="font-size:0.75rem;color:var(--text-dim)">Temporários ({cacheStats.tempCount})</span>
            <strong>{fmtBytes(cacheStats.tempBytes)}</strong>
            <button type="button" class="btn btn-ghost btn-sm" onclick={() => clearCache('temp', 'temporários')}>Limpar</button>
          </div>
        </div>
      {/if}
    </div>

    <div class="surface-card" style="padding:20px;display:flex;flex-direction:column;gap:10px">
      <div style="display:flex;justify-content:space-between;align-items:center">
        <h3 style="margin:0">Downloads reconhecidos ({indexed.length})</h3>
        <button type="button" class="btn btn-ghost btn-sm" onclick={onRefresh}>
          <Icon name="refresh" size={14} /> <span>Atualizar</span>
        </button>
      </div>
      {#if indexed.length === 0}
        <div style="font-size:0.86rem;color:var(--text-dim)">
          Nenhum capítulo, episódio ou filme baixado encontrado ainda.
        </div>
      {:else}
        <div class="chapter-list">
          {#each indexed as item (item.path)}
            <div class="chapter-row">
              <div style="min-width:0;flex:1">
                <div style="font-weight:600;font-size:0.94rem">{item.workTitle} — {item.chapterName}</div>
                <div style="font-size:0.78rem;color:var(--text-dim);overflow:hidden;text-overflow:ellipsis;white-space:nowrap" title={item.path}>
                  {item.mediaType.toUpperCase()} • {item.sourceName} • {fmtBytes(item.sizeBytes)}
                </div>
              </div>
              <div style="display:flex;gap:6px;flex-shrink:0">
                {#if item.mediaType === 'manga' || item.mediaType === 'novel'}
                  <button type="button" class="btn btn-accent btn-sm" onclick={() => onOpenOffline(item)}>Ler offline</button>
                {:else}
                  <button type="button" class="btn btn-accent btn-sm" onclick={() => onOpenOffline(item)}>Reproduzir</button>
                {/if}
                <button type="button" class="btn btn-ghost btn-sm" onclick={() => openItemFolder(item)}>Abrir</button>
              </div>
            </div>
          {/each}
        </div>
      {/if}
    </div>
  </div>

  {#if pendingPath !== null}
    <div class="modal-backdrop" role="dialog" aria-modal="true" aria-label="Confirmar alteração da pasta do Project Nox">
      <div class="modal-card" style="max-width:560px;gap:12px">
        <div class="modal-head">
          <h2>Alterar pasta do Project Nox</h2>
          <button type="button" class="icon-btn" onclick={() => { pendingPath = null; preview = null; }}><Icon name="close" /></button>
        </div>
        <div style="font-size:0.86rem;color:var(--text-muted);word-break:break-all">
          <strong>Nova pasta:</strong> {pendingPath}
        </div>
        {#if preview}
          <div style="font-size:0.82rem;padding:10px 12px;border-radius:10px;background:rgba(139,92,246,0.1);line-height:1.45">
            {preview.filesCount} arquivo(s) encontrados ({fmtBytes(preview.totalBytes)}).
            Espaço disponível no destino: {fmtBytes(preview.availableBytes)}.
            {#if preview.conflictsCount > 0}
              <br />{preview.conflictsCount} conflito(s) de nome serão preservados com segurança.
            {/if}
            {#if !preview.enoughSpace}
              <br /><span style="color:#f87171;font-weight:600">Espaço insuficiente no destino para migração completa.</span>
            {/if}
          </div>
        {/if}
        <div style="display:flex;flex-direction:column;gap:8px">
          <label class="chapter-row" style="cursor:pointer">
            <span style="display:flex;align-items:flex-start;gap:10px">
              <input type="radio" name="migmode" value="migrate_move" bind:group={selectedMode} />
              <span>
                <strong>Migrar downloads existentes com verificação de integridade</strong><br />
                <span style="font-size:0.8rem;color:var(--text-dim)">Copia, verifica SHA-256 de todos os arquivos e só então remove os originais.</span>
              </span>
            </span>
          </label>
          <label class="chapter-row" style="cursor:pointer">
            <span style="display:flex;align-items:flex-start;gap:10px">
              <input type="radio" name="migmode" value="keep_previous" bind:group={selectedMode} />
              <span>
                <strong>Manter arquivos existentes na pasta anterior</strong><br />
                <span style="font-size:0.8rem;color:var(--text-dim)">Não move nem apaga nada do local atual.</span>
              </span>
            </span>
          </label>
          <label class="chapter-row" style="cursor:pointer">
            <span style="display:flex;align-items:flex-start;gap:10px">
              <input type="radio" name="migmode" value="index_existing" bind:group={selectedMode} />
              <span>
                <strong>Usar pasta existente e reconhecer downloads</strong><br />
                <span style="font-size:0.8rem;color:var(--text-dim)">Escaneia e indexa o que já está nessa pasta.</span>
              </span>
            </span>
          </label>
        </div>
        <div style="display:flex;justify-content:flex-end;gap:8px">
          <button type="button" class="btn btn-ghost" disabled={busy} onclick={() => { pendingPath = null; preview = null; }}>Cancelar</button>
          <button type="button" class="btn btn-accent" disabled={busy || !pendingPath.trim() || (selectedMode === 'migrate_move' && preview !== null && !preview.enoughSpace)} onclick={confirmMigration}>
            {busy ? 'Processando...' : 'Confirmar'}
          </button>
        </div>
      </div>
    </div>
  {/if}
{/if}
