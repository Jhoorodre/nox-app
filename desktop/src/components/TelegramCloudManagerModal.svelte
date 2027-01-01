<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { listen } from '@tauri-apps/api/event';
  import { onMount } from 'svelte';
  import Icon from './Icon.svelte';

  interface CloudItem {
    id: string;
    mediaType: string;
    workTitle: string;
    itemName: string;
    variant: string;
    fileName: string;
    fileExt: string;
    sizeBytes: number;
    sha256: string;
    chatId: number;
    topicId: number;
    messageId: number;
    remoteFileId: string;
    createdAt: string;
  }

  interface CloudJob {
    id: string;
    direction: string;
    mediaType: string;
    workTitle: string;
    itemName: string;
    variant: string;
    localPath: string;
    status: string;
    progressBytes: number;
    totalBytes: number;
    errorMsg: string;
    updatedAt: string;
  }

  interface AccountLimits {
    method: string;
    isPremium: boolean;
    maxSingleFileBytes: number;
    singleFileOnly: boolean;
  }

  let {
    onClose,
    onNotify,
  }: {
    onClose: () => void;
    onNotify: (msg: string, kind?: 'ok' | 'err' | 'info') => void;
  } = $props();

  let activeTab = $state<'ALL' | 'MANGA' | 'ANIME' | 'NOVEL' | 'STREAMING'>('ALL');
  let items = $state<CloudItem[]>([]);
  let jobs = $state<CloudJob[]>([]);
  let limits = $state<AccountLimits | null>(null);
  let loading = $state(true);

  let uploadMedia = $state<'MANGA' | 'ANIME' | 'NOVEL' | 'STREAMING'>('MANGA');
  let uploadWorkTitle = $state('');
  let uploadItemName = $state('');
  let uploadVariant = $state<'ORIGINAL' | 'TRANSLATED'>('ORIGINAL');
  let uploadPath = $state('');
  let showManualUpload = $state(false);
  let busy = $state(false);

  const filteredItems = $derived(
    activeTab === 'ALL'
      ? items
      : items.filter((it) => it.mediaType.toUpperCase() === activeTab)
  );

  function fmtSize(bytes: number): string {
    if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
    if (bytes >= 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
    if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
    return `${Math.max(1, Math.round(bytes / 1024))} KB`;
  }

  function mediaLabel(mt: string): string {
    const u = mt.toUpperCase();
    if (u === 'ANIME') return 'Anime';
    if (u === 'NOVEL') return 'Light Novel';
    if (u === 'STREAMING') return 'Streaming';
    return 'Mangá';
  }

  async function refresh() {
    loading = true;
    try {
      const [itRes, qRes, limRes] = await Promise.all([
        invoke<CloudItem[]>('telegram_cloud_list_items', { mediaType: null }),
        invoke<CloudJob[]>('telegram_cloud_list_queue'),
        invoke<AccountLimits>('telegram_cloud_account_limits'),
      ]);
      items = Array.isArray(itRes) ? itRes : [];
      jobs = Array.isArray(qRes) ? qRes : [];
      limits = limRes || null;
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro ao consultar Telegram Cloud.', 'err');
    } finally {
      loading = false;
    }
  }

  onMount(() => {
    void refresh();
    let unlisten: (() => void) | null = null;
    listen<CloudJob>('telegram-cloud-progress', (ev) => {
      const p = ev.payload;
      if (!p?.id) return;
      const idx = jobs.findIndex((j) => j.id === p.id);
      if (idx >= 0) {
        jobs = [...jobs.slice(0, idx), p, ...jobs.slice(idx + 1)];
      } else {
        jobs = [p, ...jobs];
      }
      if (p.status === 'DONE') void refresh();
    }).then((fn) => { unlisten = fn; }).catch(() => {});
    return () => { if (unlisten) unlisten(); };
  });

  async function submitManualUpload() {
    if (!uploadWorkTitle.trim() || !uploadItemName.trim() || !uploadPath.trim()) {
      onNotify('Preencha obra, capítulo/episódio e caminho do arquivo.', 'err');
      return;
    }
    busy = true;
    try {
      await invoke('telegram_cloud_enqueue_upload', {
        mediaType: uploadMedia,
        workTitle: uploadWorkTitle.trim(),
        itemName: uploadItemName.trim(),
        variant: uploadMedia === 'ANIME' || uploadMedia === 'STREAMING' ? 'ORIGINAL' : uploadVariant,
        localPath: uploadPath.trim(),
        chatId: null,
        topicId: null,
        deleteLocalAfterVerify: false,
        translationPending: false,
      });
      onNotify('Upload concluído como arquivo único verificado.', 'ok');
      showManualUpload = false;
      uploadPath = '';
      await refresh();
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Falha no upload.', 'err');
    } finally {
      busy = false;
    }
  }

  async function cancelJob(id: string) {
    try {
      await invoke('telegram_cloud_cancel_job', { jobId: id });
      onNotify('Upload cancelado. Arquivo local preservado.', 'info');
      await refresh();
    } catch (e) {
      onNotify(String(e), 'err');
    }
  }

  async function restoreItem(item: CloudItem) {
    busy = true;
    try {
      const dest = await invoke<string>('telegram_cloud_restore_item', { itemId: item.id });
      onNotify(`Restaurado com integridade verificada: ${dest}`, 'ok');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Falha restaurando arquivo.', 'err');
    } finally {
      busy = false;
    }
  }

  async function deleteItem(item: CloudItem) {
    try {
      await invoke('telegram_cloud_delete_item', { itemId: item.id });
      onNotify('Registro removido do índice local.', 'ok');
      await refresh();
    } catch (e) {
      onNotify(String(e), 'err');
    }
  }
</script>

<div class="modal-backdrop" role="dialog" aria-modal="true" aria-label="Gerenciador Telegram Cloud">
  <div class="modal-card tgc-modal">
    <div class="modal-head">
      <div>
        <h2>Telegram Cloud — Mangás, Animes e Light Novels</h2>
        <div class="tgc-sub">
          {#if limits}
            {#if limits.maxSingleFileBytes > 0}
              Modo arquivo único ativo • Limite: {fmtSize(limits.maxSingleFileBytes)} ({limits.method})
            {:else}
              Configure o bot ou sua conta Telegram para habilitar envios
            {/if}
          {/if}
        </div>
      </div>
      <button class="icon-btn" onclick={onClose} aria-label="Fechar"><Icon name="close" /></button>
    </div>

    <div class="tgc-toolbar">
      <div class="tgc-tabs" role="tablist">
        {#each [['ALL','Todos'],['MANGA','Mangás'],['ANIME','Animes'],['NOVEL','Light Novels'],['STREAMING','Streaming']] as [val, label]}
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === val}
            class={['chip', activeTab === val && 'active']}
            onclick={() => (activeTab = val as any)}
          >{label}</button>
        {/each}
      </div>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button type="button" class="btn btn-tonal btn-sm" onclick={() => (showManualUpload = !showManualUpload)}>
          {showManualUpload ? 'Fechar envio' : 'Enviar arquivo'}
        </button>
        <button type="button" class="btn btn-ghost btn-sm" onclick={refresh}>Atualizar</button>
      </div>
    </div>

    {#if showManualUpload}
      <div class="tgc-upload-box">
        <div class="tgc-grid">
          <button type="button" class={['chip', uploadMedia === 'MANGA' && 'active']} onclick={() => (uploadMedia = 'MANGA')}>Mangá</button>
          <button type="button" class={['chip', uploadMedia === 'ANIME' && 'active']} onclick={() => { uploadMedia = 'ANIME'; uploadVariant = 'ORIGINAL'; }}>Anime</button>
          <button type="button" class={['chip', uploadMedia === 'NOVEL' && 'active']} onclick={() => (uploadMedia = 'NOVEL')}>Light Novel</button>
          <button type="button" class={['chip', uploadMedia === 'STREAMING' && 'active']} onclick={() => { uploadMedia = 'STREAMING'; uploadVariant = 'ORIGINAL'; }}>Streaming</button>
        </div>
        <div class="tgc-inputs">
          <input class="nox-input" placeholder="Título da obra (ex.: One Piece)" bind:value={uploadWorkTitle} />
          <input class="nox-input" placeholder={uploadMedia === 'ANIME' || uploadMedia === 'STREAMING' ? 'Episódio (ex.: Episódio 1)' : 'Capítulo (ex.: Cap. 12)'} bind:value={uploadItemName} />
          <input class="nox-input" placeholder="Caminho completo do arquivo local (.cbz, .mp4, .mkv, .epub, .html...)" bind:value={uploadPath} />
        </div>
        {#if uploadMedia !== 'ANIME' && uploadMedia !== 'STREAMING'}
          <div class="tgc-grid">
            <button type="button" class={['chip', uploadVariant === 'ORIGINAL' && 'active']} onclick={() => (uploadVariant = 'ORIGINAL')}>Original</button>
            <button type="button" class={['chip', uploadVariant === 'TRANSLATED' && 'active']} onclick={() => (uploadVariant = 'TRANSLATED')}>Traduzido</button>
          </div>
        {/if}
        <button type="button" class="btn btn-primary btn-sm" disabled={busy} onclick={submitManualUpload}>
          {busy ? 'Enviando...' : 'Enviar arquivo único (sem particionamento)'}
        </button>
      </div>
    {/if}

    {#if jobs.some((j) => j.status === 'UPLOADING' || j.status === 'QUEUED' || j.status === 'FAILED')}
      <div class="tgc-section">
        <div class="tgc-label">Fila e progresso</div>
        {#each jobs.slice(0, 10) as job (job.id)}
          <div class="tgc-row">
            <div style="flex:1;min-width:0">
              <div class="tgc-row-title">[{mediaLabel(job.mediaType)}] {job.workTitle} — {job.itemName}</div>
              <div class="tgc-row-sub">
                {job.status} • {fmtSize(job.progressBytes)} / {fmtSize(job.totalBytes)}
                {#if job.errorMsg} • {job.errorMsg}{/if}
              </div>
              {#if job.totalBytes > 0}
                <div class="tgc-bar"><div class="tgc-bar-fill" style={`width:${Math.min(100, Math.round((job.progressBytes / job.totalBytes) * 100))}%`}></div></div>
              {/if}
            </div>
            {#if job.status === 'UPLOADING' || job.status === 'QUEUED'}
              <button type="button" class="btn btn-ghost btn-sm" onclick={() => cancelJob(job.id)}>Cancelar</button>
            {/if}
          </div>
        {/each}
      </div>
    {/if}

    <div class="tgc-section tgc-scroll">
      <div class="tgc-label">Arquivos na nuvem ({filteredItems.length})</div>
      {#if loading}
        <div class="tgc-empty">Carregando coleção na nuvem...</div>
      {:else if filteredItems.length === 0}
        <div class="tgc-empty">Nenhum arquivo registrado nesta categoria ainda.</div>
      {:else}
        {#each filteredItems as it (it.id)}
          <div class="tgc-row">
            <div style="flex:1;min-width:0">
              <div class="tgc-row-title">
                <span class="tgc-badge">{mediaLabel(it.mediaType)}</span>
                {it.workTitle} — {it.itemName}
                {#if it.variant === 'TRANSLATED'}<span class="tgc-badge tr">Traduzido</span>{/if}
              </div>
              <div class="tgc-row-sub">
                {it.fileName} • {it.fileExt.toUpperCase()} • {fmtSize(it.sizeBytes)} • Arquivo único verificado
              </div>
            </div>
            <div style="display:flex;gap:6px;flex-shrink:0">
              <button type="button" class="btn btn-tonal btn-sm" disabled={busy} onclick={() => restoreItem(it)}>Restaurar</button>
              <button type="button" class="btn btn-ghost btn-sm" onclick={() => deleteItem(it)}>Remover</button>
            </div>
          </div>
        {/each}
      {/if}
    </div>
  </div>
</div>

<style>
  .tgc-modal {
    width: min(860px, 94vw);
    max-height: 86vh;
    display: flex;
    flex-direction: column;
    gap: 12px;
  }
  .tgc-sub { font-size: 0.78rem; color: var(--text-dim); margin-top: 2px; }
  .tgc-toolbar { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; }
  .tgc-tabs { display: flex; gap: 6px; flex-wrap: wrap; }
  .tgc-upload-box {
    display: flex; flex-direction: column; gap: 10px;
    padding: 12px; border-radius: 12px;
    border: 1px solid rgba(var(--primary-rgb, 168, 85, 247), 0.28);
    background: var(--surface-container);
  }
  .tgc-grid { display: flex; gap: 6px; flex-wrap: wrap; }
  .tgc-inputs { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 8px; }
  .tgc-section { display: flex; flex-direction: column; gap: 8px; }
  .tgc-scroll { overflow-y: auto; max-height: 46vh; padding-right: 4px; }
  .tgc-label { font-size: 0.78rem; font-weight: 700; text-transform: uppercase; letter-spacing: 0.04em; color: var(--accent); }
  .tgc-row {
    display: flex; align-items: center; gap: 10px;
    padding: 10px 12px; border-radius: 10px;
    background: rgba(255, 255, 255, 0.03);
    border: 1px solid rgba(255, 255, 255, 0.08);
  }
  .tgc-row-title { font-size: 0.9rem; font-weight: 600; display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
  .tgc-row-sub { font-size: 0.76rem; color: var(--text-dim); margin-top: 2px; word-break: break-word; }
  .tgc-badge {
    font-size: 0.7rem; font-weight: 700; padding: 2px 7px; border-radius: 999px;
    background: rgba(var(--primary-rgb, 147, 51, 234), 0.24); color: #e9d5ff;
  }
  .tgc-badge.tr { background: rgba(var(--accent-rgb, 251, 191, 36), 0.24); color: var(--accent); }
  .tgc-bar { height: 5px; border-radius: 999px; background: rgba(var(--primary-rgb, 168, 85, 247), 0.2); overflow: hidden; margin-top: 5px; }
  .tgc-bar-fill { height: 100%; background: var(--primary); }
  .tgc-empty { font-size: 0.85rem; color: var(--text-dim); padding: 14px; text-align: center; }
</style>
