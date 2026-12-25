<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import NoxSelect from './ui/NoxSelect.svelte';
  import type { MediaTab, WorkTrackerDto } from '../lib/types';
  import Icon from './Icon.svelte';

  interface Props {
    workKey: string;
    workTitle: string;
    mediaTab: MediaTab;
    totalUnits: number;
    intervalLabel: string;
    onClose: () => void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  }

  let { workKey, workTitle, mediaTab, totalUnits, intervalLabel, onClose, onNotify }: Props = $props();

  const SERVICES = $derived.by(() => {
    const base = [
      { id: 'mal', name: 'MyAnimeList' },
      { id: 'anilist', name: 'AniList' },
      { id: 'kitsu', name: 'Kitsu' },
      { id: 'shikimori', name: 'Shikimori' },
      { id: 'bangumi', name: 'Bangumi' },
    ];
    if (mediaTab === 'manga') base.push({ id: 'mangaupdates', name: 'MangaUpdates' });
    if (mediaTab === 'novel') base.push({ id: 'ranobedb', name: 'RanobeDB' });
    return base;
  });

  const STATUS_OPTIONS = [
    { value: 'reading', label: 'Lendo / Assistindo' },
    { value: 'plan_to_read', label: 'Planejado' },
    { value: 'completed', label: 'Concluído' },
    { value: 'on_hold', label: 'Em espera' },
    { value: 'dropped', label: 'Abandonado' },
  ];

  let items = $state<WorkTrackerDto[]>([]);
  let selectedService = $state('anilist');
  let remoteTitle = $state('');
  let remoteId = $state('');
  let status = $state('reading');
  let progress = $state(0);
  let score = $state(0);
  let startedAt = $state('');
  let finishedAt = $state('');
  let searchResults = $state<any[]>([]);
  let searching = $state(false);

  async function searchRemote() {
    if (!remoteTitle.trim()) return;
    searching = true;
    try {
      const res = await invoke<any>('tracker_search_media', {
        serviceId: selectedService,
        query: remoteTitle.trim(),
        mediaType: mediaTab,
      });
      searchResults = Array.isArray(res) ? res : [];
      if (searchResults.length === 0) onNotify('Nenhum título encontrado no serviço.');
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro pesquisando no tracker.', 'err');
    } finally {
      searching = false;
    }
  }

  $effect(() => {
    remoteTitle = workTitle;
    loadItems();
  });

  async function loadItems() {
    try {
      items = await invoke<WorkTrackerDto[]>('list_work_trackers', { workKey });
    } catch {}
  }

  async function saveEntry() {
    const dto: WorkTrackerDto = {
      id: `${workKey}::${selectedService}`,
      workKey,
      serviceId: selectedService,
      remoteTitle: remoteTitle.trim() || workTitle,
      remoteId: remoteId.trim(),
      status,
      progress: Number(progress) || 0,
      totalUnits: Number(totalUnits) || 0,
      score: Number(score) || 0,
      startedAt,
      finishedAt,
      updatedAt: '',
    };
    try {
      await invoke('upsert_work_tracker', { item: dto });
      if (dto.remoteId) {
        invoke('tracker_push_progress', {
          serviceId: dto.serviceId,
          remoteId: dto.remoteId,
          mediaType: mediaTab,
          status: dto.status,
          progress: dto.progress,
          score: dto.score > 0 ? dto.score : null,
        }).catch(() => {});
      }
      await loadItems();
      onNotify(`Rastreamento salvo em ${selectedService.toUpperCase()}!`);
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro salvando rastreamento.', 'err');
    }
  }

  async function unlinkEntry(serviceId: string) {
    try {
      await invoke('remove_work_tracker', { workKey, serviceId });
      await loadItems();
      onNotify(`Vínculo com ${serviceId.toUpperCase()} removido.`);
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro removendo vínculo.', 'err');
    }
  }
</script>

<div class="modal-backdrop" role="dialog" aria-modal="true">
  <div class="modal-card" style="max-width:560px;max-height:85vh;overflow-y:auto">
    <div class="modal-head">
      <h2>Rastreamento — {workTitle}</h2>
      <button class="icon-btn" onclick={onClose}><Icon name="close" /></button>
    </div>

    <div style="font-size:0.84rem;color:var(--text-dim)">
      Capítulos/episódios detectados: {totalUnits} • Intervalo de atualização: {intervalLabel}
    </div>

    {#if items.length > 0}
      <div class="chapter-list">
        {#each items as it (it.id)}
          <div class="chapter-row">
            <div style="min-width:0;flex:1">
              <strong>{it.serviceId.toUpperCase()} — {it.remoteTitle}</strong>
              <div style="font-size:0.8rem;color:var(--text-dim)">
                {it.status} • {it.progress}/{it.totalUnits || '?'} • Nota: {it.score}
              </div>
            </div>
            <div style="display:flex;gap:6px">
              <button class="btn btn-tonal btn-sm" onclick={() => {
                selectedService = it.serviceId;
                remoteTitle = it.remoteTitle;
                remoteId = it.remoteId;
                status = it.status;
                progress = it.progress;
                score = it.score;
                startedAt = it.startedAt;
                finishedAt = it.finishedAt;
              }}>Editar</button>
              <button class="btn btn-danger btn-sm" onclick={() => unlinkEntry(it.serviceId)}>Remover</button>
            </div>
          </div>
        {/each}
      </div>
    {/if}

    <div class="surface-card" style="padding:14px;display:flex;flex-direction:column;gap:10px">
      <strong>Vincular / atualizar tracker</strong>
      <div style="display:grid;grid-template-columns:1fr 1fr;gap:8px">
        <NoxSelect
          ariaLabel="Serviço de rastreamento"
          value={selectedService}
          options={SERVICES.map((s) => ({ value: s.id, label: s.name }))}
          onchange={(v) => (selectedService = String(v))}
        />
        <NoxSelect
          ariaLabel="Status"
          value={status}
          options={STATUS_OPTIONS.map((st) => ({ value: st.value, label: st.label }))}
          onchange={(v) => (status = String(v))}
        />
      </div>
      <div style="display:grid;grid-template-columns:2fr 1fr auto;gap:8px">
        <input class="nox-input" placeholder="Título no serviço" bind:value={remoteTitle} onkeydown={(e) => e.key === 'Enter' && searchRemote()} />
        <input class="nox-input" placeholder="ID externo" bind:value={remoteId} />
        <button type="button" class="btn btn-tonal btn-sm" disabled={searching} onclick={searchRemote}>{searching ? '...' : 'Buscar'}</button>
      </div>
      {#if searchResults.length > 0}
        <div style="max-height:160px;overflow-y:auto;display:flex;flex-direction:column;gap:4px">
          {#each searchResults as sr}
            <button type="button" class="chapter-row" style="text-align:start;cursor:pointer;padding:6px 10px" onclick={() => {
              remoteId = String(sr.id || '');
              remoteTitle = sr.title?.romaji || sr.title?.english || sr.title || remoteTitle;
              searchResults = [];
            }}>
              <span style="font-size:13px"><strong>{sr.title?.romaji || sr.title?.english || sr.title}</strong> (#{sr.id})</span>
            </button>
          {/each}
        </div>
      {/if}
      <div style="display:grid;grid-template-columns:1fr 1fr;gap:8px">
        <label style="font-size:0.82rem;color:var(--text-dim)">Progresso
          <input class="nox-input" type="number" min="0" bind:value={progress} style="margin-top:4px;width:100%" />
        </label>
        <label style="font-size:0.82rem;color:var(--text-dim)">Nota (0–10)
          <input class="nox-input" type="number" min="0" max="10" step="0.5" bind:value={score} style="margin-top:4px;width:100%" />
        </label>
      </div>
      <div style="display:grid;grid-template-columns:1fr 1fr;gap:8px">
        <label style="font-size:0.82rem;color:var(--text-dim)">Início
          <input class="nox-input" type="date" bind:value={startedAt} style="margin-top:4px;width:100%" />
        </label>
        <label style="font-size:0.82rem;color:var(--text-dim)">Conclusão
          <input class="nox-input" type="date" bind:value={finishedAt} style="margin-top:4px;width:100%" />
        </label>
      </div>
      <div style="display:flex;justify-content:flex-end;gap:8px">
        <button class="btn btn-ghost btn-sm" onclick={onClose}>Fechar</button>
        <button class="btn btn-accent btn-sm" onclick={saveEntry}>Salvar vínculo</button>
      </div>
    </div>
  </div>
</div>
