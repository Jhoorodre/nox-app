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
    'reader.navOverlayNewUser': true,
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
    'reader.autoScrollSpeed': 60,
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
    'reader.customBrightness': false,
    'reader.customBrightnessValue': 0,
    'reader.colorFilter': false,
    'reader.colorFilterValue': 0,
    'reader.colorFilterMode': 0,
    'reader.levelsWhitePoint': 0,
    'reader.levelsMidtoneGamma': 0,
    'reader.levelsBlackPoint': 0,
    'reader.imageSharpening': 0,
    'reader.imageDenoise': 0,
    'reader.imageAdaptiveBinarization': 0,
    'reader.grayscale': false,
    'reader.invertedColors': false,
    'reader.seekbarPos': 'VERTICAL_RIGHT',
    'reader.verticalNavigator': ['rtl', 'ltr', 'vertical_paged', 'webtoon', 'double_page'],
    'reader.verticalNavOnLeft': false,
    'reader.verticalNavHeight': 100,
    'reader.webtoonVerticalNav': true,
    'reader.webtoonVerticalNavOnLeft': false,
    'perf.hardwareBitmapThreshold': 16000,
    'reader.alwaysDecodeLongStripWithSSIV': false,
    'reader.volumeKeys': false,
    'reader.volumeKeysInverted': false,
    'reader.longTap': true,
    'reader.createFolderPerManga': false,
    'reader.mouseWheelStep': 120,
    'reader.showTranslations': true,
  });

  const VERTICAL_NAV_MODES = [
    { value: 'rtl', label: 'DIR → ESQ' },
    { value: 'ltr', label: 'ESQ → DIR' },
    { value: 'vertical_paged', label: 'Vertical' },
    { value: 'webtoon', label: 'Webtoon' },
    { value: 'double_page', label: 'Dupla' },
  ];

  function toggleVerticalNavMode(m: string) {
    const cur = Array.isArray(stateMap['reader.verticalNavigator']) ? stateMap['reader.verticalNavigator'] : [];
    const next = cur.includes(m) ? cur.filter((x: string) => x !== m) : [...cur, m];
    save('reader.verticalNavigator', next);
  }

  function getArgbChannel(shift: number): number {
    return (Number(stateMap['reader.colorFilterValue'] || 0) >>> shift) & 0xff;
  }

  function setArgbChannel(shift: number, ch: number) {
    const cur = Number(stateMap['reader.colorFilterValue'] || 0) >>> 0;
    const clamped = Math.max(0, Math.min(255, Math.round(ch)));
    const mask = (~(0xff << shift)) >>> 0;
    const next = (((cur & mask) | (clamped << shift)) >>> 0) | 0;
    save('reader.colorFilterValue', next);
  }

  const colorSwatchCss = $derived(
    `rgba(${getArgbChannel(16)}, ${getArgbChannel(8)}, ${getArgbChannel(0)}, ${(getArgbChannel(24) / 255).toFixed(2)})`
  );

  const anyEnhancementActive = $derived(
    Number(stateMap['reader.levelsWhitePoint'] || 0) !== 0
    || Number(stateMap['reader.levelsMidtoneGamma'] || 0) !== 0
    || Number(stateMap['reader.levelsBlackPoint'] || 0) !== 0
    || Number(stateMap['reader.imageSharpening'] || 0) !== 0
    || Number(stateMap['reader.imageDenoise'] || 0) !== 0
    || Number(stateMap['reader.imageAdaptiveBinarization'] || 0) !== 0
  );

  function resetEnhancements() {
    save('reader.levelsWhitePoint', 0);
    save('reader.levelsMidtoneGamma', 0);
    save('reader.levelsBlackPoint', 0);
    save('reader.imageSharpening', 0);
    save('reader.imageDenoise', 0);
    save('reader.imageAdaptiveBinarization', 0);
  }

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
          { value: 'vertical_paged', label: 'Vertical paginado' },
          { value: 'webtoon', label: 'Webtoon contínuo' },
          { value: 'double_page', label: 'Página dupla' },
        ]}
        onchange={(v) => save('reader.mode', String(v))}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Auto Webtoon</span><span class="pref-sub">Detecta automaticamente tiras verticais longas</span></div><button type="button" role="switch" aria-checked={stateMap['reader.autoWebtoon']} class="nox-switch" class:on={stateMap['reader.autoWebtoon']} onclick={() => save('reader.autoWebtoon', !stateMap['reader.autoWebtoon'])}></button></div>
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
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mostrar modo de leitura ao abrir</span></div><button type="button" role="switch" aria-checked={stateMap['reader.showReadingMode']} class="nox-switch" class:on={stateMap['reader.showReadingMode']} onclick={() => save('reader.showReadingMode', !stateMap['reader.showReadingMode'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mostrar zonas de clique para novos usuários</span><span class="pref-sub">Exibe guia na primeira abertura quando um modo de zona estiver ativo</span></div><button role="switch" aria-checked={stateMap['reader.navOverlayNewUser']} type="button" aria-label="Mostrar zonas de clique para novos usuários" class="nox-switch" class:on={stateMap['reader.navOverlayNewUser']} onclick={() => save('reader.navOverlayNewUser', !stateMap['reader.navOverlayNewUser'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mostrar zonas de clique ao iniciar</span><span class="pref-sub">Guia não bloqueante exibido rapidamente ao abrir o capítulo</span></div><button role="switch" aria-checked={stateMap['reader.navOverlayOnStart']} type="button" aria-label="Mostrar zonas de clique ao iniciar" class="nox-switch" class:on={stateMap['reader.navOverlayOnStart']} onclick={() => save('reader.navOverlayOnStart', !stateMap['reader.navOverlayOnStart'])}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Sensibilidade para ocultar barras ao rolar</span><span class="pref-sub">Distância de rolagem para esconder automaticamente o HUD</span></div>
      <NoxSelect
        value={stateMap['reader.hideThreshold']}
        options={[
          { value: 'HIGHEST', label: 'Muito alta (5 px)' },
          { value: 'HIGH', label: 'Alta (13 px)' },
          { value: 'LOW', label: 'Baixa (31 px)' },
          { value: 'LOWEST', label: 'Muito baixa (47 px)' },
        ]}
        onchange={(v) => save('reader.hideThreshold', String(v))}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Animar transições de página</span></div><button type="button" role="switch" aria-checked={stateMap['reader.transitions']} class="nox-switch" class:on={stateMap['reader.transitions']} onclick={() => save('reader.transitions', !stateMap['reader.transitions'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir traduções sobrepostas no leitor</span></div><button type="button" role="switch" aria-checked={stateMap['reader.showTranslations']} class="nox-switch" class:on={stateMap['reader.showTranslations']} onclick={() => save('reader.showTranslations', !stateMap['reader.showTranslations'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pré-carregar páginas somente em conexão ilimitada</span></div><button type="button" role="switch" aria-checked={stateMap['reader.loadAheadWifiOnly']} class="nox-switch" class:on={stateMap['reader.loadAheadWifiOnly']} onclick={() => save('reader.loadAheadWifiOnly', !stateMap['reader.loadAheadWifiOnly'])}></button></div>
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
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Tela cheia ao abrir capítulo</span></div><button type="button" role="switch" aria-checked={stateMap['reader.fullscreen']} class="nox-switch" class:on={stateMap['reader.fullscreen']} onclick={() => save('reader.fullscreen', !stateMap['reader.fullscreen'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mostrar número da página e progresso</span></div><button type="button" role="switch" aria-checked={stateMap['reader.showPageNumber']} class="nox-switch" class:on={stateMap['reader.showPageNumber']} onclick={() => save('reader.showPageNumber', !stateMap['reader.showPageNumber'])}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Brilho ({stateMap['reader.brightness']}%)</span></div>
      <input type="range" min="30" max="150" value={stateMap['reader.brightness']} oninput={(e) => save('reader.brightness', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Contraste ({stateMap['reader.contrast']}%)</span></div>
      <input type="range" min="50" max="160" value={stateMap['reader.contrast']} oninput={(e) => save('reader.contrast', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Escala de cinza</span></div><button role="switch" aria-checked={stateMap['reader.grayscale']} type="button" aria-label="Escala de cinza" class="nox-switch" class:on={stateMap['reader.grayscale']} onclick={() => save('reader.grayscale', !stateMap['reader.grayscale'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Inverter cores</span></div><button role="switch" aria-checked={stateMap['reader.invertedColors']} type="button" aria-label="Inverter cores" class="nox-switch" class:on={stateMap['reader.invertedColors']} onclick={() => save('reader.invertedColors', !stateMap['reader.invertedColors'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Brilho personalizado do leitor</span><span class="pref-sub">Valores negativos escurecem com camada preta; positivos realçam</span></div><button role="switch" aria-checked={stateMap['reader.customBrightness']} type="button" aria-label="Brilho personalizado do leitor" class="nox-switch" class:on={stateMap['reader.customBrightness']} onclick={() => save('reader.customBrightness', !stateMap['reader.customBrightness'])}></button></div>
    {#if stateMap['reader.customBrightness']}
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Nível de brilho personalizado ({stateMap['reader.customBrightnessValue']})</span></div>
        <input type="range" min="-75" max="100" value={stateMap['reader.customBrightnessValue']} oninput={(e) => save('reader.customBrightnessValue', Number((e.currentTarget as HTMLInputElement).value))} />
      </div>
    {/if}
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Filtro de cor (tinta sobreposta)</span><span class="pref-sub">Aplica camada ARGB com modo de mesclagem sobre as páginas</span></div><button role="switch" aria-checked={stateMap['reader.colorFilter']} type="button" aria-label="Filtro de cor" class="nox-switch" class:on={stateMap['reader.colorFilter']} onclick={() => save('reader.colorFilter', !stateMap['reader.colorFilter'])}></button></div>
    {#if stateMap['reader.colorFilter']}
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Prévia da cor</span><span class="pref-sub">ARGB: {getArgbChannel(24)}, {getArgbChannel(16)}, {getArgbChannel(8)}, {getArgbChannel(0)}</span></div>
        <span class="color-swatch" style={`background:${colorSwatchCss}`}></span>
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Vermelho (R: {getArgbChannel(16)})</span></div>
        <input type="range" min="0" max="255" value={getArgbChannel(16)} oninput={(e) => setArgbChannel(16, Number((e.currentTarget as HTMLInputElement).value))} />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Verde (G: {getArgbChannel(8)})</span></div>
        <input type="range" min="0" max="255" value={getArgbChannel(8)} oninput={(e) => setArgbChannel(8, Number((e.currentTarget as HTMLInputElement).value))} />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Azul (B: {getArgbChannel(0)})</span></div>
        <input type="range" min="0" max="255" value={getArgbChannel(0)} oninput={(e) => setArgbChannel(0, Number((e.currentTarget as HTMLInputElement).value))} />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Opacidade (A: {getArgbChannel(24)})</span></div>
        <input type="range" min="0" max="255" value={getArgbChannel(24)} oninput={(e) => setArgbChannel(24, Number((e.currentTarget as HTMLInputElement).value))} />
      </div>
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Modo de mesclagem do filtro</span></div>
        <NoxSelect
          value={stateMap['reader.colorFilterMode']}
          options={[
            { value: 0, label: 'Padrão (Sobrepor)' },
            { value: 1, label: 'Multiplicar (Multiply)' },
            { value: 2, label: 'Tela (Screen)' },
            { value: 3, label: 'Overlay' },
            { value: 4, label: 'Clarear (Lighten)' },
            { value: 5, label: 'Escurecer (Darken)' },
          ]}
          onchange={(v) => save('reader.colorFilterMode', Number(v))}
        />
      </div>
    {/if}
  </div>

  <div class="group-label">Níveis e processamento de imagem</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Ponto branco ({stateMap['reader.levelsWhitePoint']}%)</span><span class="pref-sub">Aproxima tons claros do branco puro</span></div>
      <input type="range" min="0" max="100" value={stateMap['reader.levelsWhitePoint']} oninput={(e) => save('reader.levelsWhitePoint', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Gama de meios-tons ({stateMap['reader.levelsMidtoneGamma']})</span><span class="pref-sub">Negativo escurece; positivo clareia meios-tons</span></div>
      <input type="range" min="-100" max="100" value={stateMap['reader.levelsMidtoneGamma']} oninput={(e) => save('reader.levelsMidtoneGamma', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Ponto preto ({stateMap['reader.levelsBlackPoint']}%)</span><span class="pref-sub">Aprofunda tons escuros e traços</span></div>
      <input type="range" min="0" max="100" value={stateMap['reader.levelsBlackPoint']} oninput={(e) => save('reader.levelsBlackPoint', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Nitidez ({stateMap['reader.imageSharpening']})</span><span class="pref-sub">Filtro SVG de convolução para traços e texto</span></div>
      <input type="range" min="0" max="100" value={stateMap['reader.imageSharpening']} oninput={(e) => save('reader.imageSharpening', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Redução de ruído ({stateMap['reader.imageDenoise']})</span><span class="pref-sub">Suavização leve para scans granulados</span></div>
      <input type="range" min="0" max="100" value={stateMap['reader.imageDenoise']} oninput={(e) => save('reader.imageDenoise', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Binarização adaptativa ({stateMap['reader.imageAdaptiveBinarization']})</span><span class="pref-sub">Realça contraste preto/branco em scans P&amp;B</span></div>
      <input type="range" min="0" max="100" value={stateMap['reader.imageAdaptiveBinarization']} oninput={(e) => save('reader.imageAdaptiveBinarization', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    {#if anyEnhancementActive}
      <div class="pref-row">
        <div class="pref-copy"><span class="pref-title">Redefinir níveis e processamento</span></div>
        <button type="button" class="btn btn-tonal btn-sm" onclick={() => { resetEnhancements(); onNotify('Filtros avançados zerados.', 'ok'); }}>Zerar</button>
      </div>
    {/if}
  </div>

  <div class="group-label">Leitura e capítulos</div>
  <div class="more-group-card">
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pular capítulos já lidos</span></div><button type="button" role="switch" aria-checked={stateMap['reader.skipRead']} class="nox-switch" class:on={stateMap['reader.skipRead']} onclick={() => save('reader.skipRead', !stateMap['reader.skipRead'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pular capítulos filtrados</span></div><button type="button" role="switch" aria-checked={stateMap['reader.skipFiltered']} class="nox-switch" class:on={stateMap['reader.skipFiltered']} onclick={() => save('reader.skipFiltered', !stateMap['reader.skipFiltered'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Pular capítulos duplicados</span></div><button type="button" role="switch" aria-checked={stateMap['reader.skipDupe']} class="nox-switch" class:on={stateMap['reader.skipDupe']} onclick={() => save('reader.skipDupe', !stateMap['reader.skipDupe'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Marcar duplicatas como lidas</span></div><button type="button" role="switch" aria-checked={stateMap['reader.markDupeRead']} class="nox-switch" class:on={stateMap['reader.markDupeRead']} onclick={() => save('reader.markDupeRead', !stateMap['reader.markDupeRead'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Sempre mostrar transição de capítulo</span></div><button type="button" role="switch" aria-checked={stateMap['reader.alwaysShowTransition']} class="nox-switch" class:on={stateMap['reader.alwaysShowTransition']} onclick={() => save('reader.alwaysShowTransition', !stateMap['reader.alwaysShowTransition'])}></button></div>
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
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Recortar bordas brancas</span></div><button type="button" role="switch" aria-checked={stateMap['reader.cropBorders']} class="nox-switch" class:on={stateMap['reader.cropBorders']} onclick={() => save('reader.cropBorders', !stateMap['reader.cropBorders'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Zoom automático em paisagem</span></div><button type="button" role="switch" aria-checked={stateMap['reader.landscapeZoom']} class="nox-switch" class:on={stateMap['reader.landscapeZoom']} onclick={() => save('reader.landscapeZoom', !stateMap['reader.landscapeZoom'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Navegar com panorâmica (pan)</span></div><button type="button" role="switch" aria-checked={stateMap['reader.navigatePan']} class="nox-switch" class:on={stateMap['reader.navigatePan']} onclick={() => save('reader.navigatePan', !stateMap['reader.navigatePan'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Dividir páginas duplas</span></div><button type="button" role="switch" aria-checked={stateMap['reader.dualPageSplit']} class="nox-switch" class:on={stateMap['reader.dualPageSplit']} onclick={() => save('reader.dualPageSplit', !stateMap['reader.dualPageSplit'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Inverter ordem da divisão</span></div><button type="button" role="switch" aria-checked={stateMap['reader.dualPageInvert']} class="nox-switch" class:on={stateMap['reader.dualPageInvert']} onclick={() => save('reader.dualPageInvert', !stateMap['reader.dualPageInvert'])}></button></div>
  </div>

  <div class="group-label">Visualizador Webtoon</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Margem lateral ({stateMap['reader.webtoonSidePadding']}%)</span></div>
      <input type="range" min="0" max="25" value={stateMap['reader.webtoonSidePadding']} oninput={(e) => save('reader.webtoonSidePadding', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Zonas de clique (Webtoon)</span><span class="pref-sub">No modo Padrão ou Desativado, clique em área livre alterna o HUD</span></div>
      <NoxSelect
        value={stateMap['reader.webtoonNavMode']}
        options={[
          { value: 'default', label: 'Padrão' },
          { value: 'l_shape', label: 'Formato L' },
          { value: 'kindle', label: 'Kindle' },
          { value: 'edge', label: 'Bordas' },
          { value: 'right_left', label: 'Esquerda e direita' },
          { value: 'disabled', label: 'Desativado' },
        ]}
        onchange={(v) => save('reader.webtoonNavMode', String(v))}
      />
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
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Velocidade de rolagem automática ({stateMap['reader.autoScrollSpeed']} px/s)</span><span class="pref-sub">Ative ou pause no leitor contínuo usando o botão ou tecla A</span></div>
      <input type="range" min="20" max="180" step="10" value={stateMap['reader.autoScrollSpeed']} oninput={(e) => save('reader.autoScrollSpeed', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Recortar bordas (Webtoon)</span></div><button type="button" role="switch" aria-checked={stateMap['reader.cropBordersWebtoon']} class="nox-switch" class:on={stateMap['reader.cropBordersWebtoon']} onclick={() => save('reader.cropBordersWebtoon', !stateMap['reader.cropBordersWebtoon'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Zoom por duplo clique (Webtoon)</span></div><button type="button" role="switch" aria-checked={stateMap['reader.webtoonDoubleTapZoom']} class="nox-switch" class:on={stateMap['reader.webtoonDoubleTapZoom']} onclick={() => save('reader.webtoonDoubleTapZoom', !stateMap['reader.webtoonDoubleTapZoom'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Desativar zoom out</span></div><button type="button" role="switch" aria-checked={stateMap['reader.webtoonDisableZoomOut']} class="nox-switch" class:on={stateMap['reader.webtoonDisableZoomOut']} onclick={() => save('reader.webtoonDisableZoomOut', !stateMap['reader.webtoonDisableZoomOut'])}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Passo da roda do mouse ({stateMap['reader.mouseWheelStep']}px)</span></div>
      <input type="range" min="40" max="360" step="20" value={stateMap['reader.mouseWheelStep']} oninput={(e) => save('reader.mouseWheelStep', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
  </div>

  <div class="group-label">Barra de leitura e teclado</div>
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
    <div class="pref-row" style="flex-wrap:wrap;gap:10px">
      <div class="pref-copy"><span class="pref-title">Navegador vertical nos modos</span><span class="pref-sub">Escolha em quais modos a barra vertical de páginas é exibida</span></div>
      <div style="display:flex;gap:6px;flex-wrap:wrap">
        {#each VERTICAL_NAV_MODES as vn (vn.value)}
          <button
            type="button"
            class="chip"
            class:active={Array.isArray(stateMap['reader.verticalNavigator']) && stateMap['reader.verticalNavigator'].includes(vn.value)}
            onclick={() => toggleVerticalNavMode(vn.value)}
          >{vn.label}</button>
        {/each}
      </div>
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Navegador vertical à esquerda</span></div><button role="switch" aria-checked={stateMap['reader.verticalNavOnLeft']} type="button" aria-label="Navegador vertical à esquerda" class="nox-switch" class:on={stateMap['reader.verticalNavOnLeft']} onclick={() => save('reader.verticalNavOnLeft', !stateMap['reader.verticalNavOnLeft'])}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Altura do navegador vertical ({stateMap['reader.verticalNavHeight']}%)</span></div>
      <input type="range" min="40" max="100" step="5" value={stateMap['reader.verticalNavHeight']} oninput={(e) => save('reader.verticalNavHeight', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Navegador vertical no modo Webtoon</span></div><button role="switch" aria-checked={stateMap['reader.webtoonVerticalNav']} type="button" aria-label="Navegador vertical no modo Webtoon" class="nox-switch" class:on={stateMap['reader.webtoonVerticalNav']} onclick={() => save('reader.webtoonVerticalNav', !stateMap['reader.webtoonVerticalNav'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Webtoon: navegador vertical à esquerda</span></div><button role="switch" aria-checked={stateMap['reader.webtoonVerticalNavOnLeft']} type="button" aria-label="Webtoon navegador à esquerda" class="nox-switch" class:on={stateMap['reader.webtoonVerticalNavOnLeft']} onclick={() => save('reader.webtoonVerticalNavOnLeft', !stateMap['reader.webtoonVerticalNavOnLeft'])}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Decodificação segmentada para tiras longas</span><span class="pref-sub">Evita travamentos em páginas webtoon muito altas</span></div>
      <button role="switch" aria-checked={stateMap['reader.alwaysDecodeLongStripWithSSIV']} type="button" aria-label="Decodificação segmentada para tiras longas" class="nox-switch" class:on={stateMap['reader.alwaysDecodeLongStripWithSSIV']} onclick={() => save('reader.alwaysDecodeLongStripWithSSIV', !stateMap['reader.alwaysDecodeLongStripWithSSIV'])}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Limite de textura acelerada ({stateMap['perf.hardwareBitmapThreshold']} px)</span></div>
      <input type="range" min="4096" max="32768" step="2048" value={stateMap['perf.hardwareBitmapThreshold']} oninput={(e) => save('perf.hardwareBitmapThreshold', Number((e.currentTarget as HTMLInputElement).value))} />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Toque/clique longo para opções</span><span class="pref-sub">Segurar o botão esquerdo por 0,5s em área livre abre as opções do leitor</span></div><button role="switch" aria-checked={stateMap['reader.longTap']} type="button" aria-label="Clique longo para opções" class="nox-switch" class:on={stateMap['reader.longTap']} onclick={() => save('reader.longTap', !stateMap['reader.longTap'])}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Navegar com teclas de página / volume</span><span class="pref-sub">Desktop: mapeado para PageUp / PageDown e teclas de volume quando repassadas pelo SO (setas ←/→ sempre funcionam)</span></div><button role="switch" aria-checked={stateMap['reader.volumeKeys']} type="button" aria-label="Navegar com teclas de página ou volume" class="nox-switch" class:on={stateMap['reader.volumeKeys']} onclick={() => save('reader.volumeKeys', !stateMap['reader.volumeKeys'])}></button></div>
    {#if stateMap['reader.volumeKeys']}
      <div class="pref-row"><div class="pref-copy"><span class="pref-title">Inverter teclas de página / volume</span><span class="pref-sub">Troca a direção de PageUp / PageDown e volume</span></div><button role="switch" aria-checked={stateMap['reader.volumeKeysInverted']} type="button" aria-label="Inverter teclas de página ou volume" class="nox-switch" class:on={stateMap['reader.volumeKeysInverted']} onclick={() => save('reader.volumeKeysInverted', !stateMap['reader.volumeKeysInverted'])}></button></div>
    {/if}
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Criar pasta por obra ao salvar página</span></div><button role="switch" aria-checked={stateMap['reader.createFolderPerManga']} type="button" aria-label="Criar pasta por obra ao salvar página" class="nox-switch" class:on={stateMap['reader.createFolderPerManga']} onclick={() => save('reader.createFolderPerManga', !stateMap['reader.createFolderPerManga'])}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Restaurar padrões do leitor</span></div>
      <button type="button" class="btn btn-tonal btn-sm" onclick={() => {
        save('reader.mode', 'rtl');
        save('reader.theme', 'black');
        save('reader.brightness', 100);
        save('reader.contrast', 100);
        save('reader.customBrightness', false);
        save('reader.customBrightnessValue', 0);
        save('reader.colorFilter', false);
        save('reader.colorFilterValue', 0);
        save('reader.colorFilterMode', 0);
        save('reader.grayscale', false);
        save('reader.invertedColors', false);
        save('reader.autoScrollSpeed', 60);
        save('reader.hideThreshold', 'LOW');
        resetEnhancements();
        onNotify('Padrões do leitor restaurados.', 'ok');
      }}>Restaurar</button>
    </div>
  </div>
</div>

<style>
  .set-col { display: flex; flex-direction: column; gap: 14px; }
  .group-label { font-size: 0.82rem; font-weight: 750; letter-spacing: 0.04em; text-transform: uppercase; color: var(--accent-text, var(--accent)); margin-top: 6px; padding-left: 4px; }
  .color-swatch { width: 32px; height: 24px; border-radius: 6px; border: 1px solid var(--outline-variant); background-image: linear-gradient(45deg, #444 25%, transparent 25%), linear-gradient(-45deg, #444 25%, transparent 25%); }
</style>
