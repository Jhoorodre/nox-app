<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { LOCALE_LIST } from '../../lib/i18n';
  import type { LayoutStyle, LocaleCode, NavPosition, ThemeMode, UiScaleMode } from '../../lib/types';
  import Icon from '../Icon.svelte';
  import AmbientOverlay from '../AmbientOverlay.svelte';
  import NoxSelect from '../ui/NoxSelect.svelte';

  interface Props {
    theme: ThemeMode;
    onThemeChange: (v: ThemeMode) => void;
    layout: LayoutStyle;
    onLayoutChange: (v: LayoutStyle) => void;
    navPosition: NavPosition;
    onNavPositionChange: (v: NavPosition) => void;
    navAutoHide: boolean;
    onNavAutoHideChange: (v: boolean) => void;
    uiScaleMode: UiScaleMode;
    effectiveUiScale: number;
    onUiScaleChange: (v: UiScaleMode) => void;
    locale: LocaleCode;
    onLocaleChange: (v: LocaleCode) => void;
    moveHistoryToMore: boolean;
    onMoveHistoryChange: (v: boolean) => void;
    hideFeedTab: boolean;
    onHideFeedChange: (v: boolean) => void;
    showSavedSearches: boolean;
    onShowSavedSearchesChange: (v: boolean) => void;
    hideNovels: boolean;
    onHideNovelsChange: (v: boolean) => void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  }

  let {
    theme,
    onThemeChange,
    layout,
    onLayoutChange,
    navPosition,
    onNavPositionChange,
    navAutoHide,
    onNavAutoHideChange,
    uiScaleMode,
    effectiveUiScale,
    onUiScaleChange,
    locale,
    onLocaleChange,
    moveHistoryToMore,
    onMoveHistoryChange,
    hideFeedTab,
    onHideFeedChange,
    showSavedSearches,
    onShowSavedSearchesChange,
    hideNovels,
    onHideNovelsChange,
    onNotify,
  }: Props = $props();

  let appTheme = $state('NOX_OBSIDIAN_PURPLE');
  let customAccent = $state('');
  let hexDraft = $state('#fbbf24');
  let bgStyle = $state('NOX_COSMIC');
  let bgAnimEnabled = $state(true);
  let customBgPath = $state('');
  let customBgGifPath = $state('');
  let customBgPngPath = $state('');
  let customBgPreview = $state('');
  let perfProfile = $state('AUTO');
  let bgAnimMode = $state('REDUCED');
  let reducedImageCache = $state(false);
  let lowConcurrencyMode = $state(false);
  let lastUsedLibraryMedia = $state('Manga');
  let lastUsedBrowseMedia = $state('Manga');
  let coverBasedTheme = $state(false);
  let tabletUiMode = $state('AUTOMATIC');
  let displayProfile = $state('default');
  let dateFormat = $state('');
  let timeFormat = $state('FOLLOW_LANGUAGE');
  let relativeTime = $state(true);
  let renderDescImages = $state(true);
  let panoramaCover = $state(false);
  let groupUpdates = $state(true);
  let pureAmoled = $state(true);
  let glassEnabled = $state(false);
  let profileEffects = $state(true);
  let ambientEffect = $state(0);
  let ambientIntensity = $state(2);

  const AMBIENT_EFFECTS = [
    { id: 0, name: 'Desativado' },
    { id: 1, name: 'Neve' },
    { id: 2, name: 'Sakura' },
    { id: 3, name: 'Aurora' },
    { id: 4, name: 'Vagalumes' },
    { id: 5, name: 'Chuva' },
    { id: 6, name: 'Estrelas cadentes' },
    { id: 7, name: 'Brasas' },
    { id: 8, name: 'Fogos' },
  ];

  const LAYOUT_CARDS: Array<{ id: LayoutStyle; name: string; desc: string; cols: number; dock: string }> = [
    { id: 'Nox', name: 'Nox', desc: 'Identidade Obsidian com barra flutuante e destaque editorial', cols: 3, dock: 'pill' },
    { id: 'Yōkai', name: 'Yōkai', desc: 'Compacto e direto, histórico integrado', cols: 3, dock: 'flat' },
    { id: 'Tadami', name: 'Tadami', desc: 'Clássico multi-mídia com capa lateral na obra', cols: 2, dock: 'pill' },
    { id: 'Komikku', name: 'Komikku', desc: 'Cabeçalho editorial e badges visuais ampliados', cols: 4, dock: 'flat' },
    { id: 'Mihon', name: 'Mihon', desc: 'Minimalista fiel ao Material 3 original', cols: 3, dock: 'm3' },
  ];

  const THEME_PALETTES = [
    { id: 'NOX_OBSIDIAN_PURPLE', name: 'Obsidian Purple', bg: '#000000', card: '#1e0f34', pri: '#9333ea', acc: '#fbbf24' },
    { id: 'DEFAULT', name: 'Padrão', bg: '#101418', card: '#1d242c', pri: '#60a5fa', acc: '#93c5fd' },
    { id: 'CATPPUCCIN', name: 'Catppuccin', bg: '#1e1e2e', card: '#313244', pri: '#cba6f7', acc: '#f5c2e7' },
    { id: 'MIDNIGHT_DUSK', name: 'Midnight Dusk', bg: '#16151d', card: '#282436', pri: '#f02475', acc: '#ff89b0' },
    { id: 'NORD', name: 'Nord', bg: '#2e3440', card: '#3b4252', pri: '#88c0d0', acc: '#ebcb8b' },
    { id: 'TOKYONIGHT', name: 'Tokyo Night', bg: '#1a1b26', card: '#24283b', pri: '#7aa2f7', acc: '#bb9af7' },
    { id: 'DRACULA', name: 'Dracula', bg: '#282a36', card: '#383a59', pri: '#bd93f9', acc: '#ff79c6' },
    { id: 'GREEN_APPLE', name: 'Green Apple', bg: '#0f1410', card: '#1c261d', pri: '#4ade80', acc: '#facc15' },
    { id: 'LAVENDER', name: 'Lavanda', bg: '#14111d', card: '#251e35', pri: '#a78bfa', acc: '#f9a8d4' },
    { id: 'EVENT_HORIZON', name: 'Horizonte de Eventos', bg: '#050208', card: '#1a0a24', pri: '#a855f7', acc: '#fb923c' },
    { id: 'VOID_RED', name: 'Void Red', bg: '#0a0406', card: '#1f0c11', pri: '#f43f5e', acc: '#fbbf24' },
    { id: 'GRUVBOX_DARK', name: 'Gruvbox', bg: '#282828', card: '#3c3836', pri: '#fe8019', acc: '#fabd2f' },
    { id: 'ROSE_PINE', name: 'Rosé Pine', bg: '#191724', card: '#26233a', pri: '#ebbcba', acc: '#f6c177' },
    { id: 'KANAGAWA', name: 'Kanagawa', bg: '#1f1f28', card: '#2a2a37', pri: '#7e9cd8', acc: '#e6c384' },
    { id: 'EVERFOREST', name: 'Everforest', bg: '#272e33', card: '#343f44', pri: '#a7c080', acc: '#dbbc7f' },
    { id: 'MATRIX', name: 'Matrix', bg: '#040a05', card: '#0d2111', pri: '#22c55e', acc: '#86efac' },
    { id: 'ONYX_GOLD', name: 'Onyx Gold', bg: '#000000', card: '#18181b', pri: '#f59e0b', acc: '#fde68a' },
    { id: 'SAKURA_NOIR', name: 'Sakura Noir', bg: '#0d070b', card: '#23131d', pri: '#f472b6', acc: '#fbcfe8' },
    { id: 'SOLARIZED_DARK', name: 'Solarized', bg: '#002b36', card: '#073642', pri: '#2aa198', acc: '#b58900' },
    { id: 'MONOCHROME', name: 'Monocromático', bg: '#000000', card: '#1f1f1f', pri: '#f8fafc', acc: '#94a3b8' },
  ];

  const ACCENT_PRESETS = ['#9D4EDD', '#CBA6F7', '#FF79C6', '#89B4FA', '#5FE9FF', '#A6E3A1', '#40A02B', '#FE8019', '#F59E0B', '#F38BA8'];

  const BG_ANIMATED = [
    { id: 'NOX_COSMIC', name: 'Nox Cósmico', grad: 'radial-gradient(circle at 20% 25%, #3b0764, #000 72%)' },
    { id: 'AMOLED_STARS', name: 'Estrelas AMOLED', grad: 'radial-gradient(circle at 70% 20%, #1e1b4b, #000 75%)' },
    { id: 'AURORA_AMBIENT', name: 'Aurora', grad: 'linear-gradient(135deg, #064e3b, #3b0764, #000)' },
    { id: 'PETAL_STORM', name: 'Tempestade de Pétalas', grad: 'linear-gradient(135deg, #4a044e, #1f0a1a, #000)' },
    { id: 'NEON_ORBIT', name: 'Órbita Neon', grad: 'linear-gradient(135deg, #0c4a6e, #4c1d95, #000)' },
    { id: 'EVENT_HORIZON', name: 'Horizonte de Eventos', grad: 'radial-gradient(circle at 50% 50%, #7e22ce, #1e0a3c 45%, #000)' },
    { id: 'VOID_WEEPING_RED', name: 'Void Red', grad: 'radial-gradient(circle at 50% 35%, #7f1d1d, #090304 75%)' },
    { id: 'INK_WATER', name: 'Tinta e Água', grad: 'linear-gradient(135deg, #1e293b, #020617)' },
  ];

  const BG_STATIC = [
    { id: 'NONE', name: 'Nenhum (Preto puro)', grad: '#000000' },
    { id: 'PNG_LATTICE_CITADEL', name: 'Cidadela em Grade', grad: 'linear-gradient(160deg,#1e1b4b,#312e81,#000)' },
    { id: 'PNG_OBSIDIAN_NEBULA', name: 'Nebulosa Obsidiana', grad: 'linear-gradient(160deg,#3b0764,#1e0f34,#000)' },
    { id: 'PNG_GOLD_ECLIPSE', name: 'Eclipse Dourado', grad: 'radial-gradient(circle at 60% 30%,#b45309,#18100a,#000)' },
    { id: 'PNG_AMETHYST_HORIZON', name: 'Horizonte Ametista', grad: 'linear-gradient(180deg,#581c87,#0f071c)' },
    { id: 'PNG_MIDNIGHT_PRISM', name: 'Prisma da Meia-Noite', grad: 'linear-gradient(135deg,#0f172a,#4c1d95,#000)' },
  ];

  async function save(key: string, value: any) {
    try {
      await invoke('set_app_setting', { key, valueJson: JSON.stringify(value) });
    } catch {}
    window.dispatchEvent(new CustomEvent('nox-appearance-pref-changed', { detail: { key, value } }));
  }

  function applyPerfDomAttrs() {
    if (typeof document !== 'undefined') {
      document.documentElement.dataset.noxPerfProfile = perfProfile;
      document.documentElement.dataset.noxBgAnimMode = bgAnimMode;
    }
  }

  function setPerfProfile(p: string) {
    perfProfile = p;
    save('perf.profile', p);
    window.dispatchEvent(new CustomEvent('nox-perf-changed', { detail: { key: 'perf.profile', value: p } }));
    if (p === 'MAX_PERFORMANCE') {
      bgAnimMode = 'DISABLED';
      reducedImageCache = true;
      lowConcurrencyMode = true;
    } else if (p === 'BALANCED') {
      bgAnimMode = 'REDUCED';
      reducedImageCache = false;
      lowConcurrencyMode = false;
    } else if (p === 'VISUAL_QUALITY') {
      bgAnimMode = 'FULL';
      reducedImageCache = false;
      lowConcurrencyMode = false;
    }
    if (p !== 'AUTO' && p !== 'CUSTOM') {
      bgAnimEnabled = bgAnimMode !== 'DISABLED';
      save('perf.bgAnimMode', bgAnimMode);
      save('perf.reducedImageCache', reducedImageCache);
      save('perf.lowConcurrency', lowConcurrencyMode);
      save('ui.backgroundAnimationsEnabled', bgAnimEnabled);
      window.dispatchEvent(new CustomEvent('nox-perf-changed', { detail: { key: 'perf.bgAnimMode', value: bgAnimMode } }));
      window.dispatchEvent(new CustomEvent('nox-perf-changed', { detail: { key: 'perf.reducedImageCache', value: reducedImageCache } }));
      window.dispatchEvent(new CustomEvent('nox-perf-changed', { detail: { key: 'perf.lowConcurrency', value: lowConcurrencyMode } }));
      window.dispatchEvent(new CustomEvent('nox-bg-changed', { detail: { bgStyle, animated: bgStyle === 'CUSTOM_GIF' ? true : bgAnimEnabled } }));
    }
    applyPerfDomAttrs();
  }

  function setBgAnimMode(m: string) {
    bgAnimMode = m;
    perfProfile = 'CUSTOM';
    bgAnimEnabled = m !== 'DISABLED';
    save('perf.profile', 'CUSTOM');
    save('perf.bgAnimMode', m);
    save('ui.backgroundAnimationsEnabled', bgAnimEnabled);
    window.dispatchEvent(new CustomEvent('nox-perf-changed', { detail: { key: 'perf.profile', value: 'CUSTOM' } }));
    window.dispatchEvent(new CustomEvent('nox-perf-changed', { detail: { key: 'perf.bgAnimMode', value: m } }));
    window.dispatchEvent(new CustomEvent('nox-bg-changed', { detail: { bgStyle, animated: bgStyle === 'CUSTOM_GIF' ? true : bgAnimEnabled } }));
    applyPerfDomAttrs();
  }

  function togglePerfFlag(key: 'perf.reducedImageCache' | 'perf.lowConcurrency', next: boolean) {
    if (key === 'perf.reducedImageCache') reducedImageCache = next;
    else lowConcurrencyMode = next;
    perfProfile = 'CUSTOM';
    save('perf.profile', 'CUSTOM');
    save(key, next);
    window.dispatchEvent(new CustomEvent('nox-perf-changed', { detail: { key: 'perf.profile', value: 'CUSTOM' } }));
    window.dispatchEvent(new CustomEvent('nox-perf-changed', { detail: { key, value: next } }));
    applyPerfDomAttrs();
  }

  async function loadPref(key: string, apply: (v: any) => void) {
    try {
      const raw = await invoke<string | null>('get_app_setting', { key });
      if (raw !== null && raw !== undefined) apply(JSON.parse(raw));
    } catch {}
  }

  $effect(() => {
    loadPref('ui.appTheme', (v) => { appTheme = v; applyThemeVars(v); });
    loadPref('ui.customAccentHex', (v) => { customAccent = v || ''; if (v) hexDraft = v; });
    loadPref('ui.backgroundStyle', (v) => { bgStyle = v; });
    loadPref('ui.backgroundAnimationsEnabled', (v) => { bgAnimEnabled = Boolean(v); });
    loadPref('ui.customBgGifPath', (v) => { customBgGifPath = String(v || ''); });
    loadPref('ui.customBgPngPath', (v) => { customBgPngPath = String(v || ''); });
    loadPref('ui.customBgPath', async (v) => {
      customBgPath = v || '';
      if (customBgPath) {
        customBgPreview = await invoke<string>('load_local_image_data_url', { path: customBgPath }).catch(() => '');
      }
    });
    loadPref('perf.profile', (v) => { perfProfile = String(v || 'AUTO'); applyPerfDomAttrs(); });
    loadPref('perf.bgAnimMode', (v) => { bgAnimMode = String(v || 'REDUCED'); applyPerfDomAttrs(); });
    loadPref('perf.reducedImageCache', (v) => { reducedImageCache = Boolean(v); });
    loadPref('perf.lowConcurrency', (v) => { lowConcurrencyMode = Boolean(v); });
    loadPref('ui.lastUsedLibraryMedia', (v) => { lastUsedLibraryMedia = String(v || 'Manga'); });
    loadPref('ui.lastUsedBrowseMedia', (v) => { lastUsedBrowseMedia = String(v || 'Manga'); });
    loadPref('ui.coverBasedTheme', (v) => { coverBasedTheme = Boolean(v); });
    loadPref('ui.tabletUiMode', (v) => { tabletUiMode = v; });
    loadPref('ui.displayProfile', (v) => {
      displayProfile = String(v || 'default');
      if (typeof document !== 'undefined') document.documentElement.dataset.displayProfile = displayProfile;
    });
    loadPref('ui.dateFormat', (v) => { dateFormat = v; });
    loadPref('ui.timeFormat', (v) => { timeFormat = v; });
    loadPref('ui.relativeTime', (v) => { relativeTime = Boolean(v); });
    loadPref('ui.renderDescImages', (v) => { renderDescImages = Boolean(v); });
    loadPref('ui.panoramaCover', (v) => { panoramaCover = Boolean(v); });
    loadPref('ui.groupUpdates', (v) => { groupUpdates = Boolean(v); });
    loadPref('ui.pureAmoled', (v) => { pureAmoled = Boolean(v); });
    loadPref('ui.glassEnabled', (v) => { glassEnabled = Boolean(v); });
    loadPref('ui.profileEffects', (v) => { profileEffects = Boolean(v); });
    loadPref('ui.ambientEffect', (v) => { ambientEffect = Math.max(0, Math.min(8, Math.round(Number(v) || 0))); });
    loadPref('ui.ambientIntensity', (v) => { ambientIntensity = Math.max(1, Math.min(3, Math.round(Number(v) || 2))); });
  });

  function applyThemeVars(id: string) {
    const p = THEME_PALETTES.find((t) => t.id === id) || THEME_PALETTES[0];
    if (typeof document !== 'undefined') {
      document.documentElement.style.setProperty('--primary', p.pri);
      if (!customAccent) {
        document.documentElement.style.setProperty('--accent', p.acc);
      }
      if (theme === 'amoled' || pureAmoled) {
        document.documentElement.style.setProperty('--bg', '#000000');
      }
    }
  }

  function selectPalette(id: string) {
    appTheme = id;
    save('ui.appTheme', id);
    applyThemeVars(id);
    onNotify(`Tema ${THEME_PALETTES.find((t) => t.id === id)?.name || id} aplicado.`, 'ok');
  }

  function selectAccent(hex: string) {
    customAccent = hex;
    hexDraft = hex || '#fbbf24';
    save('ui.customAccentHex', hex);
    if (typeof document !== 'undefined') {
      if (hex) document.documentElement.style.setProperty('--accent', hex);
      else applyThemeVars(appTheme);
    }
  }

  function selectBg(id: string) {
    bgStyle = id;
    save('ui.backgroundStyle', id);
    if (id === 'AURORA_AMBIENT') invoke('showcase_record_event', { eventId: 'aurora_heart' }).catch(() => {});
    if (id === 'PNG_LATTICE_CITADEL') invoke('showcase_record_event', { eventId: 'lattice_resonance' }).catch(() => {});
    if (id === 'VOID_WEEPING_RED') invoke('showcase_record_event', { eventId: 'void_broadcast_unlocked' }).catch(() => {});
    window.dispatchEvent(new CustomEvent('nox-bg-changed', { detail: { bgStyle: id, animated: bgAnimEnabled, customDataUrl: customBgPreview } }));
  }

  async function pickCustomBg() {
    try {
      const res = await invoke<any>('pick_image_as_data_url', { kind: 'background' });
      if (!res) return;
      customBgPath = res.path;
      customBgPreview = res.dataUrl;
      if (res.isGif) {
        // Issue 6.13: keep GIF animation active smoothly on its compositor layer during scroll
        customBgGifPath = res.path;
        bgStyle = 'CUSTOM_GIF';
        bgAnimEnabled = true;
        if (bgAnimMode === 'DISABLED') {
          bgAnimMode = 'REDUCED';
          await save('perf.bgAnimMode', 'REDUCED');
          window.dispatchEvent(new CustomEvent('nox-perf-changed', { detail: { key: 'perf.bgAnimMode', value: 'REDUCED' } }));
        }
        await save('ui.customBgGifPath', customBgGifPath);
        await save('ui.backgroundAnimationsEnabled', true);
      } else {
        customBgPngPath = res.path;
        bgStyle = 'CUSTOM_PNG';
        await save('ui.customBgPngPath', customBgPngPath);
      }
      await save('ui.customBgPath', customBgPath);
      await save('ui.backgroundStyle', bgStyle);
      window.dispatchEvent(new CustomEvent('nox-bg-changed', { detail: { bgStyle, animated: res.isGif ? true : bgAnimEnabled, customDataUrl: customBgPreview } }));
      applyPerfDomAttrs();
      onNotify(res.isGif ? 'GIF personalizado aplicado (animação mantida durante rolagem).' : 'Imagem de fundo personalizada aplicada.', 'ok');
    } catch (e) {
      onNotify(String(e), 'err');
    }
  }

  async function activateSavedBg(kind: 'gif' | 'png') {
    const targetPath = kind === 'gif' ? customBgGifPath : customBgPngPath;
    if (!targetPath) return;
    const dataUrl = await invoke<string>('load_local_image_data_url', { path: targetPath }).catch(() => '');
    if (!dataUrl) {
      onNotify('Arquivo de fundo salvo não encontrado.', 'err');
      return;
    }
    customBgPath = targetPath;
    customBgPreview = dataUrl;
    bgStyle = kind === 'gif' ? 'CUSTOM_GIF' : 'CUSTOM_PNG';
    if (kind === 'gif') {
      bgAnimEnabled = true;
      await save('ui.backgroundAnimationsEnabled', true);
    }
    await save('ui.customBgPath', targetPath);
    await save('ui.backgroundStyle', bgStyle);
    window.dispatchEvent(new CustomEvent('nox-bg-changed', { detail: { bgStyle, animated: kind === 'gif' ? true : bgAnimEnabled, customDataUrl: dataUrl } }));
    onNotify(kind === 'gif' ? 'GIF salvo reativado.' : 'Imagem estática salva reativada.', 'ok');
  }

  async function removeCustomBg() {
    if (customBgPath) {
      await invoke('remove_local_image', { path: customBgPath }).catch(() => {});
      if (customBgPath === customBgGifPath) { customBgGifPath = ''; await save('ui.customBgGifPath', ''); }
      if (customBgPath === customBgPngPath) { customBgPngPath = ''; await save('ui.customBgPngPath', ''); }
    }
    customBgPath = '';
    customBgPreview = '';
    await save('ui.customBgPath', '');
    selectBg('NOX_COSMIC');
    onNotify('Fundo personalizado removido. Restaurado Nox Cósmico.', 'ok');
  }

  async function restoreDefaults() {
    selectPalette('NOX_OBSIDIAN_PURPLE');
    selectAccent('');
    onThemeChange('amoled');
    onLayoutChange('Nox');
    pureAmoled = true;
    save('ui.pureAmoled', true);
    bgAnimEnabled = true;
    save('ui.backgroundAnimationsEnabled', true);
    glassEnabled = false;
    save('ui.glassEnabled', false);
    ambientEffect = 0;
    save('ui.ambientEffect', 0);
    ambientIntensity = 2;
    save('ui.ambientIntensity', 2);
    await removeCustomBg();
  }
</script>

<div class="ap-wrap">
  <!-- 1. Visual Layout Selector Cards (Android AppLayoutStylePreferenceWidget) -->
  <div class="group-label">Estilo de layout</div>
  <div class="layout-cards">
    {#each LAYOUT_CARDS as lc (lc.id)}
      <button class="layout-card" class:selected={layout === lc.id} onclick={() => onLayoutChange(lc.id)}>
        <div class="mini-screen mini-{lc.id === 'Yōkai' ? 'yokai' : lc.id.toLowerCase()}">
          {#if lc.id === 'Yōkai'}
            <div class="mini-body-row">
              <div class="mini-rail"></div>
              <div class="mini-grid" style={`grid-template-columns:repeat(${lc.cols},1fr)`}>
                {#each Array(lc.cols * 2) as _}<div class="mini-cover"></div>{/each}
              </div>
            </div>
          {:else if lc.id === 'Tadami'}
            <div class="mini-top wide"></div>
            <div class="mini-tadami">
              <div class="mini-hero-cover"></div>
              <div class="mini-lines"><span></span><span></span><span></span></div>
            </div>
            <div class="mini-dock pill"></div>
          {:else if lc.id === 'Komikku'}
            <div class="mini-top banner"></div>
            <div class="mini-grid" style={`grid-template-columns:repeat(${lc.cols},1fr)`}>
              {#each Array(lc.cols * 2) as _}<div class="mini-cover badge"></div>{/each}
            </div>
            <div class="mini-dock flat"></div>
          {:else if lc.id === 'Mihon'}
            <div class="mini-top left"></div>
            <div class="mini-grid" style={`grid-template-columns:repeat(${lc.cols},1fr)`}>
              {#each Array(lc.cols * 2) as _}<div class="mini-cover"></div>{/each}
            </div>
            <div class="mini-dock m3"></div>
          {:else}
            <div class="mini-top"></div>
            <div class="mini-grid" style={`grid-template-columns:repeat(${lc.cols},1fr)`}>
              {#each Array(lc.cols * 2) as _}<div class="mini-cover"></div>{/each}
            </div>
            <div class="mini-dock pill"></div>
          {/if}
        </div>
        <div class="lc-name">{lc.name}</div>
        <div class="lc-desc">{lc.desc}</div>
        {#if layout === lc.id}<span class="selected-dot">✓</span>{/if}
      </button>
    {/each}
  </div>

  <!-- 2. Theme Mode + Pure AMOLED -->
  <div class="group-label">Tema</div>
  <div class="more-group-card">
    <div class="pref-row" style="flex-wrap:wrap;gap:12px">
      <div class="pref-copy"><span class="pref-title">Modo do tema</span><span class="pref-sub">Claro, escuro ou preto puro AMOLED</span></div>
      <div class="seg-row">
        {#each [
          { id: 'amoled', label: 'AMOLED' },
          { id: 'obsidian', label: 'Escuro' },
          { id: 'light', label: 'Claro' },
        ] as m}
          <button class="chip" class:active={theme === m.id} onclick={() => onThemeChange(m.id as ThemeMode)}>{m.label}</button>
        {/each}
      </div>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Preto puro no modo escuro</span><span class="pref-sub">Fundo totalmente preto para máximo contraste</span></div>
      <button class="nox-switch" class:on={pureAmoled} onclick={() => { pureAmoled = !pureAmoled; save('ui.pureAmoled', pureAmoled); applyThemeVars(appTheme); }}></button>
    </div>
  </div>

  <!-- 3. Illustrated Theme Palette Cards -->
  <div class="group-label">Paletas de tema ({THEME_PALETTES.length})</div>
  <div class="theme-strip">
    {#each THEME_PALETTES as tp (tp.id)}
      <button class="theme-card" class:selected={appTheme === tp.id} onclick={() => selectPalette(tp.id)}>
        <div class="tp-preview" style={`background:${tp.bg};border-color:${tp.pri}`}>
          <div class="tp-card" style={`background:${tp.card}`}></div>
          <div class="tp-bars">
            <span style={`background:${tp.pri}`}></span>
            <span style={`background:${tp.acc}`}></span>
          </div>
        </div>
        <div class="tp-name">{tp.name}</div>
      </button>
    {/each}
  </div>

  <!-- 4. Accent Color Picker -->
  <div class="group-label">Cor de destaque</div>
  <div class="more-group-card">
    <div class="pref-row" style="flex-wrap:wrap;gap:12px">
      <div class="swatch-row">
        {#each ACCENT_PRESETS as hex}
          <button class="swatch" class:active={customAccent.toUpperCase() === hex.toUpperCase()} style={`background:${hex}`} aria-label={hex} onclick={() => selectAccent(hex)}></button>
        {/each}
      </div>
      <div style="display:flex;gap:8px;align-items:center">
        <input class="nox-input" style="width:110px;height:34px" bind:value={hexDraft} placeholder="#FBBF24" />
        <button class="btn btn-tonal btn-sm" onclick={() => /^#[0-9a-fA-F]{6}$/.test(hexDraft) ? selectAccent(hexDraft) : onNotify('Informe um código Hex válido (#RRGGBB).', 'err')}>Aplicar</button>
        <button class="btn btn-ghost btn-sm" onclick={() => selectAccent('')}>Padrão</button>
      </div>
    </div>
  </div>

  <!-- 5. 3-Section Visual Background Picker -->
  <div class="group-label">Fundos animados (GIF / WebGL)</div>
  <div class="bg-strip">
    {#each BG_ANIMATED as b (b.id)}
      <button class="bg-card" class:selected={bgStyle === b.id} onclick={() => selectBg(b.id)}>
        <div class="bg-swatch" style={`background:${b.grad}`}></div>
        <span>{b.name}</span>
      </button>
    {/each}
  </div>
  <div class="group-label">Efeitos de ambiente (camada sobre o fundo)</div>
  <div class="bg-strip">
    {#each AMBIENT_EFFECTS as eff (eff.id)}
      <button type="button" class="bg-card ambient-card" class:selected={ambientEffect === eff.id} onclick={() => { ambientEffect = eff.id; save('ui.ambientEffect', eff.id); }}>
        <div class="bg-swatch ambient-preview">
          {#if eff.id > 0}
            <AmbientOverlay effectId={eff.id} intensity={ambientIntensity} preview={true} />
          {/if}
        </div>
        <span>{eff.name}</span>
      </button>
    {/each}
  </div>
  {#if ambientEffect > 0}
    <div class="more-group-card">
      <div class="pref-row" style="flex-wrap:wrap;gap:10px">
        <div class="pref-copy"><span class="pref-title">Intensidade do efeito</span><span class="pref-sub">Pausa automaticamente em leitores, player e modo de movimento reduzido</span></div>
        <div class="seg-row">
          {#each [{ id: 1, label: 'Baixa' }, { id: 2, label: 'Média' }, { id: 3, label: 'Alta' }] as lvl}
            <button type="button" class="chip" class:active={ambientIntensity === lvl.id} onclick={() => { ambientIntensity = lvl.id; save('ui.ambientIntensity', lvl.id); }}>{lvl.label}</button>
          {/each}
        </div>
      </div>
    </div>
  {/if}
  <div class="group-label">Fundos estáticos (PNG)</div>
  <div class="bg-strip">
    {#each BG_STATIC as b (b.id)}
      <button class="bg-card" class:selected={bgStyle === b.id} onclick={() => selectBg(b.id)}>
        <div class="bg-swatch" style={`background:${b.grad}`}></div>
        <span>{b.name}</span>
      </button>
    {/each}
  </div>
  <div class="more-group-card">
    <div class="pref-row" style="flex-wrap:wrap;gap:10px">
      <div class="pref-copy">
        <span class="pref-title">Fundo personalizado</span>
        <span class="pref-sub">{customBgPath ? 'Imagem personalizada ativa' : 'Escolha uma imagem PNG, JPEG, WebP ou GIF (máx. 24 MB)'}</span>
      </div>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button type="button" class="btn btn-primary btn-sm" onclick={pickCustomBg}>{customBgPath ? 'Substituir' : 'Escolher imagem / GIF'}</button>
        {#if customBgGifPath && bgStyle !== 'CUSTOM_GIF'}
          <button type="button" class="btn btn-tonal btn-sm" onclick={() => activateSavedBg('gif')}>Usar GIF salvo</button>
        {/if}
        {#if customBgPngPath && bgStyle !== 'CUSTOM_PNG'}
          <button type="button" class="btn btn-tonal btn-sm" onclick={() => activateSavedBg('png')}>Usar imagem salva</button>
        {/if}
        {#if customBgPath}<button type="button" class="btn btn-danger btn-sm" onclick={removeCustomBg}>Remover</button>{/if}
        <button type="button" class="btn btn-ghost btn-sm" onclick={() => selectBg('NOX_COSMIC')}>Restaurar padrão</button>
      </div>
    </div>
    {#if customBgGifPath || customBgPngPath}
      <div class="pref-row" style="padding-top:0">
        <div class="pref-copy">
          <span class="pref-sub">
            GIF salvo: {customBgGifPath ? 'configurado' : 'nenhum'} · Imagem estática salva: {customBgPngPath ? 'configurada' : 'nenhuma'}
          </span>
        </div>
      </div>
    {/if}
    {#if customBgPreview}
      <div style="padding:0 16px 14px"><img src={customBgPreview} alt="Prévia fundo" style="width:100%;max-height:140px;object-fit:cover;border-radius:12px;border:1px solid var(--outline-variant)" /></div>
    {/if}
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Perfil de desempenho da interface</span><span class="pref-sub">Sincronizado com a aba Desempenho</span></div>
      <NoxSelect
        value={perfProfile}
        options={[
          { value: 'AUTO', label: 'Automático' },
          { value: 'MAX_PERFORMANCE', label: 'Desempenho máximo' },
          { value: 'BALANCED', label: 'Equilibrado' },
          { value: 'VISUAL_QUALITY', label: 'Qualidade visual' },
          { value: 'CUSTOM', label: 'Personalizado' },
        ]}
        onchange={(v) => setPerfProfile(String(v))}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Modo de animação de fundo</span><span class="pref-sub">GIFs personalizados permanecem animados suavemente durante rolagem</span></div>
      <NoxSelect
        value={bgAnimMode}
        options={[
          { value: 'DISABLED', label: 'Desativado' },
          { value: 'REDUCED', label: 'Reduzido' },
          { value: 'FULL', label: 'Completo' },
        ]}
        onchange={(v) => setBgAnimMode(String(v))}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Cache de imagens reduzido</span><span class="pref-sub">Limita o cache em memória do leitor para economizar RAM</span></div>
      <button type="button" aria-label="Cache de imagens reduzido" class="nox-switch" class:on={reducedImageCache} onclick={() => togglePerfFlag('perf.reducedImageCache', !reducedImageCache)}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Modo de baixa concorrência</span><span class="pref-sub">Reduz pré-carregamento simultâneo de páginas no leitor</span></div>
      <button type="button" aria-label="Modo de baixa concorrência" class="nox-switch" class:on={lowConcurrencyMode} onclick={() => togglePerfFlag('perf.lowConcurrency', !lowConcurrencyMode)}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Animações e partículas do fundo</span><span class="pref-sub">Pequenos flocos 100% brancos com pausa automática quando oculto</span></div>
      <button class="nox-switch" class:on={bgAnimEnabled} onclick={() => { bgAnimEnabled = !bgAnimEnabled; save('ui.backgroundAnimationsEnabled', bgAnimEnabled); window.dispatchEvent(new CustomEvent('nox-bg-changed', { detail: { bgStyle, animated: bgAnimEnabled } })); }}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Cor dinâmica baseada na capa</span><span class="pref-sub">Adapta o destaque na página de detalhes da obra</span></div>
      <button class="nox-switch" class:on={coverBasedTheme} onclick={() => { coverBasedTheme = !coverBasedTheme; save('ui.coverBasedTheme', coverBasedTheme); }}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Efeito Liquid Glass</span><span class="pref-sub">Cabeçalhos, navegação e botões translúcidos com desfoque suave</span></div>
      <button type="button" aria-label="Efeito Liquid Glass" class="nox-switch" class:on={glassEnabled} onclick={() => { glassEnabled = !glassEnabled; save('ui.glassEnabled', glassEnabled); }}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Animações do perfil e vitrine</span><span class="pref-sub">Aura, anel do avatar, brilho de XP, parallax e cartões de troféus</span></div>
      <button type="button" aria-label="Animações do perfil e vitrine" class="nox-switch" class:on={profileEffects} onclick={() => { profileEffects = !profileEffects; save('ui.profileEffects', profileEffects); }}></button>
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Restaurar padrões Nox</span><span class="pref-sub">Volta para Obsidian Purple + AMOLED #000000 + Nox Cósmico</span></div>
      <button class="btn btn-tonal btn-sm" onclick={restoreDefaults}>Restaurar</button>
    </div>
  </div>

  <!-- 6. Navigation Visibility & Desktop Bar -->
  <div class="group-label">Navegação e visibilidade</div>
  <div class="more-group-card">
    <div class="pref-row" style="flex-wrap:wrap;gap:10px">
      <div class="pref-copy"><span class="pref-title">Posição da barra de navegação</span><span class="pref-sub">Preferência local deste computador</span></div>
      <div style="display:flex;gap:6px;flex-wrap:wrap">
        {#each [{id:'bottom_floating',label:'Inferior flutuante'},{id:'top',label:'Superior'},{id:'left',label:'Esquerda'},{id:'right',label:'Direita'}] as np}
          <button class="chip" class:active={navPosition === np.id} onclick={() => onNavPositionChange(np.id as NavPosition)}>{np.label}</button>
        {/each}
      </div>
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Ocultar barra automaticamente ao rolar</span></div><button class="nox-switch" class:on={navAutoHide} onclick={() => onNavAutoHideChange(!navAutoHide)}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Ocultar Light Novels</span><span class="pref-sub">Esconde a aba Light Novel dos seletores principais</span></div><button class="nox-switch" class:on={hideNovels} onclick={() => onHideNovelsChange(!hideNovels)}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Ocultar aba Feed</span><span class="pref-sub">Remove a aba Feed da tela Explorar</span></div><button class="nox-switch" class:on={hideFeedTab} onclick={() => onHideFeedChange(!hideFeedTab)}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Exibir pesquisas anteriores no Feed</span><span class="pref-sub">Mantém os dados salvos mesmo quando desativado</span></div><button class="nox-switch" class:on={showSavedSearches} onclick={() => onShowSavedSearchesChange(!showSavedSearches)}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Mover Histórico para Mais</span></div><button class="nox-switch" class:on={moveHistoryToMore} onclick={() => onMoveHistoryChange(!moveHistoryToMore)}></button></div>
  </div>

  <!-- 7. Display Group -->
  <div class="group-label">Exibição</div>
  <div class="more-group-card">
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Idioma do aplicativo</span><span class="pref-sub">18 idiomas suportados incluindo RTL</span></div>
      <NoxSelect
        value={locale}
        options={LOCALE_LIST.map((l) => ({ value: l.code, label: l.label }))}
        onchange={(v) => onLocaleChange(String(v) as LocaleCode)}
      />
    </div>
    <div class="pref-row" style="flex-wrap:wrap;gap:10px">
      <div class="pref-copy"><span class="pref-title">Escala da interface</span><span class="pref-sub">Escala ativa: {Math.round(effectiveUiScale * 100)}%</span></div>
      <NoxSelect
        value={uiScaleMode}
        options={[
          { value: 'auto', label: 'Automático (recomendado)' },
          { value: '100', label: '100%' },
          { value: '110', label: '110%' },
          { value: '125', label: '125%' },
          { value: '150', label: '150%' },
          { value: '175', label: '175%' },
          { value: '200', label: '200%' },
        ]}
        onchange={(v) => onUiScaleChange(String(v) as UiScaleMode)}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy">
        <span class="pref-title">Perfil de exibição</span>
        <span class="pref-sub">Ajusta densidade e espaçamento global do aplicativo</span>
      </div>
      <NoxSelect
        value={displayProfile}
        options={[
          { value: 'default', label: 'Padrão' },
          { value: 'compact', label: 'Compacto' },
          { value: 'comfortable', label: 'Confortável' },
          { value: 'wide', label: 'Amplo (Desktop)' },
        ]}
        onchange={(v) => {
          displayProfile = String(v);
          save('ui.displayProfile', displayProfile);
          if (typeof document !== 'undefined') document.documentElement.dataset.displayProfile = displayProfile;
        }}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Formato de data</span></div>
      <NoxSelect
        value={dateFormat}
        options={[
          { value: '', label: 'Padrão do sistema' },
          { value: 'dd/MM/yy', label: 'DD/MM/AA' },
          { value: 'MM/dd/yy', label: 'MM/DD/AA' },
          { value: 'yyyy-MM-dd', label: 'AAAA-MM-DD' },
          { value: 'dd MMM yyyy', label: 'DD MMM AAAA' },
        ]}
        onchange={(v) => { dateFormat = String(v); save('ui.dateFormat', dateFormat); }}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Formato de hora</span></div>
      <NoxSelect
        value={timeFormat}
        options={[
          { value: 'FOLLOW_LANGUAGE', label: 'Seguir idioma' },
          { value: 'FOLLOW_SYSTEM', label: 'Seguir sistema' },
          { value: 'HOURS_24', label: '24 horas' },
          { value: 'HOURS_12', label: '12 horas' },
        ]}
        onchange={(v) => { timeFormat = String(v); save('ui.timeFormat', timeFormat); }}
      />
    </div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Tempo relativo</span><span class="pref-sub">Exibe "Hoje", "Ontem" e "Há 2 dias"</span></div><button class="nox-switch" class:on={relativeTime} onclick={() => { relativeTime = !relativeTime; save('ui.relativeTime', relativeTime); }}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Renderizar imagens na descrição</span></div><button class="nox-switch" class:on={renderDescImages} onclick={() => { renderDescImages = !renderDescImages; save('ui.renderDescImages', renderDescImages); }}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Capa panorâmica na obra</span></div><button class="nox-switch" class:on={panoramaCover} onclick={() => { panoramaCover = !panoramaCover; save('ui.panoramaCover', panoramaCover); }}></button></div>
    <div class="pref-row"><div class="pref-copy"><span class="pref-title">Agrupar atualizações por título</span></div><button type="button" aria-label="Agrupar atualizações por título" class="nox-switch" class:on={groupUpdates} onclick={() => { groupUpdates = !groupUpdates; save('ui.groupUpdates', groupUpdates); }}></button></div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Mídia padrão da Biblioteca</span><span class="pref-sub">Preferência salva localmente (integração de inicialização pendente no shell)</span></div>
      <NoxSelect
        value={lastUsedLibraryMedia}
        options={[
          { value: 'Manga', label: 'Mangá' },
          { value: 'Anime', label: 'Anime' },
          { value: 'Novel', label: 'Light Novel' },
        ]}
        onchange={(v) => { lastUsedLibraryMedia = String(v); save('ui.lastUsedLibraryMedia', lastUsedLibraryMedia); }}
      />
    </div>
    <div class="pref-row">
      <div class="pref-copy"><span class="pref-title">Mídia padrão do Explorar</span><span class="pref-sub">Preferência salva localmente (integração de inicialização pendente no shell)</span></div>
      <NoxSelect
        value={lastUsedBrowseMedia}
        options={[
          { value: 'Manga', label: 'Mangá' },
          { value: 'Anime', label: 'Anime' },
          { value: 'Novel', label: 'Light Novel' },
        ]}
        onchange={(v) => { lastUsedBrowseMedia = String(v); save('ui.lastUsedBrowseMedia', lastUsedBrowseMedia); }}
      />
    </div>
  </div>
</div>

<style>
  .ap-wrap { display: flex; flex-direction: column; gap: 14px; }
  .group-label { font-size: 0.82rem; font-weight: 750; letter-spacing: 0.04em; text-transform: uppercase; color: var(--accent); margin-top: 8px; padding-left: 4px; }
  .layout-cards { display: grid; grid-template-columns: repeat(auto-fit, minmax(145px, 1fr)); gap: 10px; width: 100%; }
  .layout-card { position: relative; text-align: left; padding: 12px; border-radius: 16px; border: 1px solid var(--outline-variant); background: var(--surface-glass); color: var(--text); cursor: pointer; display: flex; flex-direction: column; gap: 8px; }
  .layout-card.selected { border-color: var(--accent); background: rgba(46,16,101,0.55); box-shadow: 0 0 0 1px rgba(251,191,36,0.4); }
  :global(.app.theme-light) .layout-card.selected {
    background: #ede9fe;
    border-color: #6b21a8;
    color: #160d26;
    box-shadow: 0 0 0 1px rgba(107, 33, 168, 0.35);
  }
  :global(.app.theme-light) .layout-card.selected .lc-desc {
    color: #4b3b6b;
  }
  :global(.app.theme-light) .selected-dot {
    background: #6b21a8;
    color: #ffffff;
  }
  .mini-screen { height: 92px; border-radius: 10px; background: #000; border: 1px solid rgba(255,255,255,0.12); padding: 6px; display: flex; flex-direction: column; gap: 5px; }
  .mini-top { height: 8px; width: 55%; border-radius: 4px; background: rgba(147,51,234,0.55); margin: 0 auto; }
  .mini-top.wide { width: 92%; }
  .mini-top.left { width: 42%; margin: 0; }
  .mini-top.banner { width: 100%; height: 14px; background: linear-gradient(90deg, rgba(147,51,234,0.75), rgba(251,191,36,0.35)); }
  .mini-body-row { flex: 1; display: flex; gap: 5px; min-height: 0; }
  .mini-rail { width: 12px; border-radius: 5px; background: rgba(251,191,36,0.5); }
  .mini-tadami { flex: 1; display: flex; gap: 6px; align-items: stretch; min-height: 0; }
  .mini-hero-cover { width: 32%; min-height: 100%; border-radius: 4px; background: linear-gradient(145deg,#7e22ce,#3b136c); }
  .mini-lines { flex: 1; display: flex; flex-direction: column; justify-content: center; gap: 5px; }
  .mini-lines span { height: 6px; border-radius: 3px; background: rgba(196,181,253,0.42); }
  .mini-lines span:last-child { width: 65%; }
  .mini-grid { flex: 1; display: grid; gap: 4px; }
  .mini-cover { border-radius: 3px; background: linear-gradient(145deg,#4c1d95,#1e0f34); }
  .mini-cover.badge { position: relative; }
  .mini-cover.badge::after { content: ''; position: absolute; top: 2px; right: 2px; width: 6px; height: 4px; border-radius: 2px; background: rgba(251,191,36,0.8); }
  .mini-dock { height: 9px; border-radius: 2px; background: rgba(251,191,36,0.55); }
  .mini-dock.pill { width: 72%; margin: 0 auto; border-radius: 999px; }
  .mini-dock.flat { width: 100%; height: 7px; border-radius: 3px; background: rgba(147,51,234,0.65); }
  .mini-dock.m3 { width: 100%; height: 10px; border-radius: 4px; background: rgba(196,181,253,0.35); }
  .lc-name { font-weight: 700; font-size: 0.96rem; }
  .lc-desc { font-size: 0.76rem; color: var(--text-dim); line-height: 1.3; }
  .selected-dot { position: absolute; top: 8px; right: 10px; width: 22px; height: 22px; border-radius: 50%; background: var(--accent); color: #000; font-size: 0.8rem; font-weight: 900; display: flex; align-items: center; justify-content: center; }
  .theme-strip { display: grid; grid-template-columns: repeat(auto-fill, minmax(126px, 1fr)); gap: 10px; }
  .theme-card { padding: 8px; border-radius: 14px; border: 2px solid var(--outline-variant); background: var(--surface-glass); color: var(--text); cursor: pointer; display: flex; flex-direction: column; gap: 6px; align-items: center; transition: border-color 220ms cubic-bezier(0.2, 0, 0, 1), box-shadow 220ms ease, transform 140ms ease; }
  .theme-card:active { transform: scale(0.965); }
  .theme-card.selected { border-color: var(--accent); box-shadow: 0 0 0 1px var(--accent); }
  .tp-preview { width: 100%; height: 64px; border-radius: 9px; border: 2px solid; padding: 6px; display: flex; flex-direction: column; justify-content: space-between; }
  .tp-card { height: 28px; border-radius: 5px; background: linear-gradient(180deg, rgba(255,255,255,0.16), rgba(0,0,0,0.18)); }
  .tp-bars { display: flex; gap: 4px; }
  .tp-bars span { flex: 1; height: 8px; border-radius: 999px; }
  .tp-name { font-size: 0.76rem; font-weight: 600; text-align: center; }
  .ambient-preview { position: relative; overflow: hidden; background: radial-gradient(circle at 50% 45%, #1e1038, #07040e 85%); }
  .swatch-row { display: flex; gap: 8px; flex-wrap: wrap; }
  .swatch { width: 28px; height: 28px; border-radius: 50%; border: 2px solid transparent; cursor: pointer; }
  .swatch.active { border-color: #fff; transform: scale(1.12); }
  .bg-strip { display: grid; grid-template-columns: repeat(auto-fill, minmax(140px, 1fr)); gap: 10px; }
  .bg-card { padding: 6px; border-radius: 12px; border: 1px solid var(--outline-variant); background: var(--surface-glass); color: var(--text); font-size: 0.78rem; font-weight: 600; cursor: pointer; display: flex; flex-direction: column; gap: 6px; align-items: center; }
  .bg-card.selected { border-color: var(--accent); box-shadow: 0 0 0 1px var(--accent); }
  .bg-swatch { width: 100%; height: 56px; border-radius: 8px; }
  .seg-row { display: flex; gap: 6px; flex-wrap: wrap; }
</style>
