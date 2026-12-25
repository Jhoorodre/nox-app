<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import NoxSelect from '../ui/NoxSelect.svelte';

  interface Props {
    skipDuplicates: boolean;
    onSkipDuplicatesChange: (v: boolean) => void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  }
  let { skipDuplicates, onSkipDuplicatesChange, onNotify }: Props = $props();

  let prefs = $state<Record<string, any>>({
    'library.defaultCategory': 'Default',
    'library.categorizedDisplay': false,
    'library.categorizedDisplaySettings': false,
    'library.autoUpdateInterval': 0,
    'library.autoUpdateWifiOnly': true,
    'library.autoUpdateMetadata': false,
    'library.showUpdatesCount': true,
    'library.seriesMerging': true,
    'library.autoMergeSameTitle': false,
    'library.mergeSourceIcons': true,
    'library.tasteProfile': true,
    'library.suggestionsFromSources': true,
    'library.singleList': false,
    'library.grouping': 'NONE',
    'library.displayMode': 'compact_grid',
    'library.gridColumns': 0,
    'library.sortMode': 'alpha',
    'library.showUnreadBadge': true,
    'library.showDownloadBadge': true,
    'library.showLocalBadge': true,
    'library.showLanguageBadge': false,
    'library.showCategoryTabs': true,
    'library.showItemCount': true,
    'library.hideMissingChapters': false,
    'library.markDuplicateRead': true,
    'library.swipeStartAction': 'toggle_read',
    'library.swipeEndAction': 'toggle_bookmark',
    'library.categories': ['Default', 'Lendo', 'Planejados', 'Concluídos'],
  });
  let newCat = $state('');

  async function save(k: string, v: any) {
    const prev = prefs[k];
    prefs = { ...prefs, [k]: v };
    try {
      await invoke('set_app_setting', { key: k, valueJson: JSON.stringify(v) });
      if (k === 'library.categorizedDisplaySettings') {
        prefs = { ...prefs, 'library.categorizedDisplay': Boolean(v) };
        await invoke('set_app_setting', { key: 'library.categorizedDisplay', valueJson: JSON.stringify(Boolean(v)) });
      }
      window.dispatchEvent(new CustomEvent('nox-library-pref-changed', { detail: { key: k, value: v } }));
    } catch (e) {
      prefs = { ...prefs, [k]: prev };
      onNotify(typeof e === 'string' ? e : 'Erro ao salvar preferência da biblioteca.', 'err');
    }
  }

  $effect(() => {
    invoke<Record<string, string>>('get_all_app_settings')
      .then((all) => {
        const next = { ...prefs };
        for (const k of Object.keys(next)) {
          if (all[k] !== undefined) {
            try { next[k] = JSON.parse(all[k]); } catch {}
          }
        }
        if (all['library.categorizedDisplaySettings'] === undefined && all['library.categorizedDisplay'] !== undefined) {
          try { next['library.categorizedDisplaySettings'] = Boolean(JSON.parse(all['library.categorizedDisplay'])); } catch {}
        }
        prefs = next;
      })
      .catch(() => {});
  });

  function addCategory() {
    const clean = newCat.trim();
    if (!clean || prefs['library.categories'].includes(clean)) return;
    save('library.categories', [...prefs['library.categories'], clean]);
    newCat = '';
    onNotify(`Categoria "${clean}" criada.`, 'ok');
  }

  function removeCategory(name: string) {
    if (name === 'Default') return;
    save('library.categories', prefs['library.categories'].filter((c: string) => c !== name));
  }
</script>

<div class="set-col">
  <div class="group-label">Categorias</div>
  <div class="more-group-card">
    <div class="pref-row" style="flex-wrap:wrap;gap:10px">
      <div class="pref-copy"><span class="pref-title">Gerenciar categorias ({prefs['library.categories'].length})</span><span class="pref-sub">Organize suas obras por grupo na biblioteca</span></div>
      <div style="display:flex;gap:8px">
        <input class="nox-input" style="height:34px;max-width:190px" placeholder="Nova categoria..." bind:value={newCat} onkeydown={(e) => e.key === 'Enter' && addCategory()} />
        <button class="btn btn-primary btn-sm" onclick={addCategory}>Adicionar</button>
      </div>
    </div>
    <div style="display:flex;flex-wrap:wrap;gap:8px;padding:0 16px 14px">
      {#each prefs['library.categories'] as c}
        <span class="chip" style="display:inline-flex;align-items:center;gap:6px">
          {c}
          {#if c !== 'Default'}
            <button style="all:unset;cursor:pointer;opacity:0.75" aria-label={`Remover ${c}`} onclick={() => removeCategory(c)}>×</button>
          {/if}
        </span>
      {/each}
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Categoria padrão ao adicionar</span></div>
      <NoxSelect
        value={prefs['library.defaultCategory']}
        options={[
          { value: '__ask__', label: 'Sempre perguntar' },
          ...prefs['library.categories'].map((c: string) => ({ value: c, label: c })),
        ]}
        onchange={(v) => save('library.defaultCategory', String(v))}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibição categorizada</span><span class="pref-sub">Mantém ordenação e visualização independentes por categoria</span></div><button type="button" aria-label="Exibição categorizada" class="nox-switch" class:on={prefs['library.categorizedDisplaySettings']} onclick={() => save('library.categorizedDisplaySettings', !prefs['library.categorizedDisplaySettings'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mostrar abas de categorias</span></div><button class="nox-switch" class:on={prefs['library.showCategoryTabs']} onclick={() => save('library.showCategoryTabs', !prefs['library.showCategoryTabs'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mostrar contador de obras</span></div><button class="nox-switch" class:on={prefs['library.showItemCount']} onclick={() => save('library.showItemCount', !prefs['library.showItemCount'])}></button></div>
  </div>

  <div class="group-label">Visualização, grade e indicadores</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Modo de visualização</span></div>
      <NoxSelect
        value={prefs['library.displayMode']}
        options={[
          { value: 'compact_grid', label: 'Grade compacta' },
          { value: 'comfortable_grid', label: 'Grade confortável' },
          { value: 'cover_only', label: 'Somente capas' },
          { value: 'list', label: 'Lista' },
        ]}
        onchange={(v) => save('library.displayMode', String(v))}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Colunas da grade</span><span class="pref-sub">{prefs['library.gridColumns'] === 0 ? 'Automático pelo tamanho da janela' : `${prefs['library.gridColumns']} colunas`}</span></div>
      <input type="range" min="0" max="10" value={prefs['library.gridColumns']} oninput={(e) => save('library.gridColumns', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Ordenação padrão</span></div>
      <NoxSelect
        value={prefs['library.sortMode']}
        options={[
          { value: 'alpha', label: 'Alfabética' },
          { value: 'last_read', label: 'Última leitura' },
          { value: 'last_update', label: 'Última atualização' },
          { value: 'unread', label: 'Não lidos' },
          { value: 'total', label: 'Total de capítulos' },
          { value: 'date_added', label: 'Data de adição' },
        ]}
        onchange={(v) => save('library.sortMode', String(v))}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Indicador de não lidos</span></div><button class="nox-switch" class:on={prefs['library.showUnreadBadge']} onclick={() => save('library.showUnreadBadge', !prefs['library.showUnreadBadge'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Indicador de baixados</span></div><button class="nox-switch" class:on={prefs['library.showDownloadBadge']} onclick={() => save('library.showDownloadBadge', !prefs['library.showDownloadBadge'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Indicador de pasta local</span></div><button class="nox-switch" class:on={prefs['library.showLocalBadge']} onclick={() => save('library.showLocalBadge', !prefs['library.showLocalBadge'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Indicador de idioma</span></div><button class="nox-switch" class:on={prefs['library.showLanguageBadge']} onclick={() => save('library.showLanguageBadge', !prefs['library.showLanguageBadge'])}></button></div>
  </div>

  <div class="group-label">Atualização global automática</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Frequência de atualização</span></div>
      <NoxSelect
        value={prefs['library.autoUpdateInterval']}
        options={[
          { value: 0, label: 'Manual (nunca)' },
          { value: 12, label: 'A cada 12 horas' },
          { value: 24, label: 'Diariamente (24h)' },
          { value: 48, label: 'A cada 2 dias' },
          { value: 72, label: 'A cada 3 dias' },
          { value: 168, label: 'Semanalmente' },
        ]}
        onchange={(v) => save('library.autoUpdateInterval', Number(v))}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pausar atualização automática se estiver offline</span></div><button class="nox-switch" class:on={prefs['library.autoUpdateWifiOnly']} onclick={() => save('library.autoUpdateWifiOnly', !prefs['library.autoUpdateWifiOnly'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Atualizar metadados automaticamente</span></div><button class="nox-switch" class:on={prefs['library.autoUpdateMetadata']} onclick={() => save('library.autoUpdateMetadata', !prefs['library.autoUpdateMetadata'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mostrar contador de atualizações</span><span class="pref-sub">Exibe a contagem de capítulos novos nas atualizações</span></div><button type="button" aria-label="Mostrar contador de atualizações" class="nox-switch" class:on={prefs['library.showUpdatesCount']} onclick={() => save('library.showUpdatesCount', !prefs['library.showUpdatesCount'])}></button></div>
  </div>

  <div class="group-label">Duplicatas, mesclagem e descoberta</div>
  <div class="more-group-card">
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Ignorar obras duplicadas</span><span class="pref-sub">Normaliza títulos por tipo de mídia na biblioteca</span></div><button class="nox-switch" class:on={skipDuplicates} onclick={() => onSkipDuplicatesChange(!skipDuplicates)}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Buscar duplicados na biblioteca</span><span class="pref-sub">Lista obras com título equivalente em fontes diferentes</span></div><button type="button" class="btn btn-tonal btn-sm" onclick={() => window.dispatchEvent(new CustomEvent('nox-open-duplicates'))}>Buscar duplicados</button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Marcar capítulos duplicados como lidos</span></div><button class="nox-switch" class:on={prefs['library.markDuplicateRead']} onclick={() => save('library.markDuplicateRead', !prefs['library.markDuplicateRead'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Ocultar avisos de capítulos ausentes</span></div><button class="nox-switch" class:on={prefs['library.hideMissingChapters']} onclick={() => save('library.hideMissingChapters', !prefs['library.hideMissingChapters'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mesclagem de séries</span><span class="pref-sub">Combina capítulos de múltiplas fontes na mesma obra</span></div><button class="nox-switch" class:on={prefs['library.seriesMerging']} onclick={() => save('library.seriesMerging', !prefs['library.seriesMerging'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mesclar automaticamente títulos idênticos</span></div><button class="nox-switch" class:on={prefs['library.autoMergeSameTitle']} onclick={() => save('library.autoMergeSameTitle', !prefs['library.autoMergeSameTitle'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir ícones das fontes mescladas</span></div><button class="nox-switch" class:on={prefs['library.mergeSourceIcons']} onclick={() => save('library.mergeSourceIcons', !prefs['library.mergeSourceIcons'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Perfil de gosto e recomendações locais</span></div><button class="nox-switch" class:on={prefs['library.tasteProfile']} onclick={() => save('library.tasteProfile', !prefs['library.tasteProfile'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Sugestões vindas das fontes</span></div><button class="nox-switch" class:on={prefs['library.suggestionsFromSources']} onclick={() => save('library.suggestionsFromSources', !prefs['library.suggestionsFromSources'])}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Agrupamento da biblioteca</span></div>
      <NoxSelect
        value={prefs['library.grouping']}
        options={[
          { value: 'NONE', label: 'Nenhum' },
          { value: 'SOURCE', label: 'Por fonte' },
          { value: 'AUTHOR', label: 'Por autor' },
          { value: 'STATUS', label: 'Por status' },
          { value: 'TAG', label: 'Por gênero' },
        ]}
        onchange={(v) => save('library.grouping', String(v))}
      />
    </div>
  </div>
</div>

<style>
  .set-col { display: flex; flex-direction: column; gap: 14px; }
  .group-label { font-size: 0.82rem; font-weight: 750; letter-spacing: 0.04em; text-transform: uppercase; color: var(--accent); margin-top: 6px; padding-left: 4px; }
</style>
