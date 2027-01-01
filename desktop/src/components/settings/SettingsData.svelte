<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type { IndexedDownloadDto, LocalItem, StorageStatusDto } from '../../lib/types';
  import { configureSmartCache, fetchSmartCacheStatus, type SmartCacheMode, type SmartCacheStatus } from '../../lib/smartCache';
  import Icon from '../Icon.svelte';
  import StoragePanel from '../StoragePanel.svelte';
  import NoxSelect from '../ui/NoxSelect.svelte';

  interface Props {
    t?: Record<string, string>;
    storageStatus?: StorageStatusDto | null;
    indexedDownloads?: IndexedDownloadDto[];
    onRefreshStorage?: () => void;
    onOpenOffline?: (item: IndexedDownloadDto) => void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  }

  let {
    t = {},
    storageStatus = null,
    indexedDownloads = [],
    onRefreshStorage = () => {},
    onOpenOffline = () => {},
    onNotify,
  }: Props = $props();

  let backupBusy = $state(false);
  let backupPathInput = $state('');
  let lastBackupInfo = $state<any | null>(null);
  let backupIntervalHours = $state<number>(12);
  let lastAutoBackupTimestamp = $state<number>(0);
  let localItems = $state<LocalItem[]>([]);
  let localLoading = $state(false);
  let smartCache = $state<SmartCacheStatus | null>(null);
  let smartCacheBusy = $state(false);
  let trStorage = $state<any | null>(null);

  async function refreshTrStorage() {
    try {
      trStorage = await invoke('get_translation_storage_breakdown');
    } catch {
      trStorage = null;
    }
  }

  async function cleanTrStorage(target: 'temp_orphans' | 'ocr_cache') {
    try {
      const res: any = await invoke('cleanup_translation_storage', { target });
      onNotify(`Limpeza concluída (${Math.round((res?.freedBytes || 0) / 1024)} KB liberados; originais preservados).`, 'ok');
      await refreshTrStorage();
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro limpando armazenamento de traduções.', 'err');
    }
  }

  $effect(() => { void refreshTrStorage(); });

  async function applySmartCache(mode: SmartCacheMode, dataSaver: boolean) {
    smartCacheBusy = true;
    try {
      smartCache = await configureSmartCache(mode, dataSaver);
      window.dispatchEvent(new CustomEvent('nox-smart-cache-changed', { detail: smartCache }));
      onNotify(`Nox Smart Cache: ${smartCache.effectiveTier} (${smartCache.recommendedPrefetchPages} págs pré-carregadas).`, 'ok');
    } finally {
      smartCacheBusy = false;
    }
  }

  async function refreshLocalItems() {
    localLoading = true;
    try {
      const v = await invoke<LocalItem[]>('scan_local_folder', { customPath: null });
      localItems = Array.isArray(v) ? v : [];
    } catch {
      localItems = [];
    } finally {
      localLoading = false;
    }
  }

  function openLocalItem(item: LocalItem) {
    onOpenOffline({
      mediaType: item.kind,
      sourceName: 'Local',
      workTitle: item.title,
      chapterName: item.path.split(/[/\\]/).pop() || item.title,
      path: item.path,
      isArchive: true,
      sizeBytes: item.sizeBytes,
      pageCount: 1,
    });
  }

  const lastAutoBackupLabel = $derived.by(() => {
    if (!Number.isFinite(lastAutoBackupTimestamp) || lastAutoBackupTimestamp <= 0) {
      return 'Nenhum backup automático registrado ainda';
    }
    return new Date(lastAutoBackupTimestamp).toLocaleString();
  });

  async function saveBackupPref(key: string, val: any) {
    try {
      await invoke('set_app_setting', { key, valueJson: JSON.stringify(val) });
      window.dispatchEvent(new CustomEvent('nox-data-pref-changed', { detail: { key, value: val } }));
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro salvando preferência de backup.', 'err');
    }
  }

  $effect(() => {
    invoke<Record<string, string>>('get_all_app_settings')
      .then((all) => {
        if (all['backup.intervalHours'] !== undefined) {
          try {
            const parsed = Number(JSON.parse(all['backup.intervalHours']));
            if (Number.isFinite(parsed) && parsed >= 0) backupIntervalHours = parsed;
          } catch {}
        }
        if (all['backup.lastAutoBackupTimestamp'] !== undefined) {
          try {
            const parsed = Number(JSON.parse(all['backup.lastAutoBackupTimestamp']));
            if (Number.isFinite(parsed) && parsed >= 0) lastAutoBackupTimestamp = parsed;
          } catch {}
        }
      })
      .catch(() => {});
    fetchSmartCacheStatus().then((st) => (smartCache = st));
    refreshLocalItems();
  });

  async function exportBackup() {
    backupBusy = true;
    try {
      lastBackupInfo = await invoke<any>('export_full_backup', { destPath: null });
      backupPathInput = lastBackupInfo.path || '';
      onNotify(
        `Backup exportado (${lastBackupInfo.libraryCount} obras, ${lastBackupInfo.historyCount} histórico).`,
        'ok'
      );
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro exportando backup.', 'err');
    } finally {
      backupBusy = false;
    }
  }

  async function importBackup() {
    if (!backupPathInput.trim()) return;
    backupBusy = true;
    try {
      const res = await invoke<any>('import_full_backup', { path: backupPathInput.trim() });
      lastBackupInfo = res;
      onNotify(
        res?.kind === 'tachibk_validated'
          ? res.message
          : `Backup restaurado (${res.restoredLibrary} obras, ${res.restoredHistory} histórico).`,
        'ok'
      );
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Falha restaurando backup.', 'err');
    } finally {
      backupBusy = false;
    }
  }
</script>

<div class="surface-card settings-section-card">
  <StoragePanel
    status={storageStatus}
    indexed={indexedDownloads}
    onRefresh={() => { onRefreshStorage(); refreshLocalItems(); }}
    onOpenOffline={onOpenOffline}
    onNotify={onNotify}
  />

  <div class="pref-divider"></div>

  <div style="display:flex;flex-direction:column;gap:10px">
    <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
      <div>
        <h3 style="margin:0 0 2px">Arquivos na pasta local ({localItems.length})</h3>
        <p class="setting-sub" style="margin:0">Arquivos CBZ, EPUB, TXT, HTML, MP4 ou MKV colocados em local/, localanime/ ou localnovel/</p>
      </div>
      <button type="button" class="btn btn-tonal btn-sm" disabled={localLoading} onclick={refreshLocalItems}>
        <Icon name="refresh" size={14} /> <span>{localLoading ? 'Verificando...' : 'Atualizar'}</span>
      </button>
    </div>
    {#if localItems.length === 0}
      <div class="setting-sub">Nenhum arquivo encontrado na pasta local ainda.</div>
    {:else}
      <div class="chapter-list">
        {#each localItems as item (item.path)}
          <div class="chapter-row">
            <div style="min-width:0;flex:1">
              <strong>{item.title}</strong>
              <div class="setting-sub">{item.kind.toUpperCase()} • {item.format.toUpperCase()}</div>
            </div>
            {#if item.kind === 'anime'}
              <button type="button" class="btn btn-accent btn-sm" onclick={() => openLocalItem(item)}>
                <Icon name="play" size={14} /> <span>Reproduzir</span>
              </button>
            {:else}
              <button type="button" class="btn btn-accent btn-sm" onclick={() => openLocalItem(item)}>
                <Icon name="book" size={14} /> <span>Ler offline</span>
              </button>
            {/if}
          </div>
        {/each}
      </div>
    {/if}
  </div>

  <div class="pref-divider"></div>

  <div style="display:flex;flex-direction:column;gap:10px">
    <div>
      <h3 style="margin:0 0 4px">{t.backup || 'Backup e restauração'}</h3>
      <p class="setting-sub" style="margin:0">
        Exporte biblioteca, histórico, progresso e configurações (sem tokens/segredos) ou valide backups .tachibk do Project Nox Android.
      </p>
    </div>

    <div class="pref-row" style="padding-left:0;padding-right:0">
      <div class="pref-copy">
        <span class="pref-title">Intervalo de backup automático</span>
        <span class="pref-sub">Preferência salva e sincronizável; o agendamento em segundo plano depende do serviço de backup no desktop</span>
      </div>
      <NoxSelect
        value={backupIntervalHours}
        options={[
          { value: 0, label: 'Desativado' },
          { value: 6, label: 'A cada 6 horas' },
          { value: 12, label: 'A cada 12 horas' },
          { value: 24, label: 'Diariamente (24h)' },
          { value: 48, label: 'A cada 2 dias' },
          { value: 168, label: 'Semanalmente' },
        ]}
        onchange={(v) => {
          const n = Number(v);
          backupIntervalHours = n;
          saveBackupPref('backup.intervalHours', n);
        }}
      />
    </div>

    <div class="pref-row" style="padding-left:0;padding-right:0">
      <div class="pref-copy">
        <span class="pref-title">Último backup automático</span>
        <span class="pref-sub">Somente leitura — atualizado apenas por execuções automáticas</span>
      </div>
      <span class="setting-sub" style="font-variant-numeric:tabular-nums">{lastAutoBackupLabel}</span>
    </div>

    <div style="display:flex;gap:8px;flex-wrap:wrap">
      <button type="button" class="btn btn-primary btn-sm" disabled={backupBusy} onclick={exportBackup}>
        {backupBusy ? 'Exportando...' : 'Exportar backup agora'}
      </button>
    </div>
    <div style="display:flex;gap:8px;flex-wrap:wrap">
      <input
        class="nox-input"
        style="flex:1;min-width:220px"
        placeholder="Caminho de backup (.noxbackup.json ou .tachibk)"
        bind:value={backupPathInput}
      />
      <button
        type="button"
        class="btn btn-tonal btn-sm"
        disabled={backupBusy || !backupPathInput.trim()}
        onclick={importBackup}
      >Importar / Validar</button>
    </div>
    {#if lastBackupInfo}
      <div class="setting-sub" style="word-break:break-all">
        Último backup manual: {lastBackupInfo.path || lastBackupInfo.backupCopy || ''}
        {lastBackupInfo.bytes ? ` • ${(lastBackupInfo.bytes / 1024).toFixed(1)} KB` : ''}
      </div>
    {/if}
  </div>

  <!-- Nox Smart Cache (Adendo 01 §08) -->
  <div class="surface-card" style="padding:16px;margin-top:12px;display:flex;flex-direction:column;gap:10px" data-testid="nox-smart-cache-card">
    <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap">
      <div>
        <strong>Nox Smart Cache (Desempenho Adaptativo)</strong>
        <div class="setting-sub">Ajusta RAM LRU, pré-carregamento e concorrência sem reduzir a qualidade original das imagens.</div>
      </div>
      {#if smartCache}
        <span class="chip active">{smartCache.effectiveTier.toUpperCase()}</span>
      {/if}
    </div>
    {#if smartCache}
      <div class="setting-sub">
        RAM livre: {smartCache.availableRamMb}/{smartCache.totalRamMb} MB • CPU: {smartCache.cpuCores} núcleos •
        Pré-carga: {smartCache.recommendedPrefetchPages} páginas • Concorrência: {smartCache.recommendedConcurrency}
      </div>
      <div style="display:flex;gap:6px;flex-wrap:wrap">
        {#each [
          { id: 'auto', label: 'Automático' },
          { id: 'eco', label: 'Econômico' },
          { id: 'balanced', label: 'Equilibrado' },
          { id: 'performance', label: 'Alto desempenho' },
        ] as m}
          <button
            type="button"
            class="chip"
            disabled={smartCacheBusy}
            class:active={smartCache.mode === m.id}
            onclick={() => applySmartCache(m.id as SmartCacheMode, smartCache!.dataSaver)}
          >{m.label}</button>
        {/each}
      </div>
      <div class="pref-row" style="padding-left:0;padding-right:0">
        <div class="pref-copy">
          <span class="pref-title">Economia de dados</span>
          <span class="pref-sub">Reduz pré-carregamento em segundo plano e downloads simultâneos</span>
        </div>
        <button
          type="button"
          aria-label="Economia de dados"
          data-testid="smart-cache-datasaver-toggle"
          class="nox-switch"
          class:on={smartCache.dataSaver}
          onclick={() => applySmartCache(smartCache!.mode, !smartCache!.dataSaver)}
        ></button>
      </div>
    {/if}
  </div>

  <!-- Translation Storage Overview (Issue #111 §22.8) -->
  <div class="surface-card" style="padding:16px;margin-top:12px;display:flex;flex-direction:column;gap:10px" data-testid="translation-storage-card">
    <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap">
      <div>
        <strong>Armazenamento de traduções e OCR</strong>
        <div class="setting-sub">Detalhamento separado sem apagar capítulos originais.</div>
      </div>
      <button type="button" class="btn btn-tonal btn-sm" onclick={() => void refreshTrStorage()}>Atualizar</button>
    </div>
    {#if trStorage}
      <div class="setting-sub">
        Traduções: {((trStorage.translationsBytes || 0) / (1024 * 1024)).toFixed(2)} MB •
        Cache OCR: {((trStorage.ocrCacheBytes || 0) / (1024 * 1024)).toFixed(2)} MB •
        Modelos locais: {((trStorage.modelsBytes || 0) / (1024 * 1024)).toFixed(2)} MB •
        Temp/órfãos: {trStorage.orphanFilesCount || 0} arq / {trStorage.orphanDirsCount || 0} pastas •
        Incompletas: {trStorage.incompleteCount || 0}
      </div>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button type="button" class="btn btn-tonal btn-sm" onclick={() => void cleanTrStorage('temp_orphans')}>Limpar temp e órfãos</button>
        <button type="button" class="btn btn-tonal btn-sm" onclick={() => void cleanTrStorage('ocr_cache')}>Limpar cache OCR</button>
      </div>
    {/if}
  </div>
</div>
