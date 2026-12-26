<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type {
    IndexedDownloadDto,
    MigrationMode,
    MigrationResultDto,
    StorageStatusDto,
  } from '../lib/types';
  import Icon from './Icon.svelte';

  interface Props {
    status: StorageStatusDto | null;
    indexed: IndexedDownloadDto[];
    onRefresh: () => Promise<void>;
    onOpenOffline: (item: IndexedDownloadDto) => Promise<void>;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  }

  let { status, indexed, onRefresh, onOpenOffline, onNotify }: Props = $props();

  let busy = $state(false);
  let pendingTarget = $state<'base' | 'downloads' | null>(null);
  let pendingPath = $state('');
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
    refreshCacheStats();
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

  async function pickAndPrompt(kind: 'base' | 'downloads') {
    const current = kind === 'base' ? status?.config.baseDir : status?.effectiveDownloadsDir;
    const chosen = await invoke<string | null>('storage_pick_folder', {
      title:
        kind === 'base'
          ? 'Selecionar pasta principal do Project Nox'
          : 'Selecionar pasta personalizada de downloads',
      initialDir: current || null,
    });
    if (chosen) {
      pendingTarget = kind;
      pendingPath = chosen;
      selectedMode = 'migrate_move';
    }
  }

  function openManualChange(kind: 'base' | 'downloads') {
    pendingTarget = kind;
    pendingPath = (kind === 'base' ? status?.config.baseDir : status?.effectiveDownloadsDir) || '';
    selectedMode = 'migrate_move';
  }

  async function confirmMigration() {
    if (!pendingTarget || !pendingPath.trim()) return;
    busy = true;
    try {
      const res = await invoke<MigrationResultDto>('storage_change_directory', {
        targetKind: pendingTarget,
        newDir: pendingPath.trim(),
        mode: selectedMode,
      });
      lastMigration = res;
      pendingTarget = null;
      await onRefresh();
      onNotify(res.detail, 'ok');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao alterar diretório.', 'err');
    } finally {
      busy = false;
    }
  }

  async function openFolder(which?: string, customPath?: string) {
    try {
      await invoke('storage_open_folder', { which: which || null, customPath: customPath || null });
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao abrir pasta.', 'err');
    }
  }

  async function toggleCbz() {
    if (!status) return;
    try {
      await invoke('storage_set_cbz_mode', { saveAsCbz: !status.config.saveAsCbz });
      await onRefresh();
      onNotify(!status.config.saveAsCbz ? 'Downloads serão salvos em arquivos .CBZ.' : 'Downloads serão salvos em pastas de imagens.');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao salvar formato.', 'err');
    }
  }

  async function restoreDefaults() {
    busy = true;
    try {
      await invoke('storage_restore_defaults');
      await onRefresh();
      onNotify('Diretórios padrão restaurados.');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao restaurar padrões.', 'err');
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
  {@const dlSt = stateLabel(status.downloadsState)}
  <div style="display:flex;flex-direction:column;gap:14px">
    {#if status.pendingJournal}
      <div class="surface-card" style="padding:16px;border-color:#f59e0b;display:flex;justify-content:space-between;align-items:center;gap:12px;flex-wrap:wrap">
        <div>
          <strong style="color:#f59e0b">Migração interrompida detectada</strong>
          <div style="font-size:0.84rem;color:var(--text-muted);margin-top:2px">
            Origem preservada: {status.pendingJournal.fromDir} → {status.pendingJournal.toDir} ({status.pendingJournal.phase})
          </div>
        </div>
        <button class="btn btn-accent btn-sm" disabled={busy} onclick={recoverMigration}>
          <Icon name="refresh" size={14} /> <span>Recuperar com segurança</span>
        </button>
      </div>
    {/if}

    <div class="surface-card" style="padding:20px;display:flex;flex-direction:column;gap:14px">
      <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:12px;flex-wrap:wrap">
        <div>
          <h3 style="margin:0">Pasta principal do Project Nox</h3>
          <div style="font-size:0.86rem;color:var(--text-muted);word-break:break-all;margin-top:4px">{status.config.baseDir}</div>
          <div style="font-size:0.78rem;margin-top:4px;color:{baseSt.cls === 'ok' ? 'var(--ok)' : 'var(--danger, #f87171)'}">● {baseSt.text}</div>
        </div>
        <div style="display:flex;gap:8px;flex-wrap:wrap">
          <button class="btn btn-primary btn-sm" onclick={() => pickAndPrompt('base')}>
            <Icon name="folder" size={14} /> <span>Alterar pasta principal</span>
          </button>
          <button class="btn btn-tonal btn-sm" onclick={() => openManualChange('base')}>Editar caminho</button>
          <button class="btn btn-ghost btn-sm" onclick={() => openFolder('base')}>Abrir</button>
        </div>
      </div>

      <div class="pref-divider"></div>

      <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:12px;flex-wrap:wrap">
        <div>
          <h3 style="margin:0">Pasta de downloads (Mangás)</h3>
          <div style="font-size:0.86rem;color:var(--text-muted);word-break:break-all;margin-top:4px">{status.effectiveDownloadsDir}</div>
          <div style="font-size:0.78rem;margin-top:4px;color:{dlSt.cls === 'ok' ? 'var(--ok)' : 'var(--danger, #f87171)'}">
            ● {dlSt.text} {status.config.downloadsOverrideDir ? '• Pasta personalizada ativa' : '• Integrada à pasta principal'}
          </div>
        </div>
        <div style="display:flex;gap:8px;flex-wrap:wrap">
          <button class="btn btn-primary btn-sm" onclick={() => pickAndPrompt('downloads')}>
            <Icon name="folder" size={14} /> <span>Pasta personalizada</span>
          </button>
          <button class="btn btn-tonal btn-sm" onclick={() => openManualChange('downloads')}>Editar caminho</button>
          <button class="btn btn-ghost btn-sm" onclick={() => openFolder('downloads')}>Abrir</button>
        </div>
      </div>

      <div class="pref-divider"></div>

      <div style="display:flex;align-items:center;justify-content:space-between;gap:12px">
        <div>
          <div style="font-weight:600">Salvar capítulos como arquivos .CBZ</div>
          <div style="font-size:0.82rem;color:var(--text-dim)">Compatível diretamente com leitores externos. Quando desligado, salva imagens numeradas em pastas.</div>
        </div>
        <button aria-label="Salvar em CBZ" class="nox-switch" class:on={status.config.saveAsCbz} onclick={toggleCbz}></button>
      </div>

      <div class="pref-divider"></div>

      <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(140px,1fr));gap:10px">
        <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03)">
          <div style="font-size:0.75rem;color:var(--text-dim)">Espaço livre no disco</div>
          <div style="font-size:1.05rem;font-weight:700;color:var(--accent)">{fmtBytes(status.availableBytes)}</div>
          <div style="font-size:0.72rem;color:var(--text-dim)">de {fmtBytes(status.totalDiskBytes)}</div>
        </div>
        <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03)">
          <div style="font-size:0.75rem;color:var(--text-dim)">Uso total do Nox</div>
          <div style="font-size:1.05rem;font-weight:700">{fmtBytes(status.usage.totalNoxBytes)}</div>
        </div>
        <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03)">
          <div style="font-size:0.75rem;color:var(--text-dim)">Mangás / Animes / Novels</div>
          <div style="font-size:0.88rem;font-weight:600">
            {fmtBytes(status.usage.mangaBytes)} • {fmtBytes(status.usage.animeBytes)} • {fmtBytes(status.usage.novelBytes)}
          </div>
        </div>
        <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03)">
          <div style="font-size:0.75rem;color:var(--text-dim)">Traduções / Backups / Local</div>
          <div style="font-size:0.88rem;font-weight:600">
            {fmtBytes(status.usage.translationsBytes)} • {fmtBytes(status.usage.backupsBytes)} • {fmtBytes(status.usage.localBytes)}
          </div>
        </div>
      </div>

      <div style="font-size:0.78rem;color:var(--text-dim);padding:10px 12px;border-radius:10px;background:rgba(139,92,246,0.08)">
        Credenciais, tokens, banco de dados e sessões permanecem isolados e protegidos fora da pasta de downloads ({status.privateDataRoot}).
      </div>

      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button class="btn btn-tonal btn-sm" onclick={onRefresh}>
          <Icon name="refresh" size={14} /> <span>Reconhecer downloads existentes</span>
        </button>
        <button class="btn btn-ghost btn-sm" onclick={() => openFolder('animes')}>Abrir Animes</button>
        <button class="btn btn-ghost btn-sm" onclick={() => openFolder('novels')}>Abrir Novels</button>
        <button class="btn btn-ghost btn-sm" onclick={() => openFolder('autobackup')}>Abrir Backups</button>
        <button class="btn btn-danger btn-sm" disabled={busy} onclick={restoreDefaults}>Restaurar padrões</button>
      </div>

      {#if lastMigration}
        <div style="font-size:0.82rem;color:var(--ok);padding:8px 12px;border-radius:10px;background:rgba(16,185,129,0.08)">
          {lastMigration.detail}
        </div>
      {/if}
    </div>

    <div class="surface-card" style="padding:20px;display:flex;flex-direction:column;gap:12px">
      <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
        <div>
          <h3 style="margin:0">Cache do aplicativo</h3>
          <div style="font-size:0.82rem;color:var(--text-dim)">
            Limpar o cache libera espaço temporário sem apagar biblioteca, histórico, downloads ou contas conectadas.
          </div>
        </div>
        <div style="display:flex;gap:8px">
          <button class="btn btn-ghost btn-sm" onclick={refreshCacheStats}>Atualizar</button>
          <button class="btn btn-danger btn-sm" onclick={() => clearCache('all_cache', 'todo o aplicativo')}>Limpar todo o cache</button>
        </div>
      </div>
      {#if cacheStats}
        <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(160px,1fr));gap:10px">
          <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03);display:flex;flex-direction:column;gap:6px">
            <span style="font-size:0.75rem;color:var(--text-dim)">Capas ({cacheStats.coversCount})</span>
            <strong>{fmtBytes(cacheStats.coversBytes)}</strong>
            <button class="btn btn-ghost btn-sm" onclick={() => clearCache('covers', 'capas')}>Limpar</button>
          </div>
          <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03);display:flex;flex-direction:column;gap:6px">
            <span style="font-size:0.75rem;color:var(--text-dim)">Ícones ({cacheStats.iconsCount})</span>
            <strong>{fmtBytes(cacheStats.iconsBytes)}</strong>
            <button class="btn btn-ghost btn-sm" onclick={() => clearCache('icons', 'ícones')}>Limpar</button>
          </div>
          <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03);display:flex;flex-direction:column;gap:6px">
            <span style="font-size:0.75rem;color:var(--text-dim)">Páginas ({cacheStats.pagesCount})</span>
            <strong>{fmtBytes(cacheStats.pagesBytes)}</strong>
            <button class="btn btn-ghost btn-sm" onclick={() => clearCache('pages', 'páginas')}>Limpar</button>
          </div>
          <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03);display:flex;flex-direction:column;gap:6px">
            <span style="font-size:0.75rem;color:var(--text-dim)">Metadados / Catálogos</span>
            <strong>{cacheStats.metadataEntries} entrada(s)</strong>
            <button class="btn btn-ghost btn-sm" onclick={() => clearCache('metadata', 'metadados')}>Limpar</button>
          </div>
          <div style="padding:10px 12px;border-radius:12px;background:rgba(255,255,255,0.03);display:flex;flex-direction:column;gap:6px">
            <span style="font-size:0.75rem;color:var(--text-dim)">Temporários ({cacheStats.tempCount})</span>
            <strong>{fmtBytes(cacheStats.tempBytes)}</strong>
            <button class="btn btn-ghost btn-sm" onclick={() => clearCache('temp', 'temporários')}>Limpar</button>
          </div>
        </div>
      {/if}
    </div>

    <div class="surface-card" style="padding:20px;display:flex;flex-direction:column;gap:10px">
      <div style="display:flex;justify-content:space-between;align-items:center">
        <h3 style="margin:0">Downloads reconhecidos ({indexed.length})</h3>
        <button class="btn btn-ghost btn-sm" onclick={onRefresh}>
          <Icon name="refresh" size={14} /> <span>Atualizar</span>
        </button>
      </div>
      {#if indexed.length === 0}
        <div style="font-size:0.86rem;color:var(--text-dim)">
          Nenhum capítulo ou episódio baixado encontrado ainda. Estrutura padrão: downloads/&lt;Fonte&gt;/&lt;Obra&gt;/&lt;Capítulo&gt; (ou .cbz).
        </div>
      {:else}
        <div class="chapter-list">
          {#each indexed as item (item.path)}
            <div class="chapter-row">
              <div style="min-width:0;flex:1">
                <div style="font-weight:600;font-size:0.94rem">{item.workTitle} — {item.chapterName}</div>
                <div style="font-size:0.78rem;color:var(--text-dim);word-break:break-all">
                  {item.mediaType.toUpperCase()} • {item.sourceName} • {item.pageCount} pág(s) • {fmtBytes(item.sizeBytes)} {item.isArchive ? '• Arquivo' : '• Pasta'}
                </div>
              </div>
              <div style="display:flex;gap:6px;flex-shrink:0">
                {#if item.mediaType === 'manga' || item.mediaType === 'novel'}
                  <button class="btn btn-accent btn-sm" onclick={() => onOpenOffline(item)}>Ler offline</button>
                {:else if item.mediaType === 'anime'}
                  <button class="btn btn-accent btn-sm" onclick={() => onOpenOffline(item)}>Reproduzir</button>
                {/if}
                <button class="btn btn-ghost btn-sm" onclick={() => openFolder(undefined, item.isArchive ? item.path.replace(/[/\\][^/\\]+$/, '') : item.path)}>Pasta</button>
              </div>
            </div>
          {/each}
        </div>
      {/if}
    </div>
  </div>

  {#if pendingTarget}
    <div class="modal-backdrop" role="dialog" aria-modal="true">
      <div class="modal-card" style="max-width:560px">
        <div class="modal-head">
          <h2>{pendingTarget === 'base' ? 'Alterar pasta principal' : 'Alterar pasta de downloads'}</h2>
          <button class="icon-btn" onclick={() => (pendingTarget = null)}><Icon name="close" /></button>
        </div>
        <div style="display:flex;gap:8px">
          <input class="nox-input" style="flex:1" bind:value={pendingPath} placeholder="Caminho completo (suporta espaços e acentos)" />
          <button class="btn btn-tonal btn-sm" onclick={() => pickAndPrompt(pendingTarget!)}>Procurar</button>
        </div>
        <div style="display:flex;flex-direction:column;gap:8px">
          <label class="chapter-row" style="cursor:pointer">
            <span style="display:flex;align-items:flex-start;gap:10px">
              <input type="radio" name="migmode" value="migrate_move" bind:group={selectedMode} />
              <span>
                <strong>Migrar downloads existentes com verificação de integridade</strong><br />
                <span style="font-size:0.8rem;color:var(--text-dim)">Copia, verifica integridade de todos os arquivos e só então remove os originais.</span>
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
              <input type="radio" name="migmode" value="new_downloads_only" bind:group={selectedMode} />
              <span>
                <strong>Usar nova pasta apenas para próximos downloads</strong><br />
                <span style="font-size:0.8rem;color:var(--text-dim)">Ativa imediatamente o novo destino para futuros capítulos.</span>
              </span>
            </span>
          </label>
          <label class="chapter-row" style="cursor:pointer">
            <span style="display:flex;align-items:flex-start;gap:10px">
              <input type="radio" name="migmode" value="index_existing" bind:group={selectedMode} />
              <span>
                <strong>Reconhecer e indexar downloads já existentes</strong><br />
                <span style="font-size:0.8rem;color:var(--text-dim)">Escaneia a estrutura do destino e disponibiliza capítulos para leitura offline.</span>
              </span>
            </span>
          </label>
        </div>
        <div style="display:flex;justify-content:flex-end;gap:8px">
          <button class="btn btn-ghost" disabled={busy} onclick={() => (pendingTarget = null)}>Cancelar</button>
          <button class="btn btn-accent" disabled={busy || !pendingPath.trim()} onclick={confirmMigration}>
            {busy ? 'Processando...' : 'Confirmar alteração'}
          </button>
        </div>
      </div>
    </div>
  {/if}
{/if}
