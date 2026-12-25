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
    'downloads.removeAfterRead': 'NEVER',
    'downloads.removeAfterMarkedRead': false,
    'downloads.autoDownloadNew': false,
    'downloads.autoDownloadAhead': 0,
    'downloads.parallelWorkers': 2,
    'downloads.saveChapterFolder': true,
    'downloads.saveCoverWithDownload': true,
    'downloads.noExtensionsInQueue': true,
    'downloads.autoRemoveCompleted': true,
    'downloads.recoverOnRestart': true,
    'downloads.includeCategories': ['Default'],
    'downloads.excludeCategories': [],
  });
  let availableCats = $state<string[]>(['Default', 'Lendo', 'Planejados', 'Concluídos']);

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

  function toggleCat(listKey: 'downloads.includeCategories' | 'downloads.excludeCategories', cat: string) {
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
        if (all['library.categories']) {
          try {
            const parsed = JSON.parse(all['library.categories']);
            if (Array.isArray(parsed) && parsed.length > 0) availableCats = parsed;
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
      <button type="button" aria-label="Salvar como CBZ" class="nox-switch" class:on={prefs['downloads.saveAsCbz']} onclick={() => save('downloads.saveAsCbz', !prefs['downloads.saveAsCbz'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Salvar capa junto com a obra baixada</span></div>
      <button type="button" aria-label="Salvar capa" class="nox-switch" class:on={prefs['downloads.saveCoverWithDownload']} onclick={() => save('downloads.saveCoverWithDownload', !prefs['downloads.saveCoverWithDownload'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Organizar capítulos em subpastas por fonte/obra</span></div>
      <button type="button" aria-label="Subpastas por obra" class="nox-switch" class:on={prefs['downloads.saveChapterFolder']} onclick={() => save('downloads.saveChapterFolder', !prefs['downloads.saveChapterFolder'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Dividir imagens muito altas</span>
        <span class="pref-sub">Útil para tiras Webtoon extremamente longas</span>
      </div>
      <button type="button" aria-label="Dividir imagens altas" class="nox-switch" class:on={prefs['downloads.splitTallImages']} onclick={() => save('downloads.splitTallImages', !prefs['downloads.splitTallImages'])}></button>
    </div>
  </div>

  <div class="group-label">Fila de downloads</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Downloads simultâneos ({prefs['downloads.parallelWorkers']})</span>
        <span class="pref-sub">Equilibra velocidade e respeito aos servidores das fontes</span>
      </div>
      <input type="range" min="1" max="5" step="1" value={prefs['downloads.parallelWorkers']} oninput={(e) => save('downloads.parallelWorkers', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Separar fila de capítulos de extensões</span>
        <span class="pref-sub">Mantém instalações/atualizações de extensões fora da fila de downloads</span>
      </div>
      <button type="button" aria-label="Separar fila de extensões" class="nox-switch" class:on={prefs['downloads.noExtensionsInQueue']} onclick={() => save('downloads.noExtensionsInQueue', !prefs['downloads.noExtensionsInQueue'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Remover automaticamente ao concluir</span>
        <span class="pref-sub">Limpa itens finalizados da fila mantendo os arquivos offline</span>
      </div>
      <button type="button" aria-label="Remover ao concluir" class="nox-switch" class:on={prefs['downloads.autoRemoveCompleted']} onclick={() => save('downloads.autoRemoveCompleted', !prefs['downloads.autoRemoveCompleted'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Recuperar downloads pendentes ao reiniciar</span>
        <span class="pref-sub">Retoma automaticamente itens interrompidos ao abrir o aplicativo</span>
      </div>
      <button type="button" aria-label="Recuperar ao reiniciar" class="nox-switch" class:on={prefs['downloads.recoverOnRestart']} onclick={() => save('downloads.recoverOnRestart', !prefs['downloads.recoverOnRestart'])}></button>
    </div>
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
          { value: 'AFTER_5', label: '5º último lido' },
        ]}
        onchange={(v) => save('downloads.removeAfterRead', String(v))}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Excluir quando marcado manualmente como lido</span></div>
      <button type="button" aria-label="Excluir ao marcar como lido" class="nox-switch" class:on={prefs['downloads.removeAfterMarkedRead']} onclick={() => save('downloads.removeAfterMarkedRead', !prefs['downloads.removeAfterMarkedRead'])}></button>
    </div>
  </div>

  <div class="group-label">Download automático</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Baixar novos capítulos/episódios automaticamente</span></div>
      <button type="button" aria-label="Download automático" class="nox-switch" class:on={prefs['downloads.autoDownloadNew']} onclick={() => save('downloads.autoDownloadNew', !prefs['downloads.autoDownloadNew'])}></button>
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
        ]}
        onchange={(v) => save('downloads.autoDownloadAhead', Number(v))}
      />
    </div>
    <div class="pref-row" style="flex-direction:column;align-items:flex-start;gap:8px">
      <div class="pref-copy"><span class="pref-title">Categorias incluídas no download automático</span></div>
      <div style="display:flex;gap:6px;flex-wrap:wrap">
        {#each availableCats as cat}
          <button type="button" class="chip" class:active={(prefs['downloads.includeCategories'] || []).includes(cat)} onclick={() => toggleCat('downloads.includeCategories', cat)}>{cat}</button>
        {/each}
      </div>
    </div>
    <div class="pref-row" style="flex-direction:column;align-items:flex-start;gap:8px">
      <div class="pref-copy"><span class="pref-title">Categorias excluídas</span></div>
      <div style="display:flex;gap:6px;flex-wrap:wrap">
        {#each availableCats as cat}
          <button type="button" class="chip" class:active={(prefs['downloads.excludeCategories'] || []).includes(cat)} onclick={() => toggleCat('downloads.excludeCategories', cat)}>{cat}</button>
        {/each}
      </div>
    </div>
  </div>
</div>

<style>
  .set-col { display: flex; flex-direction: column; gap: 14px; }
  .group-label { font-size: 0.82rem; font-weight: 750; letter-spacing: 0.04em; text-transform: uppercase; color: var(--accent); margin-top: 6px; padding-left: 4px; }
</style>
