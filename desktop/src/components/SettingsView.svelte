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
  import SettingsDiscord from './settings/SettingsDiscord.svelte';
  import SettingsTracking from './settings/SettingsTracking.svelte';
  import SettingsSecurity from './settings/SettingsSecurity.svelte';
  import SettingsNetworkAdvanced from './settings/SettingsNetworkAdvanced.svelte';
  import SettingsTranslation from './settings/SettingsTranslation.svelte';
  import SettingsBrowse from './settings/SettingsBrowse.svelte';
  import SettingsData from './settings/SettingsData.svelte';

  let showSyncHelp = $state(false);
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
    hideNovels: boolean;
    onHideNovelsChange: (v: boolean) => void;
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
    hideNovels,
    onHideNovelsChange,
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
  const GROUP_ORDER: Array<{ id: 'personalization' | 'content' | 'services' | 'system'; label: string }> = [
    { id: 'personalization', label: 'Personalização' },
    { id: 'content', label: 'Conteúdo' },
    { id: 'services', label: 'Serviços' },
    { id: 'system', label: 'Sistema' },
  ];
  const CATEGORIES: Array<{ id: SettingsCategory | 'profile'; group: 'personalization' | 'content' | 'services' | 'system'; icon: string; title: string; subtitle: string }> = [
    { id: 'appearance', group: 'personalization', icon: 'palette', title: 'Aparência', subtitle: 'Tema AMOLED, Liquid Glass, efeitos, layout e escala' },
    { id: 'performance', group: 'personalization', icon: 'speed', title: 'Desempenho', subtitle: 'Escala automática, animações e aceleração gráfica' },
    { id: 'profile', group: 'personalization', icon: 'user', title: 'Perfil e Vitrine', subtitle: 'Nível, XP, sequência diária, estatísticas e 116 conquistas' },
    { id: 'library', group: 'content', icon: 'books', title: 'Biblioteca', subtitle: 'Duplicatas, categorias e atualização' },
    { id: 'reader', group: 'content', icon: 'manga', title: 'Leitor', subtitle: 'Modos de leitura, direção e ajuste de página' },
    { id: 'player', group: 'content', icon: 'play', title: 'Player', subtitle: 'Preferências de vídeo, legendas, áudio e atalhos' },
    { id: 'downloads', group: 'content', icon: 'download', title: 'Downloads', subtitle: 'Formato CBZ, filas e organização de arquivos' },
    { id: 'browse', group: 'content', icon: 'browse', title: 'Explorar', subtitle: 'Fontes, extensões, filtro +18 e atualizações automáticas' },
    { id: 'telegram', group: 'services', icon: 'cloud', title: 'Telegram', subtitle: 'Backup em nuvem e fontes Telegram' },
    { id: 'translation', group: 'services', icon: 'translate', title: 'Traduções e OCR', subtitle: 'OCR local, provedores IA, glossário e detecção de idioma' },
    { id: 'tracking', group: 'services', icon: 'sync', title: 'Rastreamento', subtitle: 'AniList, MyAnimeList, Kitsu e mais 12 serviços' },
    { id: 'discord', group: 'services', icon: 'shield', title: 'Discord', subtitle: 'Rich Presence e escudo de privacidade +18' },
    { id: 'data', group: 'system', icon: 'storage', title: 'Dados e armazenamento', subtitle: 'Pastas, cache, migração e backups' },
    { id: 'security', group: 'system', icon: 'lock', title: 'Segurança e privacidade', subtitle: 'Cofre local, modo anônimo e isolamento' },
    { id: 'advanced', group: 'system', icon: 'settings', title: 'Avançado', subtitle: 'Atualizações do aplicativo e atalhos de teclado' },
    { id: 'about', group: 'system', icon: 'info', title: 'Sobre', subtitle: `Project Nox Desktop v${appInfo?.version ?? '0.4.1'}` },
  ];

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
        <input type="text" placeholder="Pesquisar nas configurações..." bind:value={searchQuery} />
        {#if searchQuery}
          <button class="icon-btn" style="width:28px;height:28px" onclick={() => (searchQuery = '')}>
            <Icon name="close" size={14} />
          </button>
        {/if}
      </div>
    </div>

    {#if groupedCategories.length === 0}
      <div class="more-group-card settings-list-card" style="padding:28px;text-align:center;color:var(--text-dim)">Nenhuma configuração encontrada.</div>
    {:else}
      {#each groupedCategories as grp (grp.id)}
        <div class="settings-group-heading" role="heading" aria-level="3">{grp.label}</div>
        <div class="more-group-card settings-list-card settings-grouped-card">
          {#each grp.items as item (item.id)}
            <button class="pref-row" onclick={() => item.id === 'profile' ? onOpenProfile?.() : onCategoryChange(item.id)}>
              <span class="pref-icon"><Icon name={item.icon as any} size={22} /></span>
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

    <div class="more-group-card settings-list-card" style="margin-top:12px">
      <div class="pref-row highlight" style="cursor:pointer" onclick={onOpenSync} role="button" tabindex="0" onkeydown={(e) => e.key === 'Enter' && onOpenSync()}>
        <span class="pref-icon"><Icon name="sync" size={22} /></span>
        <span class="pref-copy">
          <span class="pref-title">Sincronização entre celular e computador</span>
          <span class="pref-sub">Mantenha sua biblioteca, histórico e progresso sincronizados entre o Project Nox no Android, Windows e Linux.</span>
        </span>
        <button class="icon-btn" title="Como funciona a sincronização" aria-label="Ajuda da sincronização" onclick={(e) => { e.stopPropagation(); showSyncHelp = true; }}>?</button>
        <Icon name="forward" size={18} />
      </div>
    </div>
    {#if showSyncHelp}
      <div class="modal-backdrop" role="dialog" aria-modal="true">
        <div class="modal-card" style="width:min(520px,92vw);display:flex;flex-direction:column;gap:12px">
          <div style="display:flex;justify-content:space-between;align-items:center">
            <h3 style="margin:0">Sincronização entre celular e computador</h3>
            <button class="icon-btn" onclick={() => (showSyncHelp = false)}><Icon name="close" size={18} /></button>
          </div>
          <p style="margin:0;color:var(--text-dim);line-height:1.55;font-size:0.9rem">
            <strong>Compatibilidade:</strong> Project Nox no Android, Windows e Linux na mesma rede Wi-Fi ou cabo.<br/>
            <strong>Como conectar:</strong> Abra a sincronização nos dois dispositivos, escolha o dispositivo encontrado ou informe o código de pareamento.<br/>
            <strong>O que é sincronizado:</strong> Biblioteca, categorias, histórico, progresso de leitura/episódios, XP e conquistas.<br/>
            <strong>Conflitos:</strong> Na primeira sincronização você escolhe manter os dados do Celular, do Computador ou Unificar — com cópia de segurança automática antes.<br/>
            <strong>Privacidade:</strong> Tudo acontece diretamente na sua rede local, sem depender de nuvem externa.
          </p>
          <button class="btn btn-primary" onclick={() => (showSyncHelp = false)}>Entendi</button>
        </div>
      </div>
    {/if}
  {:else}
    <div class="settings-sub-header">
      <button class="btn btn-ghost btn-sm" onclick={() => onCategoryChange('main')}>
        <Icon name="back" size={16} />
        <span>Todas as categorias</span>
      </button>
      <h2>{activeCategoryMeta?.title ?? 'Configurações'}</h2>
    </div>

    {#if category === 'appearance'}
      <SettingsAppearance
        {theme} {onThemeChange}
        {layout} {onLayoutChange}
        {navPosition} {onNavPositionChange}
        {navAutoHide} {onNavAutoHideChange}
        {uiScaleMode} {effectiveUiScale} {onUiScaleChange}
        {locale} {onLocaleChange}
        {moveHistoryToMore} {onMoveHistoryChange}
        {hideFeedTab} {onHideFeedChange}
        {showSavedSearches} {onShowSavedSearchesChange}
        {hideNovels} {onHideNovelsChange}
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
    display: flex;
    flex-direction: column;
    gap: 14px;
    padding-bottom: 36px;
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
  :global(.app[data-glass-enabled="false"]) .settings-grouped-card {
    backdrop-filter: none;
    -webkit-backdrop-filter: none;
    background: var(--surface-high);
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
    background: rgba(147, 51, 234, 0.28);
    color: var(--accent);
    border-color: rgba(147, 51, 234, 0.6);
    font-weight: 600;
  }
</style>
