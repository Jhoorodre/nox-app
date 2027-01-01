<script lang="ts">
  import { invoke } from '@tauri-apps/api/core';
  import { LOCALE_LIST } from '../lib/i18n';
  import type {
    LayoutStyle,
    LocaleCode,
    NavPosition,
    SettingsCategory,
    StorageStatusDto,
    IndexedDownloadDto,
    ThemeMode,
    TrackerAccountDto,
    UiScaleMode,
  } from '../lib/types';
  import Icon from './Icon.svelte';
  import AboutPanel from './AboutPanel.svelte';
  import StoragePanel from './StoragePanel.svelte';
  import SettingsAppearance from './settings/SettingsAppearance.svelte';
  import SettingsPerformance from './settings/SettingsPerformance.svelte';
  import SettingsLibrary from './settings/SettingsLibrary.svelte';
  import SettingsReader from './settings/SettingsReader.svelte';
  import SettingsPlayer from './settings/SettingsPlayer.svelte';
  import SettingsDownloads from './settings/SettingsDownloads.svelte';
  import SettingsTelegram from './settings/SettingsTelegram.svelte';
  import SettingsDebrid from './settings/SettingsDebrid.svelte';
  import SettingsDiscord from './settings/SettingsDiscord.svelte';
  import SettingsTracking from './settings/SettingsTracking.svelte';
  import SettingsSecurity from './settings/SettingsSecurity.svelte';
  import SettingsNetworkAdvanced from './settings/SettingsNetworkAdvanced.svelte';
  import SettingsTranslation from './settings/SettingsTranslation.svelte';
  import SettingsBrowse from './settings/SettingsBrowse.svelte';
  import SettingsData from './settings/SettingsData.svelte';

  let diagExpanded = $state(false);

  interface Props {
    t: Record<string, string>;
    category: SettingsCategory;
    onCategoryChange: (cat: SettingsCategory) => void;
    // Appearance
    theme: ThemeMode;
    onThemeChange: (v: ThemeMode) => void;
    navPosition: NavPosition;
    onNavPositionChange: (v: NavPosition) => void;
    navAutoHide: boolean;
    onNavAutoHideChange: (v: boolean) => void;
    uiScaleMode: UiScaleMode;
    effectiveUiScale: number;
    onUiScaleChange: (v: UiScaleMode) => void;
    layout: LayoutStyle;
    onLayoutChange: (v: LayoutStyle) => void;
    locale: LocaleCode;
    onLocaleChange: (v: LocaleCode) => void;
    moveHistoryToMore: boolean;
    onMoveHistoryChange: (v: boolean) => void;
    hideFeedTab: boolean;
    onHideFeedChange: (v: boolean) => void;
    showSavedSearches: boolean;
    onShowSavedSearchesChange: (v: boolean) => void;
    feedTimeoutSeconds?: number;
    onFeedTimeoutChange?: (v: number) => void;
    hideMangas: boolean;
    onHideMangasChange: (v: boolean) => void;
    hideAnimes: boolean;
    onHideAnimesChange: (v: boolean) => void;
    hideNovels: boolean;
    onHideNovelsChange: (v: boolean) => void;
    hideStreaming: boolean;
    onHideStreamingChange: (v: boolean) => void;
    // Library / Browse / Extensions
    skipDuplicates: boolean;
    onSkipDuplicatesChange: (v: boolean) => void;
    showNsfw: boolean;
    onShowNsfwChange: (v: boolean) => void;
    autoCheckExtUpdates: boolean;
    onAutoCheckExtUpdatesChange: (v: boolean) => void;
    onCheckExtUpdatesNow: () => void;
    discordShieldNsfw: boolean;
    onDiscordShieldChange: (v: boolean) => void;
    // Player / P2P
    playerOpenUrl: string;
    playerOpenTitle: string;
    // Storage
    storageStatus: StorageStatusDto | null;
    indexedDownloads: IndexedDownloadDto[];
    onRefreshStorage: () => void;
    onOpenOffline: (item: IndexedDownloadDto) => void;
    // Telegram (progressive wizard state)
    telegramInfo: any | null;
    onRefreshTelegram: () => void;
    // Translation / OCR
    aiProviders: any[];
    onLoadAiProviders: () => void;
    // Diagnostics & About
    bridgeInfo: any | null;
    keiyoushiInfo: any | null;
    appInfo: any;
    onOpenSync: () => void;
    onOpenSupport: () => void;
    onOpenProfile?: () => void;
    onNotify: (msg: string, kind?: 'ok' | 'err') => void;
  }

  let {
    t,
    category,
    onCategoryChange,
    theme,
    onThemeChange,
    navPosition,
    onNavPositionChange,
    navAutoHide,
    onNavAutoHideChange,
    uiScaleMode,
    effectiveUiScale,
    onUiScaleChange,
    layout,
    onLayoutChange,
    locale,
    onLocaleChange,
    moveHistoryToMore,
    onMoveHistoryChange,
    hideFeedTab,
    onHideFeedChange,
    showSavedSearches,
    onShowSavedSearchesChange,
    feedTimeoutSeconds = 45,
    onFeedTimeoutChange = () => {},
    hideMangas,
    onHideMangasChange,
    hideAnimes,
    onHideAnimesChange,
    hideNovels,
    onHideNovelsChange,
    hideStreaming,
    onHideStreamingChange,
    skipDuplicates,
    onSkipDuplicatesChange,
    showNsfw,
    onShowNsfwChange,
    autoCheckExtUpdates,
    onAutoCheckExtUpdatesChange,
    onCheckExtUpdatesNow,
    discordShieldNsfw,
    onDiscordShieldChange,
    playerOpenUrl,
    playerOpenTitle,
    storageStatus,
    indexedDownloads,
    onRefreshStorage,
    onOpenOffline,
    telegramInfo,
    onRefreshTelegram,
    aiProviders,
    onLoadAiProviders,
    bridgeInfo,
    keiyoushiInfo,
    appInfo,
    onOpenSync,
    onOpenSupport,
    onOpenProfile,
    onNotify,
  }: Props = $props();

  let searchQuery = $state('');

  // Telegram progressive wizard (NEVER dump 6 fields at once!)
  type TgStep = 'overview' | 'credentials' | 'method' | 'phone' | 'code' | '2fa' | 'connected';
  let tgStep = $state<TgStep>('overview');
  let tgApiId = $state('');
  let tgApiHash = $state('');
  let tgPhone = $state('');
  let tgCode = $state('');
  let tgPassword = $state('');
  let tgUploadMode = $state<'original' | 'translated' | 'both' | 'translatedWhenAuto'>('both');
  let tgStatusMsg = $state('');
  let tgBusy = $state(false);

  // Translation & OCR
  let ocrProbe = $state<any | null>(null);
  let trApiProvider = $state('openai');
  let trApiKeyInput = $state('');
  let trGlossaryJson = $state('{"Shadow Monarch": "Monarca das Sombras"}');
  let sampleLangText = $state('Bom dia! Você está pronto para ler este capítulo agora?');
  let targetLangCode = $state('pt-BR');
  let langVerdict = $state<any | null>(null);

  // P2P BitTorrent opt-in
  let p2pEnabled = $state(false);
  let p2pAck = $state(false);
  let p2pMsg = $state('');

  // App Updates
  let updateChannel = $state<'stable' | 'preview'>('stable');
  let officialUpdate = $state<any | null>(null);
  let updateResult = $state<any | null>(null);
  let updateApplied = $state<any | null>(null);
  let updateBusy = $state(false);
  let updateProgressPct = $state(0);
  let updateManifestUrl = $state('');
  let updatePubkeyB64 = $state('');
  let skippedVersion = $state('');

  // Trackers
  const TRACKER_SERVICES = [
    { id: 'mal', name: 'MyAnimeList', desc: 'Mangá e Anime' },
    { id: 'anilist', name: 'AniList', desc: 'Mangá, Anime e Light Novel' },
    { id: 'kitsu', name: 'Kitsu', desc: 'Mangá e Anime' },
    { id: 'mangaupdates', name: 'MangaUpdates', desc: 'Mangá' },
    { id: 'shikimori', name: 'Shikimori', desc: 'Mangá e Anime' },
    { id: 'bangumi', name: 'Bangumi', desc: 'Mangá e Anime' },
    { id: 'ranobedb', name: 'RanobeDB', desc: 'Somente Light Novels' },
  ];
  let trackerAccounts = $state<TrackerAccountDto[]>([]);
  let editingTracker = $state<{ id: string; name: string; username: string; token: string } | null>(null);

  async function loadTrackers() {
    try {
      trackerAccounts = await invoke<TrackerAccountDto[]>('list_tracker_accounts');
    } catch {}
  }

  // Backup state
  let backupBusy = $state(false);
  let backupPathInput = $state('');
  let lastBackupInfo = $state<any | null>(null);

  // Developer tools (moved from Streaming -> Extensões, R10 AD1-08)
  let cs3InspectPath = $state('');
  let cs3InspectResult = $state<any | null>(null);
  let cs3InspectBusy = $state(false);

  // Browse extra prefs
  let browsePrefs = $state<Record<string, any>>({
    'browse.searchPinnedOnly': false,
    'browse.hideInLibrary': false,
    'browse.globalSearchConcurrency': 3,
    'browse.showRepoBadges': true,
    'browse.localSourceShowHidden': false,
    'browse.autoCheckExtInterval': 24,
  });

  async function saveBrowsePref(key: string, val: any) {
    browsePrefs = { ...browsePrefs, [key]: val };
    try { await invoke('set_app_setting', { key, valueJson: JSON.stringify(val) }); } catch {}
    window.dispatchEvent(new CustomEvent('nox-browse-pref-changed', { detail: { key, value: val } }));
  }

  $effect(() => {
    if (category === 'tracking') loadTrackers();
    if (category === 'telegram') onRefreshTelegram();
    if (category === 'translation' && aiProviders.length === 0) onLoadAiProviders();
    if (category === 'advanced') {
      invoke<string | null>('get_app_setting', { key: 'update.skippedVersion' })
        .then((raw) => {
          if (raw) {
            try { skippedVersion = String(JSON.parse(raw) || ''); } catch { skippedVersion = raw; }
          }
        })
        .catch(() => {});
    }
    if (category === 'browse') {
      invoke<Record<string, string>>('get_all_app_settings')
        .then((all) => {
          const next = { ...browsePrefs };
          for (const k of Object.keys(next)) {
            if (all[k] !== undefined) {
              try { next[k] = JSON.parse(all[k]); } catch {}
            }
          }
          browsePrefs = next;
        })
        .catch(() => {});
    }
  });

  // Exact Android SettingsMainScreen.kt 4 groups (Yōmotsu v0.24.0, Apache-2.0) keeping all 16 Nox categories
  const GROUP_ORDER: Array<{ id: 'personalization' | 'content' | 'services' | 'system'; label: string }> = $derived([
    { id: 'personalization', label: t.setGrpPersonalization || 'Personalização' },
    { id: 'content', label: t.setGrpContent || 'Conteúdo' },
    { id: 'services', label: t.setGrpServices || 'Serviços' },
    { id: 'system', label: t.setGrpSystem || 'Sistema' },
  ]);
  const CATEGORIES: Array<{ id: SettingsCategory | 'profile' | 'sync'; group: 'personalization' | 'content' | 'services' | 'system'; icon: string; title: string; subtitle: string }> = $derived([
    { id: 'appearance', group: 'personalization', icon: 'palette', title: t.setCatAppearance || 'Aparência', subtitle: t.setCatAppearanceSub || 'Tema AMOLED, Liquid Glass, efeitos, layout e escala' },
    { id: 'performance', group: 'personalization', icon: 'speed', title: t.setCatPerformance || 'Desempenho', subtitle: t.setCatPerformanceSub || 'Escala automática, animações e aceleração gráfica' },
    { id: 'profile', group: 'personalization', icon: 'user', title: t.setCatProfile || 'Perfil', subtitle: t.setCatProfileSub || 'Personalize seu perfil, nível e conquistas' },
    { id: 'library', group: 'content', icon: 'books', title: t.setCatLibrary || 'Biblioteca', subtitle: t.setCatLibrarySub || 'Duplicatas, categorias e atualização' },
    { id: 'reader', group: 'content', icon: 'manga', title: t.setCatReader || 'Leitor', subtitle: t.setCatReaderSub || 'Modos de leitura, direção e ajuste de página' },
    { id: 'player', group: 'content', icon: 'play', title: t.setCatPlayer || 'Player', subtitle: t.setCatPlayerSub || 'Preferências de vídeo, legendas, áudio e atalhos' },
    { id: 'downloads', group: 'content', icon: 'download', title: t.setCatDownloads || 'Downloads', subtitle: t.setCatDownloadsSub || 'Formato CBZ, filas e organização de arquivos' },
    { id: 'browse', group: 'content', icon: 'browse', title: t.setCatBrowse || 'Explorar', subtitle: t.setCatBrowseSub || 'Fontes, extensões, filtro +18 e atualizações automáticas' },
    { id: 'telegram', group: 'services', icon: 'cloud', title: t.setCatTelegram || 'Telegram', subtitle: t.setCatTelegramSub || 'Backup em nuvem e fontes Telegram' },
    { id: 'translation', group: 'services', icon: 'translate', title: t.setCatTranslation || 'Traduções e OCR', subtitle: t.setCatTranslationSub || 'OCR local, provedores IA, glossário e detecção de idioma' },
    { id: 'tracking', group: 'services', icon: 'sync', title: t.setCatTracking || 'Rastreamento', subtitle: t.setCatTrackingSub || 'AniList, MyAnimeList, Kitsu e mais 12 serviços' },
    { id: 'discord', group: 'services', icon: 'shield', title: t.setCatDiscord || 'Discord', subtitle: t.setCatDiscordSub || 'Rich Presence e escudo de privacidade +18' },
    { id: 'debrid', group: 'services', icon: 'cloud', title: t.setCatDebrid || 'Serviços Debrid', subtitle: t.setCatDebridSub || 'TorBox, Real-Debrid, AllDebrid, Premiumize e Debrid-Link (opcional)' },
    { id: 'data', group: 'system', icon: 'storage', title: t.setCatData || 'Dados e armazenamento', subtitle: t.setCatDataSub || 'Pastas, cache, migração e backups' },
    { id: 'sync', group: 'system', icon: 'sync', title: t.setCatSync || 'Sincronização', subtitle: t.setCatSyncSub || 'Sincronize biblioteca, histórico e progresso na rede local' },
    { id: 'security', group: 'system', icon: 'lock', title: t.setCatSecurity || 'Segurança e privacidade', subtitle: t.setCatSecuritySub || 'Cofre local, modo anônimo e isolamento' },
    { id: 'advanced', group: 'system', icon: 'settings', title: t.setCatAdvanced || 'Avançado', subtitle: t.setCatAdvancedSub || 'Atualizações do aplicativo e atalhos de teclado' },
    { id: 'about', group: 'system', icon: 'info', title: t.setCatAbout || 'Sobre', subtitle: `Project Nox Desktop v${appInfo?.version ?? '0.4.1'}-Preview` },
  ]);

  const groupedCategories = $derived(
    GROUP_ORDER.map((g) => ({
      ...g,
      items: filteredCategories.filter((c) => c.group === g.id),
    })).filter((g) => g.items.length > 0)
  );

  const filteredCategories = $derived(
    searchQuery.trim()
      ? CATEGORIES.filter(
          (c) =>
            c.title.toLowerCase().includes(searchQuery.toLowerCase()) ||
            c.subtitle.toLowerCase().includes(searchQuery.toLowerCase())
        )
      : CATEGORIES
  );

  const activeCategoryMeta = $derived(CATEGORIES.find((c) => c.id === category));

  function trackerFor(id: string) {
    return trackerAccounts.find((a) => a.serviceId === id);
  }
</script>

<div class="settings-shell">
  {#if category === 'main'}
    <div class="settings-search-row">
      <div class="search-box" style="width:100%;max-width:620px">
        <Icon name="search" size={18} />
        <input type="text" placeholder={t.setSearchPlaceholder || 'Pesquisar nas configurações...'} bind:value={searchQuery} />
        {#if searchQuery}
          <button class="icon-btn" style="width:28px;height:28px" onclick={() => (searchQuery = '')}>
            <Icon name="close" size={14} />
          </button>
        {/if}
      </div>
    </div>

    {#if groupedCategories.length === 0}
      <div class="more-group-card settings-list-card" style="padding:28px;text-align:center;color:var(--text-dim)">{t.setNoResults || 'Nenhuma configuração encontrada.'}</div>
    {:else}
      {#each groupedCategories as grp (grp.id)}
        <div class="settings-group-heading" role="heading" aria-level="3">{grp.label}</div>
        <div class="more-group-card settings-list-card settings-grouped-card">
          {#each grp.items as item (item.id)}
            <button class="pref-row" onclick={() => {
              if (item.id === 'profile') onOpenProfile?.();
              else if (item.id === 'sync') onOpenSync();
              else onCategoryChange(item.id);
            }}>
              <span class="pref-icon pref-icon-medallion" data-group={grp.id}><Icon name={item.icon as any} size={19} /></span>
              <span class="pref-copy">
                <span class="pref-title">{item.title}</span>
                <span class="pref-sub">{item.subtitle}</span>
              </span>
              <Icon name="forward" size={18} />
            </button>
          {/each}
        </div>
      {/each}
    {/if}
  {:else}
    <div class="settings-sub-header">
      <button class="btn btn-ghost btn-sm" onclick={() => onCategoryChange('main')}>
        <Icon name="back" size={16} />
        <span>{t.setAllCategories || 'Todas as categorias'}</span>
      </button>
      <h2>{activeCategoryMeta?.title ?? (t.settings || 'Configurações')}</h2>
    </div>

    {#if category === 'appearance'}
      <SettingsAppearance
        {t}
        {theme} {onThemeChange}
        {layout} {onLayoutChange}
        {navPosition} {onNavPositionChange}
        {navAutoHide} {onNavAutoHideChange}
        {uiScaleMode} {effectiveUiScale} {onUiScaleChange}
        {locale} {onLocaleChange}
        {moveHistoryToMore} {onMoveHistoryChange}
        {hideFeedTab} {onHideFeedChange}
        {showSavedSearches} {onShowSavedSearchesChange}
        {feedTimeoutSeconds} {onFeedTimeoutChange}
        {hideMangas} {onHideMangasChange}
        {hideAnimes} {onHideAnimesChange}
        {hideNovels} {onHideNovelsChange}
        {hideStreaming} {onHideStreamingChange}
        {onNotify}
      />

    {:else if category === 'performance'}
      <SettingsPerformance {uiScaleMode} {effectiveUiScale} {onUiScaleChange} {onNotify} />

    {:else if category === 'library'}
      <SettingsLibrary {skipDuplicates} {onSkipDuplicatesChange} {onNotify} />

    {:else if category === 'reader'}
      <SettingsReader {onNotify} />

    {:else if category === 'player'}
      <SettingsPlayer {playerOpenUrl} {playerOpenTitle} {onNotify} />

    {:else if category === 'downloads'}
      <SettingsDownloads {storageStatus} onOpenDataSettings={() => onCategoryChange('data')} {onNotify} />

    {:else if category === 'telegram'}
      <SettingsTelegram {telegramInfo} {onRefreshTelegram} {onNotify} />

    {:else if category === 'translation'}
      <SettingsTranslation {t} {aiProviders} {onNotify} />

    {:else if category === 'tracking'}
      <SettingsTracking
        {trackerAccounts}
        trackerServices={TRACKER_SERVICES}
        onReloadTrackers={loadTrackers}
        {onNotify}
      />

    {:else if category === 'discord'}
      <SettingsDiscord {t} {discordShieldNsfw} {onDiscordShieldChange} {onNotify} />

    {:else if category === 'debrid'}
      <SettingsDebrid {onNotify} />

    {:else if category === 'browse'}
      <SettingsBrowse
        {t}
        {showNsfw}
        {onShowNsfwChange}
        {autoCheckExtUpdates}
        {onAutoCheckExtUpdatesChange}
        {onCheckExtUpdatesNow}
        {onNotify}
      />

    {:else if category === 'data'}
      <SettingsData
        {t}
        {storageStatus}
        {indexedDownloads}
        {onRefreshStorage}
        {onOpenOffline}
        {onNotify}
      />

    {:else if category === 'security'}
      <SettingsSecurity {bridgeInfo} {onNotify} />

    {:else if category === 'advanced'}
      <div class="surface-card settings-section-card">
        <div>
          <strong>Atualizações do aplicativo</strong>
          <div class="setting-sub" style="margin-top:2px">Versão instalada: Project Nox v{appInfo?.version ?? '0.4.1'}</div>
          <div style="display:flex;gap:10px;align-items:center;margin-top:10px;flex-wrap:wrap">
            <button type="button" class="chip" class:active={updateChannel === 'stable'} onclick={() => (updateChannel = 'stable')}>Estável</button>
            <button type="button" class="chip" class:active={updateChannel === 'preview'} onclick={() => (updateChannel = 'preview')}>Prévia</button>
            <button type="button" class="btn btn-primary btn-sm" disabled={updateBusy} onclick={async () => {
              updateBusy = true;
              try {
                officialUpdate = await invoke('check_official_updates', { channel: updateChannel });
                if (officialUpdate?.status) onNotify(officialUpdate.status, 'ok');
              } catch (e) {
                onNotify(typeof e === 'string' ? e : 'Erro verificando atualização.', 'err');
              } finally { updateBusy = false; }
            }}>{updateBusy ? 'Verificando...' : t.checkUpdates}</button>
          </div>
          {#if officialUpdate}
            <div class="surface-card" style="padding:12px;margin-top:10px;display:flex;flex-direction:column;gap:8px;border-color:{officialUpdate.updateAvailable ? 'var(--accent)' : 'var(--outline-variant)'}">
              <strong>{officialUpdate.status}</strong>
              {#if officialUpdate.notes}
                <p class="setting-sub" style="margin:0;white-space:pre-line;max-height:180px;overflow:auto">{officialUpdate.notes}</p>
              {/if}
              {#if officialUpdate.releaseUrl || officialUpdate.updateAvailable}
                <div style="display:flex;gap:8px;flex-wrap:wrap">
                  {#if officialUpdate.releaseUrl}
                    <button type="button" class="btn btn-accent btn-sm" onclick={() => invoke('open_external_url', { url: officialUpdate.releaseUrl }).catch(() => {})}>
                      {officialUpdate.updateAvailable ? 'Baixar na página oficial' : 'Ver versões publicadas'}
                    </button>
                  {/if}
                  {#if officialUpdate.updateAvailable && officialUpdate.latestVersion}
                    <button type="button" class="btn btn-ghost btn-sm" onclick={async () => {
                      const v = String(officialUpdate.latestVersion);
                      skippedVersion = v;
                      await invoke('set_app_setting', { key: 'update.skippedVersion', valueJson: JSON.stringify(v) }).catch(() => {});
                      onNotify(`Versão ${v} ignorada.`, 'ok');
                    }}>Ignorar esta versão</button>
                  {/if}
                </div>
              {/if}
            </div>
          {/if}
          {#if skippedVersion}
            <div style="display:flex;gap:8px;align-items:center;margin-top:8px;flex-wrap:wrap">
              <span class="setting-sub">Versão ignorada: {skippedVersion}</span>
              <button type="button" class="btn btn-ghost btn-sm" onclick={async () => {
                skippedVersion = '';
                await invoke('set_app_setting', { key: 'update.skippedVersion', valueJson: JSON.stringify('') }).catch(() => {});
                onNotify('Versão ignorada redefinida.', 'ok');
              }}>Redefinir</button>
            </div>
          {/if}
        </div>
        <div class="pref-divider"></div>
        <div>
          <strong>Atalhos de teclado e mouse</strong>
          <div class="setting-sub" style="margin-top:4px;line-height:1.6">
            ESC / Botão lateral Voltar / Alt+←: voltar contextual • Botão lateral Avançar / Alt+→: avançar<br />
            Ctrl+F: pesquisar • Ctrl+R / F5: atualizar • Ctrl++ / Ctrl+- / Ctrl+0: escala • F11: tela cheia
          </div>
        </div>
        <div class="pref-divider"></div>
        <button
          type="button"
          class="pref-row"
          aria-expanded={diagExpanded}
          onclick={() => (diagExpanded = !diagExpanded)}
          style="padding-left:4px;padding-right:4px"
        >
          <span class="pref-icon"><Icon name="info" size={20} /></span>
          <span class="pref-copy">
            <span class="pref-title">Diagnóstico avançado</span>
            <span class="pref-sub">Sandbox, Keiyoushi Runtime, DNS/rede e atualização por manifesto</span>
          </span>
          <Icon name={diagExpanded ? 'arrowUp' : 'arrowDown'} size={20} />
        </button>
        {#if diagExpanded}
          <div style="display:flex;flex-direction:column;gap:12px;margin-top:8px">
            <div class="setting-sub">
              Isolamento de extensões: {bridgeInfo?.sandboxAvailable ? 'Ativo' : 'Indisponível'} •
              Processos ativos: {bridgeInfo?.activeWorkers?.length ?? 0} •
              Keiyoushi Runtime: {keiyoushiInfo?.versionName ?? '1.0.0-embedded-nox'} ({keiyoushiInfo?.module ?? 'webviewpatch'})
            </div>
            <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-top:6px">
              <button type="button" class="btn btn-tonal btn-sm" onclick={async () => {
                try {
                  const diag = await invoke<any>('export_sanitized_diagnostics');
                  const text = JSON.stringify(diag, null, 2);
                  try { await navigator.clipboard.writeText(text); } catch {}
                  onNotify('Diagnóstico sanitizado copiado (zero tokens/credenciais).', 'ok');
                } catch (e) {
                  onNotify(typeof e === 'string' ? e : 'Erro gerando diagnóstico.', 'err');
                }
              }}>Exportar diagnóstico sanitizado</button>
            </div>
            <SettingsNetworkAdvanced {onNotify} />
            <div style="display:flex;flex-direction:column;gap:8px;padding-top:4px;border-top:1px solid var(--outline-variant)">
              <strong style="font-size:0.86rem">Ferramentas de desenvolvedor — Inspecionar plugin local CloudStream (.cs3)</strong>
              <div style="display:flex;gap:8px;flex-wrap:wrap">
                <input class="nox-input" style="flex:1;min-width:220px" placeholder="/caminho/para/plugin.cs3" bind:value={cs3InspectPath} />
                <button type="button" class="btn btn-tonal btn-sm" disabled={cs3InspectBusy || !cs3InspectPath.trim()} onclick={async () => {
                  cs3InspectBusy = true;
                  cs3InspectResult = null;
                  try {
                    cs3InspectResult = await invoke<any>('inspect_cs3_file', { path: cs3InspectPath.trim() });
                    onNotify('Arquivo .cs3 validado localmente.', 'ok');
                  } catch (e) {
                    onNotify(typeof e === 'string' ? e : 'Plugin .cs3 inválido ou bloqueado.', 'err');
                  } finally { cs3InspectBusy = false; }
                }}>{cs3InspectBusy ? 'Validando...' : 'Validar .cs3'}</button>
              </div>
              {#if cs3InspectResult}
                <div class="setting-sub">
                  Classe: <code>{cs3InspectResult.plugin_class_name || cs3InspectResult.pluginClassName || '—'}</code> •
                  Versão: {cs3InspectResult.version ?? '—'} •
                  Libs nativas (.so): {(cs3InspectResult.has_native_libs || cs3InspectResult.hasNativeLibs) ? 'Sim (BLOQUEADO)' : 'Não'}
                </div>
              {/if}
            </div>
            <div style="display:flex;flex-direction:column;gap:8px">
              <strong style="font-size:0.86rem">Atualização via manifesto assinado (avançado)</strong>
              <div style="display:flex;gap:8px;flex-wrap:wrap">
                <input class="nox-input" style="flex:1;min-width:220px" placeholder="URL do manifesto (latest.json)" bind:value={updateManifestUrl} />
                <button type="button" class="btn btn-tonal btn-sm" onclick={async () => {
                  try {
                    updateResult = await invoke('check_for_updates', { manifestUrl: updateManifestUrl.trim(), allowPrerelease: updateChannel === 'preview' });
                  } catch (e) { onNotify(typeof e === 'string' ? e : 'Erro verificando manifesto.', 'err'); }
                }}>Validar</button>
              </div>
              {#if updateResult}
                <div class="setting-sub">{updateResult.status}</div>
                {#if updateResult.updateAvailable}
                  <input class="nox-input" placeholder="Chave pública Ed25519 (base64)" bind:value={updatePubkeyB64} />
                  <div style="display:flex;gap:8px;flex-wrap:wrap">
                    <button type="button" class="btn btn-accent btn-sm" disabled={updateBusy || !updatePubkeyB64.trim()} onclick={async () => {
                      updateBusy = true; updateProgressPct = 10;
                      try {
                        updateApplied = await invoke('download_and_apply_update', {
                          manifestUrl: updateManifestUrl.trim(),
                          pubkeyB64: updatePubkeyB64.trim(),
                          allowPrerelease: updateChannel === 'preview',
                          targetOverride: null,
                        });
                        updateProgressPct = 100;
                        onNotify(`Atualização aplicada (${updateApplied.newVersion}). Reinicie para usar!`);
                      } catch (e) { onNotify(typeof e === 'string' ? e : 'Falha aplicando atualização.', 'err'); }
                      finally { updateBusy = false; }
                    }}>Aplicar atualização verificada</button>
                    {#if updateBusy}
                      <button type="button" class="btn btn-danger btn-sm" onclick={() => invoke('cancel_update_download').catch(() => {})}>Cancelar</button>
                    {/if}
                  </div>
                {/if}
              {/if}
              {#if updateApplied}
                <div style="display:flex;justify-content:space-between;align-items:center;gap:10px">
                  <strong>Instalada: v{updateApplied.newVersion}</strong>
                  <button type="button" class="btn btn-primary btn-sm" onclick={() => invoke('relaunch_after_update').catch(() => {})}>Reiniciar agora</button>
                </div>
              {/if}
            </div>
          </div>
        {/if}
      </div>

    {:else if category === 'about'}
      <AboutPanel
        {appInfo}
        supportLabel={t.support}
        onOpenSupport={onOpenSupport}
        onCheckUpdates={async () => {
          const res = await invoke<any>('check_official_updates', { channel: updateChannel });
          officialUpdate = res;
          onNotify(res?.status || 'Verificação concluída.', 'ok');
        }}
        onNotify={onNotify}
      />
    {/if}
  {/if}
</div>

<style>
  .settings-shell {
    width: 100%;
    max-width: var(--page-reading-max-w);
    margin: 0 auto;
    align-self: center;
    padding-inline: 0;
    box-sizing: border-box;
    display: flex;
    flex-direction: column;
    gap: 14px;
    padding-bottom: 36px;
  }
  :global(.page-shell),
  :global(.nox-page-shell) {
    width: 100%;
    margin: 0 auto;
  }
  .settings-search-row {
    display: flex;
    justify-content: center;
    width: 100%;
  }
  .settings-list-card {
    width: 100%;
  }
  .settings-group-heading {
    font-size: 0.78rem;
    font-weight: 700;
    letter-spacing: 0.04em;
    color: var(--text-dim);
    padding: 8px 6px 0;
  }
  .settings-grouped-card {
    border-radius: 20px;
    overflow: hidden;
    backdrop-filter: blur(var(--glass-blur, 16px));
    -webkit-backdrop-filter: blur(var(--glass-blur, 16px));
    border-color: var(--glass-border, var(--outline-variant));
    background: var(--glass-bg, var(--surface-glass));
  }
  :global(.app[data-glass-enabled="false"]) .settings-grouped-card,
  :global(.app[data-reduce-motion="true"]) .settings-grouped-card {
    backdrop-filter: none !important;
    -webkit-backdrop-filter: none !important;
    background: var(--surface-high);
  }
  .pref-icon-medallion {
    width: 36px;
    height: 36px;
    border-radius: 11px;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
    background: rgba(var(--primary-rgb, 147, 51, 234), 0.16);
    color: var(--primary);
  }
  .pref-icon-medallion[data-group="personalization"] {
    background: rgba(var(--primary-rgb, 147, 51, 234), 0.18);
    color: var(--secondary);
  }
  .pref-icon-medallion[data-group="content"] {
    background: rgba(56, 189, 248, 0.15);
    color: #7dd3fc;
  }
  .pref-icon-medallion[data-group="services"] {
    background: rgba(var(--accent-rgb, 251, 191, 36), 0.14);
    color: var(--active-color);
  }
  .pref-icon-medallion[data-group="system"] {
    background: rgba(148, 163, 184, 0.16);
    color: #cbd5e1;
  }
  :global(.app.theme-light) .pref-icon-medallion[data-group="personalization"] {
    background: rgba(var(--primary-rgb, 147, 51, 234), 0.12);
    color: var(--primary);
  }
  :global(.app.theme-light) .pref-icon-medallion[data-group="content"] {
    background: rgba(2, 132, 199, 0.12);
    color: #0369a1;
  }
  :global(.app.theme-light) .pref-icon-medallion[data-group="services"] {
    background: rgba(217, 119, 6, 0.12);
    color: #b45309;
  }
  :global(.app.theme-light) .pref-icon-medallion[data-group="system"] {
    background: rgba(71, 85, 105, 0.12);
    color: #334155;
  }
  .settings-sub-header {
    display: flex;
    align-items: center;
    gap: 12px;
    flex-wrap: wrap;
  }
  .settings-sub-header h2 {
    margin: 0;
    font-size: 1.25rem;
    font-weight: 700;
  }
  .settings-section-card {
    display: flex;
    flex-direction: column;
    gap: 14px;
    padding: 20px;
  }
  .setting-label {
    font-weight: 700;
    margin-bottom: 8px;
  }
  .setting-sub {
    font-size: 0.84rem;
    color: var(--text-dim);
  }
  .setting-toggle-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
  }
  .wizard-steps {
    display: flex;
    gap: 6px;
    flex-wrap: wrap;
  }
  .wizard-pill {
    font-size: 0.78rem;
    padding: 4px 10px;
    border-radius: 999px;
    background: rgba(255, 255, 255, 0.06);
    color: var(--text-dim);
    border: 1px solid var(--outline-variant);
  }
  .wizard-pill.active {
    background: rgba(var(--primary-rgb), 0.28);
    color: var(--accent);
    border-color: rgba(var(--primary-rgb), 0.6);
    font-weight: 600;
  }
</style>
