<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import NoxSelect from '../ui/NoxSelect.svelte';

  interface Props {
    onNotify: (msg: string, kind?: 'ok' | 'err' | 'info') => void;
  }
  let { onNotify }: Props = $props();

  let stateMap = $state<Record<string, any>>({
    'reader.mode': 'rtl',
    'reader.autoWebtoon': true,
    'reader.doubleTapAnimSpeed': 500,
    'reader.showReadingMode': true,
    'reader.navOverlayOnStart': false,
    'reader.transitions': true,
    'reader.loadAheadWifiOnly': true,
    'reader.orientation': 'free',
    'reader.theme': 'black',
    'reader.fullscreen': true,
    'reader.keepScreenOn': false,
    'reader.showPageNumber': true,
    'reader.einkFlash': false,
    'reader.einkDuration': 100,
    'reader.einkInterval': 1,
    'reader.einkMode': 'BLACK',
    'reader.skipRead': false,
    'reader.skipFiltered': true,
    'reader.skipDupe': true,
    'reader.markDupeRead': true,
    'reader.alwaysShowTransition': true,
    'reader.pagerNavMode': 'default',
    'reader.pagerTapInvert': 'NONE',
    'reader.imageScaleType': 'fit_screen',
    'reader.zoomStart': 'auto',
    'reader.cropBorders': false,
    'reader.landscapeZoom': true,
    'reader.navigatePan': true,
    'reader.dualPageSplit': false,
    'reader.dualPageInvert': false,
    'reader.dualPageRotate': false,
    'reader.dualPageRotateInvert': false,
    'reader.webtoonNavMode': 'default',
    'reader.webtoonTapInvert': 'NONE',
    'reader.webtoonSidePadding': 0,
    'reader.hideThreshold': 'LOW',
    'reader.cropBordersWebtoon': false,
    'reader.dualPageSplitWebtoon': false,
    'reader.dualPageInvertWebtoon': false,
    'reader.dualPageRotateWebtoon': false,
    'reader.dualPageRotateInvertWebtoon': false,
    'reader.webtoonDoubleTapZoom': true,
    'reader.webtoonDisableZoomOut': false,
    'reader.brightness': 100,
    'reader.contrast': 100,
    'reader.grayscale': false,
    'reader.invertedColors': false,
    'reader.seekbarPos': 'VERTICAL_RIGHT',
    'reader.verticalNavOnLeft': false,
    'reader.verticalNavHeight': 100,
    'reader.volumeKeys': false,
    'reader.volumeKeysInverted': false,
    'reader.longTap': true,
    'reader.createFolderPerManga': false,
    'reader.mouseWheelStep': 120,
    'reader.showTranslations': true,
  });

  async function save(k: string, v: any) {
    stateMap = { ...stateMap, [k]: v };
    try {
      await invoke('set_app_setting', { key: k, valueJson: JSON.stringify(v) });
    } catch {}
    window.dispatchEvent(new CustomEvent('nox-reader-pref-changed', { detail: { key: k, value: v } }));
  }

  $effect(() => {
    invoke<Record<string, string>>('get_all_app_settings')
      .then((all) => {
        const next = { ...stateMap };
        for (const k of Object.keys(next)) {
          if (all[k] !== undefined) {
            try { next[k] = JSON.parse(all[k]); } catch {}
          }
        }
        stateMap = next;
      })
      .catch(() => {});
  });

  const zonePreviewLabel = $derived(
    stateMap['reader.pagerTapInvert'] === 'HORIZONTAL' ? 'Invertido horizontalmente'
    : stateMap['reader.pagerTapInvert'] === 'VERTICAL' ? 'Invertido verticalmente'
    : stateMap['reader.pagerTapInvert'] === 'BOTH' ? 'Invertido nos dois eixos'
    : 'Esquerda: anterior • Centro: menu • Direita: próxima'
  );
</script>

<div class="set-col">
  <div class="group-label">Geral</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Modo de leitura padrão</span></div>
      <NoxSelect
        value={stateMap['reader.mode']}
        options={[
          { value: 'rtl', label: 'Paginado (Direita → Esquerda)' },
          { value: 'ltr', label: 'Paginado (Esquerda → Direita)' },
          { value: 'vertical', label: 'Vertical paginado' },
          { value: 'webtoon', label: 'Webtoon contínuo' },
          { value: 'continuous_vertical', label: 'Vertical contínuo' },
          { value: 'double', label: 'Página dupla' },
        ]}
        onchange={(v) => save('reader.mode', String(v))}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Auto Webtoon</span><span class="pref-sub">Detecta automaticamente tiras verticais longas</span></div><button class="nox-switch" class:on={stateMap['reader.autoWebtoon']} onclick={() => save('reader.autoWebtoon', !stateMap['reader.autoWebtoon'])}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Velocidade da animação de zoom (duplo clique)</span></div>
      <NoxSelect
        value={stateMap['reader.doubleTapAnimSpeed']}
        options={[
          { value: 1, label: 'Nenhuma' },
          { value: 250, label: 'Rápida' },
          { value: 500, label: 'Normal' },
        ]}
        onchange={(v) => save('reader.doubleTapAnimSpeed', Number(v))}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mostrar modo de leitura ao abrir</span></div><button class="nox-switch" class:on={stateMap['reader.showReadingMode']} onclick={() => save('reader.showReadingMode', !stateMap['reader.showReadingMode'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mostrar zonas de clique ao iniciar</span></div><button class="nox-switch" class:on={stateMap['reader.navOverlayOnStart']} onclick={() => save('reader.navOverlayOnStart', !stateMap['reader.navOverlayOnStart'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Animar transições de página</span></div><button class="nox-switch" class:on={stateMap['reader.transitions']} onclick={() => save('reader.transitions', !stateMap['reader.transitions'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir traduções sobrepostas no leitor</span></div><button class="nox-switch" class:on={stateMap['reader.showTranslations']} onclick={() => save('reader.showTranslations', !stateMap['reader.showTranslations'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pré-carregar páginas somente em conexão ilimitada</span></div><button class="nox-switch" class:on={stateMap['reader.loadAheadWifiOnly']} onclick={() => save('reader.loadAheadWifiOnly', !stateMap['reader.loadAheadWifiOnly'])}></button></div>
  </div>

  <div class="group-label">Exibição e imagem</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Cor de fundo do leitor</span></div>
      <NoxSelect
        value={stateMap['reader.theme']}
        options={[
          { value: 'black', label: 'Preto AMOLED' },
          { value: 'gray', label: 'Cinza escuro' },
          { value: 'white', label: 'Branco' },
          { value: 'auto', label: 'Automático' },
        ]}
        onchange={(v) => save('reader.theme', String(v))}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Tela cheia ao abrir capítulo</span></div><button class="nox-switch" class:on={stateMap['reader.fullscreen']} onclick={() => save('reader.fullscreen', !stateMap['reader.fullscreen'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mostrar número da página e progresso</span></div><button class="nox-switch" class:on={stateMap['reader.showPageNumber']} onclick={() => save('reader.showPageNumber', !stateMap['reader.showPageNumber'])}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Brilho ({stateMap['reader.brightness']}%)</span></div>
      <input type="range" min="30" max="150" value={stateMap['reader.brightness']} oninput={(e) => save('reader.brightness', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Contraste ({stateMap['reader.contrast']}%)</span></div>
      <input type="range" min="50" max="160" value={stateMap['reader.contrast']} oninput={(e) => save('reader.contrast', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Escala de cinza</span></div><button class="nox-switch" class:on={stateMap['reader.grayscale']} onclick={() => save('reader.grayscale', !stateMap['reader.grayscale'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Inverter cores</span></div><button class="nox-switch" class:on={stateMap['reader.invertedColors']} onclick={() => save('reader.invertedColors', !stateMap['reader.invertedColors'])}></button></div>
  </div>

  <div class="group-label">Leitura e capítulos</div>
  <div class="more-group-card">
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pular capítulos já lidos</span></div><button class="nox-switch" class:on={stateMap['reader.skipRead']} onclick={() => save('reader.skipRead', !stateMap['reader.skipRead'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pular capítulos filtrados</span></div><button class="nox-switch" class:on={stateMap['reader.skipFiltered']} onclick={() => save('reader.skipFiltered', !stateMap['reader.skipFiltered'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pular capítulos duplicados</span></div><button class="nox-switch" class:on={stateMap['reader.skipDupe']} onclick={() => save('reader.skipDupe', !stateMap['reader.skipDupe'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Marcar duplicatas como lidas</span></div><button class="nox-switch" class:on={stateMap['reader.markDupeRead']} onclick={() => save('reader.markDupeRead', !stateMap['reader.markDupeRead'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Sempre mostrar transição de capítulo</span></div><button class="nox-switch" class:on={stateMap['reader.alwaysShowTransition']} onclick={() => save('reader.alwaysShowTransition', !stateMap['reader.alwaysShowTransition'])}></button></div>
  </div>

  <div class="group-label">Visualizador paginado</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Zonas de clique</span><span class="pref-sub">{zonePreviewLabel}</span></div>
      <NoxSelect
        value={stateMap['reader.pagerNavMode']}
        options={[
          { value: 'default', label: 'Padrão' },
          { value: 'l_shape', label: 'Formato L' },
          { value: 'kindle', label: 'Kindle' },
          { value: 'edge', label: 'Bordas' },
          { value: 'right_left', label: 'Esquerda e direita' },
          { value: 'disabled', label: 'Desativado' },
        ]}
        onchange={(v) => save('reader.pagerNavMode', String(v))}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Inverter zonas de clique</span></div>
      <NoxSelect
        value={stateMap['reader.pagerTapInvert']}
        options={[
          { value: 'NONE', label: 'Não inverter' },
          { value: 'HORIZONTAL', label: 'Horizontal' },
          { value: 'VERTICAL', label: 'Vertical' },
          { value: 'BOTH', label: 'Ambos' },
        ]}
        onchange={(v) => save('reader.pagerTapInvert', String(v))}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Escala / Ajuste da imagem</span></div>
      <NoxSelect
        value={stateMap['reader.imageScaleType']}
        options={[
          { value: 'fit_screen', label: 'Ajustar à tela' },
          { value: 'fit_width', label: 'Ajustar à largura' },
          { value: 'fit_height', label: 'Ajustar à altura' },
          { value: 'original', label: 'Tamanho original' },
          { value: 'stretch', label: 'Esticar' },
          { value: 'smart_fit', label: 'Ajuste inteligente' },
        ]}
        onchange={(v) => save('reader.imageScaleType', String(v))}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Posição inicial do zoom</span></div>
      <NoxSelect
        value={stateMap['reader.zoomStart']}
        options={[
          { value: 'auto', label: 'Automático' },
          { value: 'left', label: 'Esquerda' },
          { value: 'right', label: 'Direita' },
          { value: 'center', label: 'Centro' },
        ]}
        onchange={(v) => save('reader.zoomStart', String(v))}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Recortar bordas brancas</span></div><button class="nox-switch" class:on={stateMap['reader.cropBorders']} onclick={() => save('reader.cropBorders', !stateMap['reader.cropBorders'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Zoom automático em paisagem</span></div><button class="nox-switch" class:on={stateMap['reader.landscapeZoom']} onclick={() => save('reader.landscapeZoom', !stateMap['reader.landscapeZoom'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Navegar com panorâmica (pan)</span></div><button class="nox-switch" class:on={stateMap['reader.navigatePan']} onclick={() => save('reader.navigatePan', !stateMap['reader.navigatePan'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Dividir páginas duplas</span></div><button class="nox-switch" class:on={stateMap['reader.dualPageSplit']} onclick={() => save('reader.dualPageSplit', !stateMap['reader.dualPageSplit'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Inverter ordem da divisão</span></div><button class="nox-switch" class:on={stateMap['reader.dualPageInvert']} onclick={() => save('reader.dualPageInvert', !stateMap['reader.dualPageInvert'])}></button></div>
  </div>

  <div class="group-label">Visualizador Webtoon</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Margem lateral ({stateMap['reader.webtoonSidePadding']}%)</span></div>
      <input type="range" min="0" max="25" value={stateMap['reader.webtoonSidePadding']} oninput={(e) => save('reader.webtoonSidePadding', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Inverter zonas Webtoon</span></div>
      <NoxSelect
        value={stateMap['reader.webtoonTapInvert']}
        options={[
          { value: 'NONE', label: 'Não inverter' },
          { value: 'HORIZONTAL', label: 'Horizontal' },
          { value: 'VERTICAL', label: 'Vertical' },
          { value: 'BOTH', label: 'Ambos' },
        ]}
        onchange={(v) => save('reader.webtoonTapInvert', String(v))}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Recortar bordas (Webtoon)</span></div><button class="nox-switch" class:on={stateMap['reader.cropBordersWebtoon']} onclick={() => save('reader.cropBordersWebtoon', !stateMap['reader.cropBordersWebtoon'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Zoom por duplo clique (Webtoon)</span></div><button class="nox-switch" class:on={stateMap['reader.webtoonDoubleTapZoom']} onclick={() => save('reader.webtoonDoubleTapZoom', !stateMap['reader.webtoonDoubleTapZoom'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Desativar zoom out</span></div><button class="nox-switch" class:on={stateMap['reader.webtoonDisableZoomOut']} onclick={() => save('reader.webtoonDisableZoomOut', !stateMap['reader.webtoonDisableZoomOut'])}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Passo da roda do mouse ({stateMap['reader.mouseWheelStep']}px)</span></div>
      <input type="range" min="40" max="360" step="20" value={stateMap['reader.mouseWheelStep']} oninput={(e) => save('reader.mouseWheelStep', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
  </div>

  <div class="group-label">Barra de leitura, teclado e E-Ink</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Posição da barra de navegação de páginas</span></div>
      <NoxSelect
        value={stateMap['reader.seekbarPos']}
        options={[
          { value: 'VERTICAL_RIGHT', label: 'Vertical à direita' },
          { value: 'HORIZONTAL_BOTTOM', label: 'Horizontal inferior' },
        ]}
        onchange={(v) => save('reader.seekbarPos', String(v))}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Navegador vertical à esquerda</span></div><button class="nox-switch" class:on={stateMap['reader.verticalNavOnLeft']} onclick={() => save('reader.verticalNavOnLeft', !stateMap['reader.verticalNavOnLeft'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Piscar tela (modo E-Ink)</span></div><button class="nox-switch" class:on={stateMap['reader.einkFlash']} onclick={() => save('reader.einkFlash', !stateMap['reader.einkFlash'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Criar pasta por obra ao salvar página</span></div><button class="nox-switch" class:on={stateMap['reader.createFolderPerManga']} onclick={() => save('reader.createFolderPerManga', !stateMap['reader.createFolderPerManga'])}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Restaurar padrões do leitor</span></div>
      <button class="btn btn-tonal btn-sm" onclick={() => { save('reader.mode', 'rtl'); save('reader.theme', 'black'); save('reader.brightness', 100); save('reader.contrast', 100); save('reader.grayscale', false); save('reader.invertedColors', false); onNotify('Padrões do leitor restaurados.', 'ok'); }}>Restaurar</button>
    </div>
  </div>
</div>

<style>
  .set-col { display: flex; flex-direction: column; gap: 14px; }
  .group-label { font-size: 0.82rem; font-weight: 750; letter-spacing: 0.04em; text-transform: uppercase; color: var(--accent); margin-top: 6px; padding-left: 4px; }
</style>
