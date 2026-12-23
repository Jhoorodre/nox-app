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
  import StoragePanel from './StoragePanel.svelte';
  import VideoPlayer from './VideoPlayer.svelte';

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
  let updateManifestUrl = $state('');
  let updatePubkeyB64 = $state('');
  let updateResult = $state<any | null>(null);
  let updateApplied = $state<any | null>(null);
  let updateBusy = $state(false);
  let updateProgressPct = $state(0);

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

  $effect(() => {
    if (category === 'tracking') loadTrackers();
    if (category === 'telegram') onRefreshTelegram();
    if (category === 'translation' && aiProviders.length === 0) onLoadAiProviders();
  });

  // Exact Android SettingsMainScreen.kt order + Desktop-specific shortcuts
  const CATEGORIES: Array<{ id: SettingsCategory; icon: string; title: string; subtitle: string }> = [
    { id: 'appearance', icon: 'palette', title: 'Aparência', subtitle: 'Tema AMOLED, layout, escala, barra e visibilidade' },
    { id: 'performance', icon: 'stats', title: 'Desempenho', subtitle: 'Escala automática, animações e aceleração gráfica' },
    { id: 'library', icon: 'library', title: 'Biblioteca', subtitle: 'Duplicatas, categorias e atualização' },
    { id: 'reader', icon: 'manga', title: 'Leitor', subtitle: 'Modos de leitura, direção e ajuste de página' },
    { id: 'player', icon: 'play', title: 'Player', subtitle: 'Reprodução MPV incorporada e streaming P2P opcional' },
    { id: 'downloads', icon: 'download', title: 'Downloads', subtitle: 'Formato CBZ, filas e organização de arquivos' },
    { id: 'telegram', icon: 'cloud', title: 'Telegram', subtitle: 'Backup em nuvem e fontes Telegram (assistente passo a passo)' },
    { id: 'translation', icon: 'translate', title: 'Traduções e OCR', subtitle: 'PP-OCRv6 local, provedores IA, glossário e detecção de idioma' },
    { id: 'tracking', icon: 'sync', title: 'Rastreamento', subtitle: 'MyAnimeList, AniList, Kitsu, MangaUpdates, RanobeDB' },
    { id: 'discord', icon: 'shield', title: 'Discord', subtitle: 'Rich Presence e escudo de privacidade +18' },
    { id: 'browse', icon: 'browse', title: 'Explorar', subtitle: 'Fontes, extensões, filtro +18 e atualizações automáticas' },
    { id: 'data', icon: 'storage', title: 'Dados e armazenamento', subtitle: 'Pasta principal, downloads, migração e backups' },
    { id: 'security', icon: 'lock', title: 'Segurança e privacidade', subtitle: 'Isolamento de extensões, cofre local e modo anônimo' },
    { id: 'advanced', icon: 'settings', title: 'Avançado', subtitle: 'Keiyoushi Runtime, atualizações do app e atalhos' },
    { id: 'about', icon: 'info', title: 'Sobre', subtitle: `Project Nox Desktop v${appInfo?.version ?? '0.4.1'}` },
  ];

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

    <div class="more-group-card settings-list-card">
      {#each filteredCategories as item (item.id)}
        <button class="pref-row" onclick={() => onCategoryChange(item.id)}>
          <span class="pref-icon"><Icon name={item.icon} size={22} /></span>
          <span class="pref-copy">
            <span class="pref-title">{item.title}</span>
            <span class="pref-sub">{item.subtitle}</span>
          </span>
          <Icon name="forward" size={18} />
        </button>
      {/each}
      {#if filteredCategories.length === 0}
        <div style="padding:28px;text-align:center;color:var(--text-dim)">Nenhuma configuração encontrada.</div>
      {/if}
    </div>

    <div class="more-group-card settings-list-card" style="margin-top:12px">
      <button class="pref-row highlight" onclick={onOpenSync}>
        <span class="pref-icon"><Icon name="sync" size={22} /></span>
        <span class="pref-copy">
          <span class="pref-title">Sincronização entre dispositivos</span>
          <span class="pref-sub">Abrir pareamento local SPAKE2 + Ed25519 (Android, Linux e Windows)</span>
        </span>
        <Icon name="forward" size={18} />
      </button>
    </div>
  {:else}
    <div class="settings-sub-header">
      <button class="btn btn-ghost btn-sm" onclick={() => onCategoryChange('main')}>
        <Icon name="back" size={18} />
        <span>Configurações</span>
      </button>
      <h2>{activeCategoryMeta?.title ?? 'Configurações'}</h2>
    </div>

    {#if category === 'appearance'}
      <div class="surface-card settings-section-card">
        <div>
          <div class="setting-label">{t.theme}</div>
          <div class="chip-row">
            <button class="chip" class:active={theme === 'amoled'} onclick={() => onThemeChange('amoled')}>{t.amoledBlack} (Padrão)</button>
            <button class="chip" class:active={theme === 'obsidian'} onclick={() => onThemeChange('obsidian')}>{t.obsidianPurple}</button>
            <button class="chip" class:active={theme === 'light'} onclick={() => onThemeChange('light')}>{t.lightTheme}</button>
          </div>
        </div>
        <div class="pref-divider"></div>
        <div>
          <div class="setting-label">Posição da barra de navegação (exclusivo deste dispositivo)</div>
          <div class="chip-row">
            {#each [
              ['bottom_floating', 'Inferior flutuante (Padrão)'],
              ['top', 'Superior'],
              ['left', 'Lateral esquerda'],
              ['right', 'Lateral direita'],
            ] as [pos, lbl]}
              <button class="chip" class:active={navPosition === pos} onclick={() => onNavPositionChange(pos as NavPosition)}>{lbl}</button>
            {/each}
          </div>
        </div>
        <div class="setting-toggle-row">
          <span>Ocultar barra automaticamente ao rolar para baixo</span>
          <button aria-label="Ocultação automática da barra" class="nox-switch" class:on={navAutoHide} onclick={() => onNavAutoHideChange(!navAutoHide)}></button>
        </div>
        <div class="pref-divider"></div>
        <div>
          <div class="setting-label">{t.layout}</div>
          <div class="chip-row">
            {#each ['Nox', 'Yōkai', 'Tadami', 'Komikku', 'Mihon'] as LayoutStyle[] as ly}
              <button class="chip" class:active={layout === ly} onclick={() => onLayoutChange(ly)}>{ly}</button>
            {/each}
          </div>
        </div>
        <div>
          <div class="setting-label">{t.language}</div>
          <select class="nox-select" value={locale} onchange={(e) => onLocaleChange((e.target as HTMLSelectElement).value as LocaleCode)}>
            {#each LOCALE_LIST as loc}
              <option value={loc.code}>{loc.label}</option>
            {/each}
          </select>
        </div>
        <div class="pref-divider"></div>
        <div class="setting-toggle-row">
          <div>
            <span>Mover Histórico para Mais</span>
            <div class="setting-sub">Remove Histórico da barra inferior e mantém acesso em Mais.</div>
          </div>
          <button aria-label="Mover Histórico para Mais" class="nox-switch" class:on={moveHistoryToMore} onclick={() => onMoveHistoryChange(!moveHistoryToMore)}></button>
        </div>
        <div class="setting-toggle-row">
          <div>
            <span>Ocultar aba Feed</span>
            <div class="setting-sub">Remove a aba Feed de Explorar sem apagar pesquisas salvas.</div>
          </div>
          <button aria-label="Ocultar aba Feed" class="nox-switch" class:on={hideFeedTab} onclick={() => onHideFeedChange(!hideFeedTab)}></button>
        </div>
        <div class="setting-toggle-row">
          <div>
            <span>Exibir pesquisas anteriores</span>
            <div class="setting-sub">Mostra pesquisas salvas anteriormente no Feed sem apagá-las ao desativar.</div>
          </div>
          <button aria-label="Exibir pesquisas anteriores" class="nox-switch" class:on={showSavedSearches} onclick={() => onShowSavedSearchesChange(!showSavedSearches)}></button>
        </div>
        <div class="setting-toggle-row">
          <div>
            <span>Ocultar categoria Light Novels</span>
            <div class="setting-sub">Esconde a aba Light Novel dos seletores principais.</div>
          </div>
          <button aria-label="Ocultar categoria Light Novels" class="nox-switch" class:on={hideNovels} onclick={() => onHideNovelsChange(!hideNovels)}></button>
        </div>
      </div>

    {:else if category === 'performance'}
      <div class="surface-card settings-section-card">
        <div>
          <div class="setting-label">Escala da interface ({Math.round(effectiveUiScale * 100)}%)</div>
          <div class="setting-sub" style="margin-bottom:8px">O modo Automático considera resolução e DPI do sistema operacional sem duplicar escala.</div>
          <div class="chip-row">
            {#each ['auto', '100', '110', '125', '150', '175', '200'] as sc}
              <button class="chip" class:active={uiScaleMode === sc} onclick={() => onUiScaleChange(sc as UiScaleMode)}>{sc === 'auto' ? 'Automático' : `${sc}%`}</button>
            {/each}
          </div>
        </div>
        <div class="pref-divider"></div>
        <div class="setting-sub">
          Animações cósmicas são pausadas automaticamente quando a janela fica oculta ou minimizada para reduzir uso de CPU/GPU.
        </div>
      </div>

    {:else if category === 'library'}
      <div class="surface-card settings-section-card">
        <div class="setting-toggle-row">
          <div>
            <span>{t.hideDuplicates}</span>
            <div class="setting-sub">Evita duplicatas globais por tipo durante a adição à biblioteca.</div>
          </div>
          <button aria-label={t.hideDuplicates} class="nox-switch" class:on={skipDuplicates} onclick={() => onSkipDuplicatesChange(!skipDuplicates)}></button>
        </div>
      </div>

    {:else if category === 'reader'}
      <div class="surface-card settings-section-card">
        <p class="setting-sub" style="margin:0">
          O modo de leitura (Webtoon, RTL, LTR, Vertical paginado, Dupla), ajuste de imagem (Largura, Altura, Página, Original) e controles de zoom/brilho/contraste ficam acessíveis diretamente dentro do leitor e são persistidos automaticamente.
        </p>
      </div>

    {:else if category === 'player'}
      <div class="surface-card settings-section-card">
        <VideoPlayer sourceUrl={playerOpenUrl} title={playerOpenTitle} />
        <div class="pref-divider"></div>
        <div class="setting-toggle-row">
          <div>
            <strong>Streaming P2P / BitTorrent (Opcional)</strong>
            <div class="setting-sub">Desativado por padrão. Ativar conecta-se à rede P2P e pode expor seu IP aos peers.</div>
          </div>
          <button
            aria-label="Ativar streaming BitTorrent P2P"
            class="nox-switch"
            class:on={p2pEnabled}
            onclick={async () => {
              const next = !p2pEnabled;
              if (next && !p2pAck) {
                p2pMsg = 'Confirme o aviso de privacidade P2P abaixo antes de ativar.';
                return;
              }
              try {
                await invoke('torrent_set_policy', {
                  policy: {
                    p2pEnabled: next,
                    privacyAcknowledged: p2pAck,
                    maxConnections: 40,
                    maxDownloadKbps: 0,
                    maxUploadKbps: 256,
                    maxCacheMb: 2048,
                  },
                });
                p2pEnabled = next;
                p2pMsg = next ? 'Motor BitTorrent (librqbit loopback) habilitado.' : 'Motor BitTorrent desativado e sessões encerradas.';
              } catch (e) {
                p2pMsg = typeof e === 'string' ? e : 'Erro configurando política P2P.';
              }
            }}
          ></button>
        </div>
        <label style="display:flex;align-items:center;gap:8px;font-size:0.86rem;color:var(--text-muted)">
          <input type="checkbox" bind:checked={p2pAck} />
          <span>Entendo que o tráfego BitTorrent é ponto-a-ponto e pode expor meu endereço IP.</span>
        </label>
        {#if p2pMsg}<div style="font-size:0.84rem;color:var(--accent)">{p2pMsg}</div>{/if}
      </div>

    {:else if category === 'downloads'}
      <div class="surface-card settings-section-card">
        <StoragePanel
          status={storageStatus}
          indexed={indexedDownloads}
          onRefresh={onRefreshStorage}
          onOpenOffline={onOpenOffline}
          onNotify={onNotify}
        />
      </div>

    {:else if category === 'telegram'}
      <!-- Progressive step-by-step wizard (Section 23 — NEVER dump 6 fields simultaneously!) -->
      <div class="surface-card settings-section-card">
        <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
          <div style="font-weight:700;font-size:1.05rem">Assistente Telegram</div>
          <span class="count-pill">{telegramInfo?.libraryLoaded ? `TDLib ${telegramInfo.tdlibVersion}` : 'TDLib indisponível'}</span>
        </div>

        <div class="wizard-steps">
          {#each [
            ['overview', '1. Status'],
            ['credentials', '2. API'],
            ['method', '3. Método'],
            ['code', '4. Código'],
            ['connected', '5. Concluído'],
          ] as [st, lbl]}
            <span class="wizard-pill" class:active={tgStep === st || (tgStep === 'phone' && st === 'method') || (tgStep === '2fa' && st === 'code')}>{lbl}</span>
          {/each}
        </div>

        {#if tgStep === 'overview'}
          <p class="setting-sub" style="margin:0;line-height:1.5">
            {telegramInfo?.detail ?? 'Conecte sua conta oficial do Telegram para backup em nuvem (Telegram Nuvem) e fontes de canais.'}
          </p>
          <div style="display:flex;gap:10px;flex-wrap:wrap">
            <button class="btn btn-primary" onclick={() => (tgStep = 'credentials')}>
              <span>Iniciar configuração</span>
            </button>
            <button class="btn btn-tonal" onclick={onRefreshTelegram}>Atualizar status</button>
          </div>

        {:else if tgStep === 'credentials'}
          <p class="setting-sub" style="margin:0">Passo 1: Informe seu API ID e API Hash (salvos apenas localmente no cofre seguro do dispositivo).</p>
          <div style="display:flex;flex-direction:column;gap:10px;max-width:460px">
            <input class="nox-input" placeholder="API ID numérico (ex.: 12345678)" bind:value={tgApiId} />
            <input class="nox-input" type="password" placeholder="API Hash" bind:value={tgApiHash} />
          </div>
          <div style="display:flex;gap:8px">
            <button class="btn btn-ghost" onclick={() => (tgStep = 'overview')}>Voltar</button>
            <button class="btn btn-primary" disabled={tgBusy || !tgApiId.trim() || !tgApiHash.trim()} onclick={async () => {
              const idNum = parseInt(tgApiId, 10);
              if (!Number.isFinite(idNum)) { tgStatusMsg = 'API ID precisa ser numérico.'; return; }
              tgBusy = true;
              try {
                await invoke('save_api_secret', { key: 'telegram_api_id', value: String(idNum) });
                await invoke('save_api_secret', { key: 'telegram_api_hash', value: tgApiHash.trim() });
                await invoke('telegram_start_session', { apiId: idNum, apiHash: tgApiHash.trim() });
                onRefreshTelegram();
                tgStatusMsg = 'Sessão TDLib inicializada localmente.';
                tgStep = 'method';
              } catch (e) {
                tgStatusMsg = typeof e === 'string' ? e : 'Erro iniciando TDLib.';
              } finally { tgBusy = false; }
            }}>Avançar</button>
          </div>

        {:else if tgStep === 'method'}
          <p class="setting-sub" style="margin:0">Passo 2: Escolha como autenticar sua conta.</p>
          <div style="display:flex;gap:10px;flex-wrap:wrap">
            <button class="btn btn-primary" onclick={async () => {
              tgBusy = true;
              try {
                await invoke('telegram_send', { request: { '@type': 'requestQrCodeAuthentication', other_user_ids: [] } });
                const ev = await invoke<any>('telegram_poll', { timeoutMs: 1200 });
                tgStatusMsg = ev ? `Evento TDLib: ${ev['@type']}` : 'QR solicitado; escaneie no app oficial.';
                tgStep = 'connected';
              } catch (e) { tgStatusMsg = typeof e === 'string' ? e : 'Erro no fluxo QR.'; }
              finally { tgBusy = false; }
            }}>Login via QR Code</button>
            <button class="btn btn-tonal" onclick={() => (tgStep = 'phone')}>Entrar com telefone</button>
            <button class="btn btn-ghost" onclick={() => (tgStep = 'credentials')}>Voltar</button>
          </div>

        {:else if tgStep === 'phone'}
          <p class="setting-sub" style="margin:0">Informe seu número no formato internacional.</p>
          <input class="nox-input" style="max-width:300px" placeholder="+55 11 99999-9999" bind:value={tgPhone} />
          <div style="display:flex;gap:8px">
            <button class="btn btn-ghost" onclick={() => (tgStep = 'method')}>Voltar</button>
            <button class="btn btn-primary" disabled={!tgPhone.trim()} onclick={async () => {
              try {
                await invoke('telegram_send', { request: { '@type': 'setAuthenticationPhoneNumber', phone_number: tgPhone.trim() } });
                tgStatusMsg = 'Código solicitado via Telegram.';
                tgStep = 'code';
              } catch (e) { tgStatusMsg = String(e); }
            }}>Enviar código</button>
          </div>

        {:else if tgStep === 'code'}
          <p class="setting-sub" style="margin:0">Digite o código recebido no Telegram.</p>
          <input class="nox-input" style="max-width:220px" placeholder="Código numérico" bind:value={tgCode} />
          <div style="display:flex;gap:8px;flex-wrap:wrap">
            <button class="btn btn-ghost" onclick={() => (tgStep = 'phone')}>Voltar</button>
            <button class="btn btn-primary" disabled={!tgCode.trim()} onclick={async () => {
              try {
                await invoke('telegram_send', { request: { '@type': 'checkAuthenticationCode', code: tgCode.trim() } });
                tgStatusMsg = 'Código verificado.';
                tgStep = 'connected';
              } catch (e) { tgStatusMsg = String(e); }
            }}>Validar código</button>
            <button class="btn btn-tonal" onclick={() => (tgStep = '2fa')}>Minha conta exige senha 2FA</button>
          </div>

        {:else if tgStep === '2fa'}
          <p class="setting-sub" style="margin:0">Informe sua senha de verificação em duas etapas (2FA).</p>
          <input class="nox-input" style="max-width:300px" type="password" placeholder="Senha 2FA" bind:value={tgPassword} />
          <div style="display:flex;gap:8px">
            <button class="btn btn-ghost" onclick={() => (tgStep = 'code')}>Voltar</button>
            <button class="btn btn-primary" disabled={!tgPassword} onclick={async () => {
              try {
                await invoke('telegram_send', { request: { '@type': 'checkAuthenticationPassword', password: tgPassword } });
                tgStatusMsg = 'Senha 2FA enviada.';
                tgStep = 'connected';
              } catch (e) { tgStatusMsg = String(e); }
            }}>Confirmar 2FA</button>
          </div>

        {:else if tgStep === 'connected'}
          <p class="setting-sub" style="margin:0">Configure o modo padrão de envio para Telegram Nuvem.</p>
          <select class="nox-select" style="max-width:320px" bind:value={tgUploadMode}>
            <option value="original">Upload: Original</option>
            <option value="translated">Upload: Traduzido</option>
            <option value="both">Upload: Ambos</option>
            <option value="translatedWhenAuto">Upload: Traduzido quando Auto</option>
          </select>
          <div style="display:flex;gap:8px">
            <button class="btn btn-tonal" onclick={() => (tgStep = 'overview')}>Voltar ao início</button>
          </div>
        {/if}

        {#if tgStatusMsg}
          <div style="font-size:0.86rem;color:var(--accent)">{tgStatusMsg}</div>
        {/if}
      </div>

    {:else if category === 'translation'}
      <div class="surface-card settings-section-card">
        <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap">
          <div style="font-weight:700">Ultra OCR (PP-OCRv6 local)</div>
          <button class="btn btn-tonal btn-sm" onclick={async () => { ocrProbe = await invoke('ocr_probe'); }}>
            Verificar PP-OCRv6
          </button>
        </div>
        {#if ocrProbe}
          <div class="surface-card" style="padding:10px;border-color:{ocrProbe.ready ? 'var(--ok)' : 'var(--err)'}">
            <strong>{ocrProbe.backend}</strong>
            <div class="setting-sub">{ocrProbe.detail}</div>
          </div>
        {/if}
        <div class="pref-divider"></div>
        <div style="font-weight:700">Provedor de tradução</div>
        <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center">
          <select class="nox-select" bind:value={trApiProvider}>
            {#each aiProviders as p}
              <option value={p.id}>{p.name}</option>
            {/each}
            {#if aiProviders.length === 0}
              <option value="openai">OpenAI</option>
              <option value="openrouter">OpenRouter</option>
              <option value="gemini">Google Gemini</option>
              <option value="anthropic">Anthropic</option>
            {/if}
          </select>
          <input class="nox-input" type="password" placeholder="API Key (salva localmente no cofre seguro)" bind:value={trApiKeyInput} style="flex:1;min-width:200px" />
          <button class="btn btn-primary btn-sm" onclick={async () => {
            if (!trApiKeyInput.trim()) return;
            await invoke('save_api_secret', { key: `tr_${trApiProvider}_key`, value: trApiKeyInput.trim() });
            trApiKeyInput = '';
            onNotify(`Chave salva localmente para ${trApiProvider}.`);
          }}>Salvar chave</button>
        </div>
        <div>
          <div class="setting-sub" style="margin-bottom:4px">Glossário de termos (JSON)</div>
          <textarea class="nox-textarea" rows="2" bind:value={trGlossaryJson}></textarea>
        </div>
        <div class="pref-divider"></div>
        <div style="font-weight:700">{t.smartLangTitle}</div>
        <textarea class="nox-textarea" rows="3" bind:value={sampleLangText}></textarea>
        <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
          <select class="nox-select" bind:value={targetLangCode}>
            {#each LOCALE_LIST as loc}
              <option value={loc.code}>{loc.label}</option>
            {/each}
          </select>
          <button class="btn btn-primary" onclick={async () => {
            langVerdict = await invoke('detect_language_smart', { sampleText: sampleLangText, targetLang: targetLangCode });
          }}>
            <Icon name="translate" size={16} /> <span>{t.smartLangCheck}</span>
          </button>
        </div>
        {#if langVerdict}
          {@const skipped = langVerdict.decision === 'SKIPPED_SAME_LANGUAGE'}
          <div class="surface-card" style="padding:12px;border-color:{skipped ? 'var(--ok)' : 'var(--accent)'}">
            <strong>{skipped ? t.skippedSameLang : t.shouldTranslate}</strong>
            <div class="setting-sub" style="margin-top:4px">
              Idioma detectado: {langVerdict.detectedLang} (confiança {Math.round((langVerdict.confidence ?? 0) * 100)}%)
            </div>
          </div>
        {/if}
      </div>

    {:else if category === 'tracking'}
      <div class="surface-card settings-section-card">
        <p class="setting-sub" style="margin:0">
          Conecte suas contas de rastreamento para sincronizar progresso entre suas obras. Credenciais são armazenadas exclusivamente no cofre local.
        </p>
        {#each TRACKER_SERVICES as svc (svc.id)}
          {@const acc = trackerFor(svc.id)}
          <div class="chapter-row">
            <div>
              <strong>{svc.name}</strong>
              <div class="setting-sub">{svc.desc}{acc?.connected ? ` • Conectado${acc.username ? ` como ${acc.username}` : ''}` : ''}</div>
            </div>
            <div style="display:flex;gap:6px">
              {#if acc?.connected}
                <button class="btn btn-danger btn-sm" onclick={async () => {
                  await invoke('disconnect_tracker_account', { serviceId: svc.id });
                  await loadTrackers();
                  onNotify(`${svc.name} desconectado.`);
                }}>Desconectar</button>
              {:else}
                <button class="btn btn-primary btn-sm" onclick={() => (editingTracker = { id: svc.id, name: svc.name, username: '', token: '' })}>Conectar</button>
              {/if}
            </div>
          </div>
        {/each}
        {#if editingTracker}
          <div class="surface-card" style="padding:14px;border-color:var(--accent);display:flex;flex-direction:column;gap:10px">
            <strong>Conectar {editingTracker.name}</strong>
            <input class="nox-input" placeholder="Usuário / perfil" bind:value={editingTracker.username} />
            <input class="nox-input" type="password" placeholder="Token OAuth / API (opcional para vínculo local)" bind:value={editingTracker.token} />
            <div style="display:flex;gap:8px;justify-content:flex-end">
              <button class="btn btn-ghost btn-sm" onclick={() => (editingTracker = null)}>Cancelar</button>
              <button class="btn btn-accent btn-sm" onclick={async () => {
                if (!editingTracker) return;
                await invoke('save_tracker_account', {
                  serviceId: editingTracker.id,
                  serviceName: editingTracker.name,
                  username: editingTracker.username,
                  token: editingTracker.token || null,
                });
                onNotify(`${editingTracker.name} conectado localmente!`);
                editingTracker = null;
                await loadTrackers();
              }}>Salvar</button>
            </div>
          </div>
        {/if}
      </div>

    {:else if category === 'discord'}
      <div class="surface-card settings-section-card">
        <div class="setting-toggle-row">
          <div>
            <span>{t.nsfwShield}</span>
            <div class="setting-sub">Oculta título e capa no Discord Rich Presence ao ler ou assistir obras +18.</div>
          </div>
          <button aria-label={t.nsfwShield} class="nox-switch" class:on={discordShieldNsfw} onclick={() => onDiscordShieldChange(!discordShieldNsfw)}></button>
        </div>
      </div>

    {:else if category === 'browse'}
      <div class="surface-card settings-section-card">
        <div class="setting-toggle-row">
          <div>
            <span>{t.showNsfw}</span>
            <div class="setting-sub">Exibe extensões marcadas como +18 em Explorar e na instalação em massa.</div>
          </div>
          <button aria-label={t.showNsfw} class="nox-switch" class:on={showNsfw} onclick={() => onShowNsfwChange(!showNsfw)}></button>
        </div>
        <div class="pref-divider"></div>
        <div class="setting-toggle-row">
          <div>
            <span>Verificar atualizações de extensões automaticamente</span>
            <div class="setting-sub">Compara versões instaladas com os repositórios ativos e exibe avisos sem interromper sua leitura.</div>
          </div>
          <button aria-label="Auto-verificar atualizações de extensões" class="nox-switch" class:on={autoCheckExtUpdates} onclick={() => onAutoCheckExtUpdatesChange(!autoCheckExtUpdates)}></button>
        </div>
        <div style="display:flex;justify-content:flex-start">
          <button class="btn btn-tonal btn-sm" onclick={onCheckExtUpdatesNow}>
            <Icon name="refresh" size={15} /> <span>Verificar atualizações de extensões agora</span>
          </button>
        </div>
      </div>

    {:else if category === 'data'}
      <div class="surface-card settings-section-card">
        <StoragePanel
          status={storageStatus}
          indexed={indexedDownloads}
          onRefresh={onRefreshStorage}
          onOpenOffline={onOpenOffline}
          onNotify={onNotify}
        />
        <div class="pref-divider"></div>
        <div>
          <h3 style="margin:0 0 4px">{t.backup}</h3>
          <p class="setting-sub" style="margin:0">Compatível com backups .tachibk do Project Nox Android.</p>
        </div>
      </div>

    {:else if category === 'security'}
      <div class="surface-card settings-section-card">
        <div><strong>Isolamento de extensões:</strong> {bridgeInfo?.sandboxAvailable ? 'Ativo (fail-closed)' : 'Indisponível'}</div>
        <div class="setting-sub">Credenciais, tokens e chaves do Nox Sync ficam separados fora da pasta pública de downloads.</div>
      </div>

    {:else if category === 'advanced'}
      <div class="surface-card settings-section-card">
        <div><strong>Versão:</strong> Project Nox v{appInfo?.version ?? '0.4.1'}</div>
        <div><strong>Isolamento de extensões:</strong> {bridgeInfo?.sandboxAvailable ? 'Ativo (fail-closed)' : 'Indisponível'}</div>
        <div><strong>Workers ativos:</strong> {bridgeInfo?.activeWorkers?.length ?? 0}</div>
        <div class="pref-divider"></div>
        <div>
          <strong>Keiyoushi Runtime</strong>
          <div style="font-size:0.84rem;color:var(--ok);margin-top:2px">Integrado ao Project Nox • Status: Funcionando corretamente</div>
          <div class="setting-sub">
            Versão: {keiyoushiInfo?.versionName ?? '1.0.0-embedded-nox'} • Módulo: {keiyoushiInfo?.module ?? 'webviewpatch (api 1-2)'} • Licença: Apache-2.0
          </div>
        </div>
        <div class="pref-divider"></div>
        <div>
          <strong>Atualizações do aplicativo</strong>
          <div style="display:flex;gap:8px;margin-top:8px;flex-wrap:wrap">
            <input class="nox-input" style="flex:1;min-width:220px" placeholder="URL do manifesto (latest.json)" bind:value={updateManifestUrl} />
            <button class="btn btn-primary btn-sm" onclick={async () => {
              try {
                updateResult = await invoke('check_for_updates', { manifestUrl: updateManifestUrl.trim(), allowPrerelease: false });
              } catch (e) { onNotify(typeof e === 'string' ? e : 'Erro verificando atualização.', 'err'); }
            }}>{t.checkUpdates}</button>
          </div>
          {#if updateResult}
            <div class="surface-card" style="padding:12px;margin-top:8px;display:flex;flex-direction:column;gap:8px">
              <strong>{updateResult.status}</strong>
              {#if updateResult.notes}<p class="setting-sub" style="margin:0">{updateResult.notes}</p>{/if}
              {#if updateResult.updateAvailable}
                <input class="nox-input" placeholder="Chave pública Ed25519 (base64)" bind:value={updatePubkeyB64} />
                <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap">
                  <button class="btn btn-accent btn-sm" disabled={updateBusy || !updatePubkeyB64.trim()} onclick={async () => {
                    updateBusy = true; updateProgressPct = 5;
                    try {
                      updateApplied = await invoke('download_and_apply_update', {
                        manifestUrl: updateManifestUrl.trim(),
                        pubkeyB64: updatePubkeyB64.trim(),
                        allowPrerelease: false,
                        targetOverride: null,
                      });
                      updateProgressPct = 100;
                      onNotify(`Atualização aplicada (${updateApplied.newVersion}). Reinicie para usar!`);
                    } catch (e) { onNotify(typeof e === 'string' ? e : 'Falha aplicando atualização.', 'err'); }
                    finally { updateBusy = false; }
                  }}>Baixar e aplicar atualização</button>
                  {#if updateBusy}
                    <button class="btn btn-danger btn-sm" onclick={() => invoke('cancel_update_download').catch(() => {})}>Cancelar</button>
                  {/if}
                </div>
                {#if updateBusy || updateProgressPct > 0}
                  <div style="height:6px;background:rgba(255,255,255,0.1);border-radius:4px;overflow:hidden">
                    <div style="height:100%;width:{updateProgressPct}%;background:var(--accent);transition:width 150ms ease"></div>
                  </div>
                {/if}
              {/if}
            </div>
          {/if}
          {#if updateApplied}
            <div class="surface-card" style="padding:12px;margin-top:8px;border-color:var(--ok);display:flex;justify-content:space-between;align-items:center;gap:10px">
              <strong>Atualização instalada: v{updateApplied.newVersion}</strong>
              <button class="btn btn-primary btn-sm" onclick={() => invoke('relaunch_after_update').catch(() => {})}>Reiniciar agora</button>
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
      </div>

    {:else if category === 'about'}
      <div class="more-header">
        <img src="/nox-logo.png" alt="Project Nox" class="more-logo" />
        <div style="font-size:20px;font-weight:800">Project Nox Desktop</div>
        <span class="more-ver-pill">v{appInfo?.version ?? '0.4.1'}</span>
        <p style="max-width:480px;text-align:center;color:var(--text-dim);font-size:14px">
          Leitor e gerenciador unificado de Mangás, Animes e Light Novels para Linux e Windows.
        </p>
        <button class="btn btn-accent" onclick={onOpenSupport}>
          <Icon name="support" size={16} /> <span>{t.support}</span>
        </button>
      </div>
    {/if}
  {/if}
</div>

<style>
  .settings-shell {
    width: 100%;
    max-width: 860px;
    margin: 0 auto;
    display: flex;
    flex-direction: column;
    gap: 14px;
  }
  .settings-search-row {
    display: flex;
    justify-content: center;
    width: 100%;
  }
  .settings-list-card {
    width: 100%;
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
