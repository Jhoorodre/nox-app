<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import type { StorageStatusDto } from '../../lib/types';
  import NoxSelect from '../ui/NoxSelect.svelte';

  interface Props {
    storageStatus: StorageStatusDto | null;
    onOpenDataSettings: () => void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  }
  let { storageStatus, onOpenDataSettings, onNotify }: Props = $props();

  let prefs = $state<Record<string, any>>({
    'downloads.saveAsCbz': true,
    'downloads.splitTallImages': false,
    'downloads.onlyOverWifi': true,
    'downloads.removeAfterRead': 'NEVER',
    'downloads.removeAfterMarkedRead': false,
    'downloads.removeEpisodeAfterSeenSlots': -1,
    'downloads.removeEpisodeAfterMarkedAsSeen': false,
    'downloads.removeBookmarkedChapters': false,
    'downloads.autoDownloadNew': false,
    'downloads.newUnreadChaptersOnly': false,
    'downloads.autoDownloadAhead': 0,
    'downloads.parallelWorkers': 2,
    'downloads.parallelSourceLimit': 2,
    'downloads.parallelPageLimit': 4,
    'downloads.saveChapterFolder': true,
    'downloads.folderPerAnime': true,
    'downloads.saveCoverWithDownload': true,
    'downloads.noExtensionsInQueue': true,
    'downloads.autoRemoveCompleted': true,
    'downloads.recoverOnRestart': true,
    'downloads.useExternalDownloader': false,
    'downloads.externalDownloaderSelection': '',
    'downloads.includeCategories': ['Default'],
    'downloads.excludeCategories': [],
    'downloads.removeExcludeCategories': [],
    'downloads.newExcludeCategories': [],
  });
  const EXTERNAL_DOWNLOADER_PRESETS = new Set(['', 'aria2c', 'wget', 'curl', 'motrix', 'fdm']);
  let customExternalDownloader = $state('');
  const externalSelectValue = $derived(
    EXTERNAL_DOWNLOADER_PRESETS.has(String(prefs['downloads.externalDownloaderSelection'] ?? ''))
      ? String(prefs['downloads.externalDownloaderSelection'] ?? '')
      : '__custom__'
  );
  const LEGACY_PRESETS = ['Default', 'Padrão', 'Lendo', 'Planejados', 'Concluídos'];
  let availableCats = $state<string[]>(['Default']);

  async function save(key: string, val: any) {
    prefs = { ...prefs, [key]: val };
    try {
      await invoke('set_app_setting', { key, valueJson: JSON.stringify(val) });
      if (key === 'downloads.saveAsCbz') {
        await invoke('storage_set_cbz_mode', { saveAsCbz: Boolean(val) });
      }
    } catch (e) {
      onNotify(typeof e === 'string' ? e : 'Erro salvando preferência de download.', 'err');
    }
    window.dispatchEvent(new CustomEvent('nox-downloads-pref-changed', { detail: { key, value: val } }));
  }

  function toggleCat(listKey: 'downloads.includeCategories' | 'downloads.excludeCategories' | 'downloads.removeExcludeCategories' | 'downloads.newExcludeCategories', cat: string) {
    const cur: string[] = Array.isArray(prefs[listKey]) ? prefs[listKey] : [];
    const next = cur.includes(cat) ? cur.filter((c) => c !== cat) : [...cur, cat];
    save(listKey, next);
  }

  $effect(() => {
    if (storageStatus?.saveAsCbz !== undefined) {
      prefs = { ...prefs, 'downloads.saveAsCbz': Boolean(storageStatus.saveAsCbz) };
    }
    invoke<Record<string, string>>('get_all_app_settings')
      .then((all) => {
        const next = { ...prefs };
        for (const k of Object.keys(next)) {
          if (all[k] !== undefined) {
            try { next[k] = JSON.parse(all[k]); } catch {}
          }
        }
        prefs = next;
        const extSel = String(next['downloads.externalDownloaderSelection'] ?? '');
        if (!EXTERNAL_DOWNLOADER_PRESETS.has(extSel)) {
          customExternalDownloader = extSel;
        }
        if (all['library.categories']) {
          try {
            const parsed = JSON.parse(all['library.categories']);
            const customized = all['library.categoriesCustomized']
              ? Boolean(JSON.parse(all['library.categoriesCustomized']))
              : false;
            if (Array.isArray(parsed)) {
              if (!customized && parsed.length > 0 && parsed.every((c) => LEGACY_PRESETS.includes(c))) {
                availableCats = ['Default'];
              } else {
                const custom = parsed.filter((c) => typeof c === 'string' && c.trim() && c !== 'Default' && c !== 'Padrão');
                availableCats = ['Default', ...custom];
              }
            }
          } catch {}
        }
      })
      .catch(() => {});
  });
</script>

<div class="set-col">
  <div class="group-label">Pasta e formato</div>
  <div class="more-group-card">
    <div class="pref-row" style="flex-wrap:wrap;gap:10px">
      <div class="pref-copy">
        <span class="pref-title">Diretório de downloads</span>
        <span class="pref-sub" style="word-break:break-all">{storageStatus?.effectiveDownloadsDir || 'Usando pasta padrão do Project Nox'}</span>
      </div>
      <button type="button" class="btn btn-tonal btn-sm" onclick={onOpenDataSettings}>Gerenciar pastas e migração</button>
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Salvar capítulos como arquivo CBZ</span>
        <span class="pref-sub">Compatível com leitores externos e backups locais</span>
      </div>
      <button role="switch" aria-checked={prefs['downloads.saveAsCbz']} type="button" aria-label="Salvar como CBZ" class="nox-switch" class:on={prefs['downloads.saveAsCbz']} onclick={() => save('downloads.saveAsCbz', !prefs['downloads.saveAsCbz'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Salvar capa junto com a obra baixada</span></div>
      <button role="switch" aria-checked={prefs['downloads.saveCoverWithDownload']} type="button" aria-label="Salvar capa" class="nox-switch" class:on={prefs['downloads.saveCoverWithDownload']} onclick={() => save('downloads.saveCoverWithDownload', !prefs['downloads.saveCoverWithDownload'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Organizar capítulos em subpastas por fonte/obra</span></div>
      <button role="switch" aria-checked={prefs['downloads.saveChapterFolder']} type="button" aria-label="Subpastas por obra" class="nox-switch" class:on={prefs['downloads.saveChapterFolder']} onclick={() => save('downloads.saveChapterFolder', !prefs['downloads.saveChapterFolder'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Criar pasta separada por anime</span>
        <span class="pref-sub">Agrupa episódios baixados dentro de animes/&lt;fonte&gt;/&lt;obra&gt;/</span>
      </div>
      <button role="switch" aria-checked={prefs['downloads.folderPerAnime']} type="button" aria-label="Criar pasta por anime" class="nox-switch" class:on={prefs['downloads.folderPerAnime']} onclick={() => save('downloads.folderPerAnime', !prefs['downloads.folderPerAnime'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Dividir imagens muito altas</span>
        <span class="pref-sub">Útil para tiras Webtoon extremamente longas</span>
      </div>
      <button role="switch" aria-checked={prefs['downloads.splitTallImages']} type="button" aria-label="Dividir imagens altas" class="nox-switch" class:on={prefs['downloads.splitTallImages']} onclick={() => save('downloads.splitTallImages', !prefs['downloads.splitTallImages'])}></button>
    </div>
  </div>

  <div class="group-label">Fila de downloads</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Fontes simultâneas ({prefs['downloads.parallelSourceLimit']})</span>
        <span class="pref-sub">Quantas fontes diferentes podem baixar ao mesmo tempo</span>
      </div>
      <input type="range" min="1" max="10" step="1" value={prefs['downloads.parallelSourceLimit']} oninput={(e) => { const v = Number((e.currentTarget as HTMLInputElement).value); save('downloads.parallelSourceLimit', v); save('downloads.parallelWorkers', v); }} />
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Páginas simultâneas por capítulo ({prefs['downloads.parallelPageLimit']})</span>
        <span class="pref-sub">Equilibra velocidade e estabilidade em cada capítulo</span>
      </div>
      <input type="range" min="1" max="15" step="1" value={prefs['downloads.parallelPageLimit']} oninput={(e) => save('downloads.parallelPageLimit', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Restringir downloads em conexões limitadas (Wi-Fi)</span>
        <span class="pref-sub">Pausa automaticamente downloads em conexões medidas/limitadas quando ativado</span>
      </div>
      <button role="switch" aria-checked={prefs['downloads.onlyOverWifi']} type="button" aria-label="Downloads apenas em Wi-Fi" class="nox-switch" class:on={prefs['downloads.onlyOverWifi']} onclick={() => save('downloads.onlyOverWifi', !prefs['downloads.onlyOverWifi'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Separar fila de capítulos de extensões</span>
        <span class="pref-sub">Mantém instalações/atualizações de extensões fora da fila de downloads</span>
      </div>
      <button role="switch" aria-checked={prefs['downloads.noExtensionsInQueue']} type="button" aria-label="Separar fila de extensões" class="nox-switch" class:on={prefs['downloads.noExtensionsInQueue']} onclick={() => save('downloads.noExtensionsInQueue', !prefs['downloads.noExtensionsInQueue'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Remover automaticamente ao concluir</span>
        <span class="pref-sub">Limpa itens finalizados da fila mantendo os arquivos offline</span>
      </div>
      <button role="switch" aria-checked={prefs['downloads.autoRemoveCompleted']} type="button" aria-label="Remover ao concluir" class="nox-switch" class:on={prefs['downloads.autoRemoveCompleted']} onclick={() => save('downloads.autoRemoveCompleted', !prefs['downloads.autoRemoveCompleted'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Recuperar downloads pendentes ao reiniciar</span>
        <span class="pref-sub">Retoma automaticamente itens interrompidos ao abrir o aplicativo</span>
      </div>
      <button role="switch" aria-checked={prefs['downloads.recoverOnRestart']} type="button" aria-label="Recuperar ao reiniciar" class="nox-switch" class:on={prefs['downloads.recoverOnRestart']} onclick={() => save('downloads.recoverOnRestart', !prefs['downloads.recoverOnRestart'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Usar gerenciador de downloads externo</span>
        <span class="pref-sub">Padrão desktop: downloader integrado. Configure o comando preferido para sincronização e integração futura</span>
      </div>
      <button role="switch" aria-checked={prefs['downloads.useExternalDownloader']} type="button" aria-label="Usar downloader externo" class="nox-switch" class:on={prefs['downloads.useExternalDownloader']} onclick={() => save('downloads.useExternalDownloader', !prefs['downloads.useExternalDownloader'])}></button>
    </div>
    {#if prefs['downloads.useExternalDownloader']}
      <div class="pref-row" style="flex-wrap:wrap;gap:10px">
        <div class="pref-copy"><span class="pref-title">Downloader externo selecionado</span></div>
        <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
          <NoxSelect
            value={externalSelectValue}
            options={[
              { value: '', label: 'Nenhum' },
              { value: 'aria2c', label: 'aria2c' },
              { value: 'wget', label: 'wget' },
              { value: 'curl', label: 'curl' },
              { value: 'motrix', label: 'Motrix' },
              { value: 'fdm', label: 'Free Download Manager' },
              { value: '__custom__', label: 'Personalizado...' },
            ]}
            onchange={(v) => {
              const s = String(v);
              if (s === '__custom__') {
                save('downloads.externalDownloaderSelection', customExternalDownloader.trim() || 'custom');
              } else {
                save('downloads.externalDownloaderSelection', s);
              }
            }}
          />
          {#if externalSelectValue === '__custom__'}
            <input
              class="nox-input"
              style="height:34px;max-width:200px"
              placeholder="Comando ou aplicativo..."
              bind:value={customExternalDownloader}
              onblur={() => save('downloads.externalDownloaderSelection', customExternalDownloader.trim())}
            />
          {/if}
        </div>
      </div>
    {/if}
  </div>

  <div class="group-label">Limpeza automática</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Excluir capítulos após a leitura</span></div>
      <NoxSelect
        value={prefs['downloads.removeAfterRead']}
        options={[
          { value: 'NEVER', label: 'Nunca' },
          { value: 'AFTER_1', label: 'Último lido' },
          { value: 'AFTER_2', label: '2º último lido' },
          { value: 'AFTER_3', label: '3º último lido' },
          { value: 'AFTER_4', label: '4º último lido' },
          { value: 'AFTER_5', label: '5º último lido' },
        ]}
        onchange={(v) => save('downloads.removeAfterRead', String(v))}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Excluir quando marcado manualmente como lido</span></div>
      <button role="switch" aria-checked={prefs['downloads.removeAfterMarkedRead']} type="button" aria-label="Excluir ao marcar como lido" class="nox-switch" class:on={prefs['downloads.removeAfterMarkedRead']} onclick={() => save('downloads.removeAfterMarkedRead', !prefs['downloads.removeAfterMarkedRead'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Excluir episódios de anime após assistir</span></div>
      <NoxSelect
        value={Number(prefs['downloads.removeEpisodeAfterSeenSlots'] ?? -1)}
        options={[
          { value: -1, label: 'Desativado' },
          { value: 0, label: 'Último assistido' },
          { value: 1, label: 'Penúltimo assistido' },
          { value: 2, label: '2º anterior' },
          { value: 3, label: '3º anterior' },
          { value: 4, label: '4º anterior' },
          { value: 5, label: '5º anterior' },
        ]}
        onchange={(v) => save('downloads.removeEpisodeAfterSeenSlots', Number(v))}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Excluir quando marcado manualmente como assistido</span></div>
      <button role="switch" aria-checked={prefs['downloads.removeEpisodeAfterMarkedAsSeen']} type="button" aria-label="Excluir episódio ao marcar como assistido" class="nox-switch" class:on={prefs['downloads.removeEpisodeAfterMarkedAsSeen']} onclick={() => save('downloads.removeEpisodeAfterMarkedAsSeen', !prefs['downloads.removeEpisodeAfterMarkedAsSeen'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Permitir excluir capítulos favoritados</span><span class="pref-sub">Por padrão, capítulos marcados como favoritos são preservados</span></div>
      <button role="switch" aria-checked={prefs['downloads.removeBookmarkedChapters']} type="button" aria-label="Excluir capítulos favoritados" class="nox-switch" class:on={prefs['downloads.removeBookmarkedChapters']} onclick={() => save('downloads.removeBookmarkedChapters', !prefs['downloads.removeBookmarkedChapters'])}></button>
    </div>
  </div>

  <div class="group-label">Download automático</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Baixar novos capítulos/episódios automaticamente</span></div>
      <button role="switch" aria-checked={prefs['downloads.autoDownloadNew']} type="button" aria-label="Download automático" class="nox-switch" class:on={prefs['downloads.autoDownloadNew']} onclick={() => save('downloads.autoDownloadNew', !prefs['downloads.autoDownloadNew'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Baixar apenas novos capítulos ainda não lidos</span></div>
      <button role="switch" aria-checked={prefs['downloads.newUnreadChaptersOnly']} type="button" aria-label="Baixar apenas não lidos" class="nox-switch" class:on={prefs['downloads.newUnreadChaptersOnly']} onclick={() => save('downloads.newUnreadChaptersOnly', !prefs['downloads.newUnreadChaptersOnly'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Baixar próximos capítulos ao ler</span></div>
      <NoxSelect
        value={prefs['downloads.autoDownloadAhead']}
        options={[
          { value: 0, label: 'Desativado' },
          { value: 1, label: 'Próximo 1 capítulo' },
          { value: 2, label: 'Próximos 2 capítulos' },
          { value: 3, label: 'Próximos 3 capítulos' },
          { value: 5, label: 'Próximos 5 capítulos' },
          { value: 10, label: 'Próximos 10 capítulos' },
        ]}
        onchange={(v) => save('downloads.autoDownloadAhead', Number(v))}
      />
    </div>
    <div class="pref-row" style="flex-direction:column;align-items:flex-start;gap:8px">
      <div class="pref-copy"><span class="pref-title">Categorias incluídas no download automático</span></div>
      <div style="display:flex;gap:6px;flex-wrap:wrap">
        {#each availableCats as cat}
          <button type="button" class="chip" class:active={(prefs['downloads.includeCategories'] || []).includes(cat)} onclick={() => toggleCat('downloads.includeCategories', cat)}>{cat === 'Default' ? 'Padrão' : cat}</button>
        {/each}
      </div>
    </div>
    <div class="pref-row" style="flex-direction:column;align-items:flex-start;gap:8px">
      <div class="pref-copy"><span class="pref-title">Categorias excluídas da limpeza automática</span></div>
      <div style="display:flex;gap:6px;flex-wrap:wrap">
        {#each availableCats as cat}
          <button type="button" class="chip" class:active={(prefs['downloads.removeExcludeCategories'] || []).includes(cat)} onclick={() => toggleCat('downloads.removeExcludeCategories', cat)}>{cat === 'Default' ? 'Padrão' : cat}</button>
        {/each}
      </div>
    </div>
    <div class="pref-row" style="flex-direction:column;align-items:flex-start;gap:8px">
      <div class="pref-copy"><span class="pref-title">Categorias excluídas do download automático</span></div>
      <div style="display:flex;gap:6px;flex-wrap:wrap">
        {#each availableCats as cat}
          <button type="button" class="chip" class:active={(prefs['downloads.newExcludeCategories'] || []).includes(cat)} onclick={() => toggleCat('downloads.newExcludeCategories', cat)}>{cat === 'Default' ? 'Padrão' : cat}</button>
        {/each}
      </div>
    </div>
  </div>
</div>

<style>
  .set-col { display: flex; flex-direction: column; gap: 14px; }
  .group-label { font-size: 0.82rem; font-weight: 750; letter-spacing: 0.04em; text-transform: uppercase; color: var(--accent-text, var(--accent)); margin-top: 6px; padding-left: 4px; }
</style>
