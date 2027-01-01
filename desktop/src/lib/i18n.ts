import type { LocaleCode } from './types';

export interface Strings {
  dir: 'ltr' | 'rtl';
  library: string;
  updates: string;
  history: string;
  browse: string;
  more: string;
  mainNav?: string;
  moreQuickModes?: string;
  moreManagement?: string;
  moreSettingsInfo?: string;
  recents: string;
  manga: string;
  anime: string;
  novel: string;
  streaming: string;
  sources: string;
  extensions: string;
  addons: string;
  migrate: string;
  feed: string;
  search: string;
  searchSources: string;
  searchExtensions: string;
  filter: string;
  manageRepos: string;
  extensionStore: string;
  addRepo: string;
  batchInstall: string;
  batchUninstall: string;
  batchInstallTitle: string;
  batchInstallConfirm: string;
  installed: string;
  available: string;
  install: string;
  uninstall: string;
  update: string;
  refresh: string;
  cancel: string;
  save: string;
  close: string;
  remove: string;
  allEnabledLangs: string;
  showNsfw: string;
  noReposTitle: string;
  noReposDesc: string;
  noLibraryTitle: string;
  noLibraryDesc: string;
  noHistoryTitle: string;
  noUpdatesTitle: string;
  noSourcesTitle: string;
  noSourcesDesc: string;
  continueReading: string;
  favorite: string;
  inLibrary: string;
  chapters: string;
  episodes: string;
  synopsis: string;
  showMore: string;
  showLess: string;
  syncTitle: string;
  syncSubtitle: string;
  downloads: string;
  categories: string;
  stats: string;
  localFolder: string;
  telegram: string;
  translation: string;
  backup: string;
  settings: string;
  support: string;
  supportSubtitle: string;
  about: string;
  appearance: string;
  theme: string;
  layout: string;
  language: string;
  obsidianPurple: string;
  amoledBlack: string;
  lightTheme: string;
  hideDuplicates: string;
  diagnostics: string;
  checkUpdates: string;
  pairCode: string;
  renewCode: string;
  scanLan: string;
  pairedDevices: string;
  noPairedDevices: string;
  revoke: string;
  smartLangTitle: string;
  smartLangCheck: string;
  skippedSameLang: string;
  shouldTranslate: string;
  externalReposTitle: string;
  externalReposHint: string;
  playerTitle: string;
  playerEmpty: string;
  playerOpen: string;
  audioTrack: string;
  subtitleTrack: string;
  speed: string;
  volume: string;
  fullscreen: string;
  nsfwShield: string;
  allLanguages: string;
  selectedLanguages: string;
  extensionsCount: string;
  loading: string;
  emptyExtensionsMatch: string;
  // R19-C02 Appearance localization
  apLayoutStyle: string;
  apThemeMode: string;
  apThemeModeSub: string;
  apDark: string;
  apPureBlack: string;
  apPureBlackSub: string;
  apThemePalettes: string;
  apFilterPalette: string;
  apColorCustomization: string;
  apColorIndependent: string;
  apColorIndependentSub: string;
  apRestoreColors: string;
  apPrimaryColor: string;
  apSecondaryColor: string;
  apApply: string;
  apThemeDefault: string;
  apPreview: string;
  apBgAnimated: string;
  apBgStatic: string;
  apCustomBgAndImage: string;
  apCustomBg: string;
  apCustomBgActive: string;
  apCustomBgHint: string;
  apChooseImageGif: string;
  apReplaceImage: string;
  apUseSavedGif: string;
  apUseSavedImage: string;
  apRestoreDefault: string;
  apBgOverlayOpacity: string;
  apBgOverlayOpacitySub: string;
  apBgBlur: string;
  apBgBlurSub: string;
  apBgAnimations: string;
  apBgAnimationsSub: string;
  apBgAnimMode: string;
  apBgEffects: string;
  apEffectIntensity: string;
  apEffectOff: string;
  apEffectSnow: string;
  apEffectSakura: string;
  apEffectAurora: string;
  apEffectFireflies: string;
  apEffectRain: string;
  apEffectShootingStars: string;
  apEffectEmbers: string;
  apEffectFireworks: string;
  apLevelLow: string;
  apLevelMedium: string;
  apLevelHigh: string;
  apModeDisabled: string;
  apModeReduced: string;
  apModeFull: string;
  apDisplaySection: string;
  apAppLanguage: string;
  apUiScale: string;
  apRestoreNoxDefaults: string;
  apRestore: string;
  apDetailAndAmbient: string;
  apLayoutDescNox: string;
  apLayoutDescYokai: string;
  apLayoutDescTadami: string;
  apLayoutDescKomikku: string;
  apLayoutDescMihon: string;
  apBgNameCosmic: string;
  apBgNameAmoledStars: string;
  apBgNameAurora: string;
  apBgNamePetalStorm: string;
  apBgNameNeonOrbit: string;
  apBgNameTrinity: string;
  apBgNameDeepSpace: string;
  apBgNameShadowRealm: string;
  apBgNameEventHorizon: string;
  apBgNameVoidRed: string;
  apBgNameInkWater: string;
  apBgNameSolid: string;
  apBgNameLattice: string;
  apBgNameNebula: string;
  apBgNameGoldEclipse: string;
  apBgNameAmethyst: string;
  apBgNameMidnightPrism: string;
  apPrimaryDesc: string;
  apSecondaryDesc: string;
  apDefaultSuffix: string;
  apActiveBgLabel: string;
  apPvBtnPrimary: string;
  apPvBtnSecondary: string;
  apPvChip: string;
  apPvSection: string;
  apWcagPrimaryBg: string;
  apWcagSecondaryBg: string;
  apWcagPrimaryBtn: string;
  apWcagSecondaryBtn: string;
  apWcagAlert: string;
  apInvalidHex: string;
  apColorsRestored: string;
  apSavedBgNotFound: string;
  apCustomBgApplied: string;
  apCustomGifApplied: string;
  apCustomBgRemoved: string;
  apSavedGifMeta: string;
  apSavedStaticMeta: string;
  apConfigured: string;
  apNone: string;
  apGifScrollNote: string;
  apEffectPauseNote: string;
  apPerfSection: string;
  apNavVisSection: string;
  apRestoreNoxSub: string;
  setAllCategories: string;
  setSearchPlaceholder: string;
  setNoResults: string;
  setGrpPersonalization: string;
  setGrpContent: string;
  setGrpServices: string;
  setGrpSystem: string;
  setCatAppearance: string;
  setCatAppearanceSub: string;
  setCatPerformance: string;
  setCatPerformanceSub: string;
  setCatProfile: string;
  setCatProfileSub: string;
  setCatLibrary: string;
  setCatLibrarySub: string;
  setCatReader: string;
  setCatReaderSub: string;
  setCatPlayer: string;
  setCatPlayerSub: string;
  setCatDownloads: string;
  setCatDownloadsSub: string;
  setCatBrowse: string;
  setCatBrowseSub: string;
  setCatTelegram: string;
  setCatTelegramSub: string;
  setCatTranslation: string;
  setCatTranslationSub: string;
  setCatTracking: string;
  setCatTrackingSub: string;
  setCatDiscord: string;
  setCatDiscordSub: string;
  setCatDebrid: string;
  setCatDebridSub: string;
  setCatData: string;
  setCatDataSub: string;
  setCatSync: string;
  setCatSyncSub: string;
  setCatSecurity: string;
  setCatSecuritySub: string;
  setCatAdvanced: string;
  setCatAdvancedSub: string;
  setCatAbout: string;
}

const ptBR: Strings = {
  dir: 'ltr',
  library: 'Biblioteca',
  updates: 'Atualizações',
  history: 'Histórico',
  browse: 'Navegar',
  more: 'Mais',
  recents: 'Recentes',
  manga: 'Mangá',
  anime: 'Anime',
  novel: 'Light Novel',
  streaming: 'Streaming',
  sources: 'Fontes',
  extensions: 'Extensões',
  addons: 'Extensões',
  migrate: 'Migrar',
  feed: 'Feed',
  search: 'Pesquisar...',
  searchSources: 'Pesquisar fontes',
  searchExtensions: 'Pesquisar extensões',
  filter: 'Filtrar',
  manageRepos: 'Gerenciar repositórios',
  extensionStore: 'Loja de extensões',
  addRepo: 'Adicionar repositório',
  batchInstall: 'Instalar todas',
  batchUninstall: 'Desinstalar todas',
  batchInstallTitle: 'Instalar extensões por idioma',
  batchInstallConfirm: 'Instalar selecionadas',
  installed: 'Instaladas',
  available: 'Disponíveis',
  install: 'Instalar',
  uninstall: 'Remover',
  update: 'Atualizar',
  refresh: 'Atualizar lista',
  cancel: 'Cancelar',
  save: 'Salvar',
  close: 'Fechar',
  remove: 'Excluir',
  allEnabledLangs: 'Todos os idiomas habilitados',
  showNsfw: 'Exibir conteúdo adulto (+18)',
  noReposTitle: 'Nenhum repositório adicionado',
  noReposDesc: 'Adicione um repositório de extensões compatível para visualizar e instalar fontes.',
  noLibraryTitle: 'Sua biblioteca está vazia',
  noLibraryDesc: 'Explore fontes ou abra sua pasta local para adicionar obras.',
  noHistoryTitle: 'Sem histórico recente',
  noUpdatesTitle: 'Nenhuma atualização pendente',
  noSourcesTitle: 'Nenhuma fonte instalada',
  noSourcesDesc: 'Instale uma extensão na aba Extensões para começar a ler ou assistir.',
  continueReading: 'Continuar',
  favorite: 'Adicionar à biblioteca',
  inLibrary: 'Na biblioteca',
  chapters: 'Capítulos',
  episodes: 'Episódios',
  synopsis: 'Sinopse',
  showMore: 'Ver mais',
  showLess: 'Ver menos',
  syncTitle: 'Sincronização',
  syncSubtitle: 'Sincronização local automática na sua rede',
  downloads: 'Fila de downloads',
  categories: 'Categorias',
  stats: 'Estatísticas',
  localFolder: 'Pasta local',
  telegram: 'Telegram Nuvem',
  translation: 'Ultra OCR e Tradução',
  backup: 'Backup e restauração',
  settings: 'Configurações',
  support: 'Apoiar o projeto',
  supportSubtitle: 'Contribua via LivePix oficial do Project Nox',
  about: 'Sobre',
  appearance: 'Aparência',
  theme: 'Tema',
  layout: 'Layout da interface',
  language: 'Idioma',
  obsidianPurple: 'Roxo Obsidiana',
  amoledBlack: 'Preto AMOLED',
  lightTheme: 'Claro',
  hideDuplicates: 'Ignorar obras duplicadas ao adicionar',
  diagnostics: 'Avançado e Diagnóstico',
  checkUpdates: 'Verificar atualizações',
  pairCode: 'Código de pareamento',
  renewCode: 'Gerar novo código',
  scanLan: 'Buscar na rede',
  pairedDevices: 'Dispositivos pareados',
  noPairedDevices: 'Nenhum dispositivo pareado ainda.',
  revoke: 'Revogar',
  smartLangTitle: 'Detecção inteligente de idioma',
  smartLangCheck: 'Analisar amostra',
  skippedSameLang: 'Já está no idioma de destino (tradução dispensada)',
  shouldTranslate: 'Idioma diferente detectado (tradução necessária)',
  externalReposTitle: 'Repositórios audiovisuais (Stremio, Nuvio, CloudStream)',
  externalReposHint: 'Cole a URL de um manifesto Stremio, repositório Nuvio JS ou CloudStream.',
  playerTitle: 'Player de vídeo',
  playerEmpty: 'Selecione um episódio ou abra um arquivo/link de vídeo',
  playerOpen: 'Reproduzir',
  audioTrack: 'Áudio',
  subtitleTrack: 'Legendas',
  speed: 'Velocidade',
  volume: 'Volume',
  fullscreen: 'Tela cheia',
  nsfwShield: 'Ocultar títulos sensíveis no Discord',
  allLanguages: 'Todos os idiomas',
  selectedLanguages: 'Idiomas ativos',
  extensionsCount: 'extensões',
  loading: 'Carregando...',
  emptyExtensionsMatch: 'Nenhuma extensão encontrada para os filtros atuais.',
  apLayoutStyle: 'Estilo de layout',
  apThemeMode: 'Modo do tema',
  apThemeModeSub: 'Claro, escuro ou preto puro AMOLED',
  apDark: 'Escuro',
  apPureBlack: 'Preto puro no modo escuro',
  apPureBlackSub: 'Fundo totalmente preto para máximo contraste',
  apThemePalettes: 'Paletas de tema',
  apFilterPalette: 'Filtrar paleta...',
  apColorCustomization: 'Personalização de cores',
  apColorIndependent: 'Cores independentes da interface',
  apColorIndependentSub: 'Escolha a cor principal e a cor secundária separadamente, com validação hexadecimal e contraste WCAG em tempo real.',
  apRestoreColors: 'Restaurar cores padrão',
  apPrimaryColor: 'COR PRINCIPAL',
  apSecondaryColor: 'COR SECUNDÁRIA',
  apApply: 'Aplicar',
  apThemeDefault: 'Padrão do tema',
  apPreview: 'PRÉ-VISUALIZAÇÃO',
  apBgAnimated: 'Fundo do aplicativo — Animados',
  apBgStatic: 'Fundo do aplicativo — Estáticos',
  apCustomBgAndImage: 'Fundo personalizado e configurações da imagem',
  apCustomBg: 'Fundo personalizado',
  apCustomBgActive: 'Imagem personalizada ativa',
  apCustomBgHint: 'Escolha uma imagem PNG, JPEG, WebP ou GIF (máx. 24 MB)',
  apChooseImageGif: 'Escolher imagem / GIF',
  apReplaceImage: 'Substituir',
  apUseSavedGif: 'Usar GIF salvo',
  apUseSavedImage: 'Usar imagem salva',
  apRestoreDefault: 'Restaurar padrão',
  apBgOverlayOpacity: 'Opacidade da camada do fundo',
  apBgOverlayOpacitySub: 'Véu escuro no tema escuro/AMOLED e claro no tema claro (0% = sem camada)',
  apBgBlur: 'Desfoque da imagem de fundo',
  apBgBlurSub: 'Suaviza detalhes da imagem personalizada (0 = nítido)',
  apBgAnimations: 'Animações e partículas do fundo',
  apBgAnimationsSub: 'Pequenos flocos brancos com pausa automática quando oculto',
  apBgAnimMode: 'Modo de animação de fundo',
  apBgEffects: 'Efeitos de fundo',
  apEffectIntensity: 'Intensidade do efeito',
  apEffectOff: 'Desativado',
  apEffectSnow: 'Neve',
  apEffectSakura: 'Sakura',
  apEffectAurora: 'Aurora',
  apEffectFireflies: 'Vagalumes',
  apEffectRain: 'Chuva',
  apEffectShootingStars: 'Estrelas cadentes',
  apEffectEmbers: 'Brasas',
  apEffectFireworks: 'Fogos',
  apLevelLow: 'Baixa',
  apLevelMedium: 'Média',
  apLevelHigh: 'Alta',
  apModeDisabled: 'Desativado',
  apModeReduced: 'Reduzido',
  apModeFull: 'Completo',
  apDisplaySection: 'Exibição',
  apAppLanguage: 'Idioma do aplicativo',
  apUiScale: 'Escala da interface',
  apRestoreNoxDefaults: 'Restaurar padrões Nox',
  apRestore: 'Restaurar',
  apDetailAndAmbient: 'Página de detalhes e Nox Ambient',
  apLayoutDescNox: 'Identidade Obsidian com barra flutuante e destaque editorial',
  apLayoutDescYokai: 'Compacto e direto, histórico integrado',
  apLayoutDescTadami: 'Clássico multi-mídia com capa lateral na obra',
  apLayoutDescKomikku: 'Cabeçalho editorial e badges visuais ampliados',
  apLayoutDescMihon: 'Minimalista fiel ao Material 3 original',
  apBgNameCosmic: 'Nox Cósmico',
  apBgNameAmoledStars: 'Estrelas AMOLED',
  apBgNameAurora: 'Aurora',
  apBgNamePetalStorm: 'Tempestade de Pétalas',
  apBgNameNeonOrbit: 'Órbita Neon',
  apBgNameTrinity: 'Constelação da Trindade',
  apBgNameDeepSpace: 'Arquivo do Espaço Profundo',
  apBgNameShadowRealm: 'Reino das Sombras',
  apBgNameEventHorizon: 'Horizonte de Eventos',
  apBgNameVoidRed: 'Void Red',
  apBgNameInkWater: 'Tinta e Água',
  apBgNameSolid: 'Sólido (padrão do tema)',
  apBgNameLattice: 'Cidadela em Grade',
  apBgNameNebula: 'Nebulosa Obsidiana',
  apBgNameGoldEclipse: 'Eclipse Dourado',
  apBgNameAmethyst: 'Horizonte Ametista',
  apBgNameMidnightPrism: 'Prisma da Meia-Noite',
  apPrimaryDesc: 'Botões principais, seleções, switches ativos e contornos estruturais',
  apSecondaryDesc: 'Badges, indicadores ativos, títulos de seção e realces de foco',
  apDefaultSuffix: 'Padrão',
  apActiveBgLabel: 'Fundo ativo',
  apPvBtnPrimary: 'Botão principal',
  apPvBtnSecondary: 'Destaque secundário',
  apPvChip: 'Aba ativa',
  apPvSection: 'SEÇÃO EXEMPLO',
  apWcagPrimaryBg: 'Principal vs fundo',
  apWcagSecondaryBg: 'Secundária vs fundo',
  apWcagPrimaryBtn: 'Texto botão principal',
  apWcagSecondaryBtn: 'Texto destaque',
  apWcagAlert: 'Atenção: uma ou mais cores escolhidas têm contraste abaixo de 3.0:1 em relação ao fundo atual.',
  apInvalidHex: 'Informe um código hexadecimal válido (#RRGGBB ou #RGB).',
  apColorsRestored: 'Cores padrão restauradas.',
  apSavedBgNotFound: 'Arquivo de fundo salvo não encontrado.',
  apCustomBgApplied: 'Imagem de fundo personalizada aplicada.',
  apCustomGifApplied: 'GIF personalizado aplicado (animação mantida durante rolagem).',
  apCustomBgRemoved: 'Fundo personalizado removido. Restaurado Nox Cósmico.',
  apSavedGifMeta: 'GIF salvo',
  apSavedStaticMeta: 'Imagem estática salva',
  apConfigured: 'configurado',
  apNone: 'nenhum',
  apGifScrollNote: 'GIFs personalizados permanecem animados suavemente durante rolagem',
  apEffectPauseNote: 'Pausa automaticamente em leitores, player, janela oculta e movimento reduzido',
  apPerfSection: 'Aparência e desempenho',
  apNavVisSection: 'Navegação e visibilidade',
  apRestoreNoxSub: 'Volta para Obsidian Purple + AMOLED #000000 + Nox Cósmico',
  setAllCategories: 'Todas as categorias',
  setSearchPlaceholder: 'Pesquisar nas configurações...',
  setNoResults: 'Nenhuma configuração encontrada.',
  setGrpPersonalization: 'Personalização',
  setGrpContent: 'Conteúdo',
  setGrpServices: 'Serviços',
  setGrpSystem: 'Sistema',
  setCatAppearance: 'Aparência',
  setCatAppearanceSub: 'Tema AMOLED, Liquid Glass, efeitos, layout e escala',
  setCatPerformance: 'Desempenho',
  setCatPerformanceSub: 'Escala automática, animações e aceleração gráfica',
  setCatProfile: 'Perfil',
  setCatProfileSub: 'Personalize seu perfil, nível e conquistas',
  setCatLibrary: 'Biblioteca',
  setCatLibrarySub: 'Duplicatas, categorias e atualização',
  setCatReader: 'Leitor',
  setCatReaderSub: 'Modos de leitura, direção e ajuste de página',
  setCatPlayer: 'Player',
  setCatPlayerSub: 'Preferências de vídeo, legendas, áudio e atalhos',
  setCatDownloads: 'Downloads',
  setCatDownloadsSub: 'Formato CBZ, filas e organização de arquivos',
  setCatBrowse: 'Navegar',
  setCatBrowseSub: 'Fontes, extensões, filtro +18 e atualizações automáticas',
  setCatTelegram: 'Telegram',
  setCatTelegramSub: 'Backup em nuvem e fontes Telegram',
  setCatTranslation: 'Traduções e OCR',
  setCatTranslationSub: 'OCR local, provedores IA, glossário e detecção de idioma',
  setCatTracking: 'Rastreamento',
  setCatTrackingSub: 'AniList, MyAnimeList, Kitsu e mais 12 serviços',
  setCatDiscord: 'Discord',
  setCatDiscordSub: 'Rich Presence e escudo de privacidade +18',
  setCatDebrid: 'Serviços Debrid',
  setCatDebridSub: 'TorBox, Real-Debrid, AllDebrid, Premiumize e Debrid-Link (opcional)',
  setCatData: 'Dados e armazenamento',
  setCatDataSub: 'Pastas, cache, migração e backups',
  setCatSync: 'Sincronização',
  setCatSyncSub: 'Sincronize biblioteca, histórico e progresso na rede local',
  setCatSecurity: 'Segurança e privacidade',
  setCatSecuritySub: 'Cofre local, modo anônimo e isolamento',
  setCatAdvanced: 'Avançado',
  setCatAdvancedSub: 'Atualizações do aplicativo e atalhos de teclado',
  setCatAbout: 'Sobre',
};

const en: Strings = {
  dir: 'ltr',
  library: 'Library',
  updates: 'Updates',
  history: 'History',
  browse: 'Browse',
  more: 'More',
  recents: 'Recents',
  manga: 'Manga',
  anime: 'Anime',
  novel: 'Light Novel',
  streaming: 'Streaming',
  sources: 'Sources',
  extensions: 'Extensions',
  addons: 'Addons & Plugins',
  migrate: 'Migrate',
  feed: 'Feed',
  search: 'Search...',
  searchSources: 'Search sources',
  searchExtensions: 'Search extensions',
  filter: 'Filter',
  manageRepos: 'Manage repositories',
  extensionStore: 'Extension store',
  addRepo: 'Add repository',
  batchInstall: 'Install all',
  batchUninstall: 'Uninstall all',
  batchInstallTitle: 'Install extensions by language',
  batchInstallConfirm: 'Install selected',
  installed: 'Installed',
  available: 'Available',
  install: 'Install',
  uninstall: 'Remove',
  update: 'Update',
  refresh: 'Refresh',
  cancel: 'Cancel',
  save: 'Save',
  close: 'Close',
  remove: 'Delete',
  allEnabledLangs: 'All enabled languages',
  showNsfw: 'Show adult content (+18)',
  noReposTitle: 'No repositories added',
  noReposDesc: 'Add a compatible extension repository to browse and install sources.',
  noLibraryTitle: 'Your library is empty',
  noLibraryDesc: 'Browse sources or open your local folder to add entries.',
  noHistoryTitle: 'No recent history',
  noUpdatesTitle: 'No pending updates',
  noSourcesTitle: 'No sources installed',
  noSourcesDesc: 'Install an extension in the Extensions tab to start reading or watching.',
  continueReading: 'Continue',
  favorite: 'Add to library',
  inLibrary: 'In library',
  chapters: 'Chapters',
  episodes: 'Episodes',
  synopsis: 'Synopsis',
  showMore: 'Show more',
  showLess: 'Show less',
  syncTitle: 'Synchronization',
  syncSubtitle: 'Automatic local network sync',
  downloads: 'Download queue',
  categories: 'Categories',
  stats: 'Statistics',
  localFolder: 'Local folder',
  telegram: 'Telegram Cloud',
  translation: 'Ultra OCR & Translation',
  backup: 'Backup & restore',
  settings: 'Settings',
  support: 'Support the project',
  supportSubtitle: 'Contribute via official Project Nox LivePix',
  about: 'About',
  appearance: 'Appearance',
  theme: 'Theme',
  layout: 'Interface layout',
  language: 'Language',
  obsidianPurple: 'Obsidian Purple',
  amoledBlack: 'AMOLED Black',
  lightTheme: 'Light',
  hideDuplicates: 'Skip duplicate entries when adding',
  diagnostics: 'Advanced & Diagnostics',
  checkUpdates: 'Check for updates',
  pairCode: 'Pairing code',
  renewCode: 'New code',
  scanLan: 'Scan network',
  pairedDevices: 'Paired devices',
  noPairedDevices: 'No paired devices yet.',
  revoke: 'Revoke',
  smartLangTitle: 'Smart language detection',
  smartLangCheck: 'Analyze sample',
  skippedSameLang: 'Already in target language (skipped)',
  shouldTranslate: 'Different language detected (translation needed)',
  externalReposTitle: 'Video add-ons (Stremio, Nuvio, CloudStream)',
  externalReposHint: 'Paste a Stremio manifest URL, Nuvio JS repo, or CloudStream repo.',
  playerTitle: 'Video player',
  playerEmpty: 'Select an episode or open a video file/stream URL',
  playerOpen: 'Play',
  audioTrack: 'Audio',
  subtitleTrack: 'Subtitles',
  speed: 'Speed',
  volume: 'Volume',
  fullscreen: 'Fullscreen',
  nsfwShield: 'Hide sensitive titles on Discord',
  allLanguages: 'All languages',
  selectedLanguages: 'Active languages',
  extensionsCount: 'extensions',
  loading: 'Loading...',
  emptyExtensionsMatch: 'No extensions match the current filters.',
  apLayoutStyle: 'Layout style',
  apThemeMode: 'Theme mode',
  apThemeModeSub: 'Light, dark, or pure AMOLED black',
  apDark: 'Dark',
  apPureBlack: 'Pure black in dark mode',
  apPureBlackSub: 'True black background for maximum contrast',
  apThemePalettes: 'Theme palettes',
  apFilterPalette: 'Filter palette...',
  apColorCustomization: 'Color customization',
  apColorIndependent: 'Independent interface colors',
  apColorIndependentSub: 'Pick primary and secondary colors separately with hex validation and live WCAG contrast.',
  apRestoreColors: 'Restore default colors',
  apPrimaryColor: 'PRIMARY COLOR',
  apSecondaryColor: 'SECONDARY COLOR',
  apApply: 'Apply',
  apThemeDefault: 'Theme default',
  apPreview: 'PREVIEW',
  apBgAnimated: 'App background — Animated',
  apBgStatic: 'App background — Static',
  apCustomBgAndImage: 'Custom background & image settings',
  apCustomBg: 'Custom background',
  apCustomBgActive: 'Custom image active',
  apCustomBgHint: 'Choose a PNG, JPEG, WebP, or GIF image (max 24 MB)',
  apChooseImageGif: 'Choose image / GIF',
  apReplaceImage: 'Replace',
  apUseSavedGif: 'Use saved GIF',
  apUseSavedImage: 'Use saved image',
  apRestoreDefault: 'Restore default',
  apBgOverlayOpacity: 'Background overlay opacity',
  apBgOverlayOpacitySub: 'Dark veil in dark/AMOLED themes, light veil in light theme (0% = no overlay)',
  apBgBlur: 'Background image blur',
  apBgBlurSub: 'Soften custom image details (0 = sharp)',
  apBgAnimations: 'Background animations & particles',
  apBgAnimationsSub: 'Subtle white flakes with automatic pause when hidden',
  apBgAnimMode: 'Background animation mode',
  apBgEffects: 'Background effects',
  apEffectIntensity: 'Effect intensity',
  apEffectOff: 'Off',
  apEffectSnow: 'Snow',
  apEffectSakura: 'Sakura',
  apEffectAurora: 'Aurora',
  apEffectFireflies: 'Fireflies',
  apEffectRain: 'Rain',
  apEffectShootingStars: 'Shooting stars',
  apEffectEmbers: 'Embers',
  apEffectFireworks: 'Fireworks',
  apLevelLow: 'Low',
  apLevelMedium: 'Medium',
  apLevelHigh: 'High',
  apModeDisabled: 'Disabled',
  apModeReduced: 'Reduced',
  apModeFull: 'Full',
  apDisplaySection: 'Display',
  apAppLanguage: 'App language',
  apUiScale: 'Interface scale',
  apRestoreNoxDefaults: 'Restore Nox defaults',
  apRestore: 'Restore',
  apDetailAndAmbient: 'Work details page & Nox Ambient',
  apLayoutDescNox: 'Obsidian identity with floating bar and editorial highlights',
  apLayoutDescYokai: 'Compact and direct, with integrated history',
  apLayoutDescTadami: 'Classic multi-media with side cover on details',
  apLayoutDescKomikku: 'Editorial header and expanded visual badges',
  apLayoutDescMihon: 'Minimalist faithful to original Material 3',
  apBgNameCosmic: 'Nox Cosmic',
  apBgNameAmoledStars: 'AMOLED Stars',
  apBgNameAurora: 'Aurora',
  apBgNamePetalStorm: 'Petal Storm',
  apBgNameNeonOrbit: 'Neon Orbit',
  apBgNameTrinity: 'Trinity Constellation',
  apBgNameDeepSpace: 'Deep Space Archive',
  apBgNameShadowRealm: 'Shadow Realm',
  apBgNameEventHorizon: 'Event Horizon',
  apBgNameVoidRed: 'Void Red',
  apBgNameInkWater: 'Ink & Water',
  apBgNameSolid: 'Solid (theme default)',
  apBgNameLattice: 'Lattice Citadel',
  apBgNameNebula: 'Obsidian Nebula',
  apBgNameGoldEclipse: 'Gold Eclipse',
  apBgNameAmethyst: 'Amethyst Horizon',
  apBgNameMidnightPrism: 'Midnight Prism',
  apPrimaryDesc: 'Primary buttons, selections, active switches, and structural outlines',
  apSecondaryDesc: 'Badges, active indicators, section titles, and focus highlights',
  apDefaultSuffix: 'Default',
  apActiveBgLabel: 'Active background',
  apPvBtnPrimary: 'Primary button',
  apPvBtnSecondary: 'Secondary accent',
  apPvChip: 'Active tab',
  apPvSection: 'SAMPLE SECTION',
  apWcagPrimaryBg: 'Primary vs bg',
  apWcagSecondaryBg: 'Secondary vs bg',
  apWcagPrimaryBtn: 'Primary button text',
  apWcagSecondaryBtn: 'Accent text',
  apWcagAlert: 'Warning: one or more selected colors have contrast below 3.0:1 against the current background.',
  apInvalidHex: 'Enter a valid hex color (#RRGGBB or #RGB).',
  apColorsRestored: 'Default colors restored.',
  apSavedBgNotFound: 'Saved background file not found.',
  apCustomBgApplied: 'Custom background image applied.',
  apCustomGifApplied: 'Custom GIF applied (animation kept smooth while scrolling).',
  apCustomBgRemoved: 'Custom background removed. Nox Cosmic restored.',
  apSavedGifMeta: 'Saved GIF',
  apSavedStaticMeta: 'Saved static image',
  apConfigured: 'configured',
  apNone: 'none',
  apGifScrollNote: 'Custom GIFs stay smoothly animated while scrolling',
  apEffectPauseNote: 'Pauses automatically in readers, player, hidden window, and reduced motion',
  apPerfSection: 'Appearance & performance',
  apNavVisSection: 'Navigation & visibility',
  apRestoreNoxSub: 'Resets to Obsidian Purple + AMOLED #000000 + Nox Cosmic',
  setAllCategories: 'All categories',
  setSearchPlaceholder: 'Search settings...',
  setNoResults: 'No settings found.',
  setGrpPersonalization: 'Personalization',
  setGrpContent: 'Content',
  setGrpServices: 'Services',
  setGrpSystem: 'System',
  setCatAppearance: 'Appearance',
  setCatAppearanceSub: 'AMOLED theme, Liquid Glass, effects, layout, and scale',
  setCatPerformance: 'Performance',
  setCatPerformanceSub: 'Auto scale, animations, and hardware acceleration',
  setCatProfile: 'Profile',
  setCatProfileSub: 'Customize your profile, level, and achievements',
  setCatLibrary: 'Library',
  setCatLibrarySub: 'Duplicates, categories, and updates',
  setCatReader: 'Reader',
  setCatReaderSub: 'Reading modes, direction, and page scaling',
  setCatPlayer: 'Player',
  setCatPlayerSub: 'Video, subtitle, audio, and shortcut preferences',
  setCatDownloads: 'Downloads',
  setCatDownloadsSub: 'CBZ format, queues, and file organization',
  setCatBrowse: 'Browse',
  setCatBrowseSub: 'Sources, extensions, +18 filter, and auto-updates',
  setCatTelegram: 'Telegram',
  setCatTelegramSub: 'Cloud backup and Telegram sources',
  setCatTranslation: 'Translations & OCR',
  setCatTranslationSub: 'Local OCR, AI providers, glossary, and language detection',
  setCatTracking: 'Tracking',
  setCatTrackingSub: 'AniList, MyAnimeList, Kitsu, and 12 more services',
  setCatDiscord: 'Discord',
  setCatDiscordSub: 'Rich Presence and +18 privacy shield',
  setCatDebrid: 'Debrid Services',
  setCatDebridSub: 'TorBox, Real-Debrid, AllDebrid, Premiumize, and Debrid-Link (optional)',
  setCatData: 'Data & storage',
  setCatDataSub: 'Folders, cache, migration, and backups',
  setCatSync: 'Sync',
  setCatSyncSub: 'Sync library, history, and progress over LAN',
  setCatSecurity: 'Security & privacy',
  setCatSecuritySub: 'Local vault, incognito mode, and isolation',
  setCatAdvanced: 'Advanced',
  setCatAdvancedSub: 'App updates and keyboard shortcuts',
  setCatAbout: 'About',
};

export const LOCALES: Record<LocaleCode, Strings> = {
  'pt-BR': ptBR,
  en,
  pt: { ...ptBR, checkUpdates: 'Procurar atualizações', scanLan: 'Procurar na rede' },
  ar: {
    ...en,
    dir: 'rtl',
    library: 'المكتبة',
    updates: 'التحديثات',
    history: 'السجل',
    browse: 'استكشاف',
    more: 'المزيد',
    recents: 'الأخيرة',
    manga: 'مانغا',
    anime: 'أنمي',
    novel: 'رواية خفيفة',
    streaming: 'البث',
    sources: 'المصادر',
    extensions: 'الإضافات',
    addons: 'الإضافات والملحقات',
    migrate: 'نقل',
    feed: 'الخلاصة',
    search: 'بحث...',
    searchSources: 'البحث في المصادر',
    searchExtensions: 'البحث في الإضافات',
    manageRepos: 'إدارة المستودعات',
    extensionStore: 'متجر الإضافات',
    addRepo: 'إضافة مستودع',
    batchInstall: 'تثبيت الكل',
    batchUninstall: 'إزالة الكل',
    installed: 'مثبتة',
    available: 'متاحة',
    install: 'تثبيت',
    uninstall: 'إزالة',
    syncTitle: 'المزامنة',
    syncSubtitle: 'مزامنة محلية تلقائية عبر الشبكة',
    downloads: 'قائمة التنزيلات',
    categories: 'التصنيفات',
    stats: 'الإحصائيات',
    localFolder: 'المجلد المحلي',
    translation: 'الترجمة وOCR',
    settings: 'الإعدادات',
    support: 'ادعم المشروع',
    about: 'حول',
    theme: 'المظهر',
    layout: 'التخطيط',
    language: 'اللغة',
    noLibraryTitle: 'مكتبتك فارغة',
    noLibraryDesc: 'تصفح المصادر أو افتح المجلد المحلي لإضافة أعمال جديدة.',
    noHistoryTitle: 'لا يوجد سجل حديث',
    noUpdatesTitle: 'لا توجد تحديثات معلّقة',
    noSourcesTitle: 'لا توجد مصادر مثبتة',
    noSourcesDesc: 'ثبّت إضافة من تبويب الإضافات لبدء القراءة أو المشاهدة.',
    noReposTitle: 'لم تتم إضافة مستودعات',
    noReposDesc: 'أضف مستودع إضافات متوافقاً لعرض المصادر وتثبيتها.',
    emptyExtensionsMatch: 'لا توجد إضافات تطابق الفلاتر الحالية.',
    continueReading: 'متابعة',
    favorite: 'إضافة إلى المكتبة',
    inLibrary: 'في المكتبة',
    apLayoutStyle: 'نمط التخطيط', lightTheme: 'فاتح', apThemeModeSub: 'فاتح أو داكن أو أسود نقي AMOLED', apPureBlackSub: 'خلفية سوداء نقية لأقصى تباين', apColorIndependent: 'ألوان واجهة مستقلة', apColorIndependentSub: 'اختر اللون الأساسي والثانوي بشكل منفصل مع تحقق HEX وتباين WCAG مباشر.', apRestoreColors: 'استعادة الألوان الافتراضية', apThemeDefault: 'افتراضي السمة', apCustomBgHint: 'اختر صورة PNG أو JPEG أو WebP أو GIF (بحد أقصى 24 ميجابايت)', apUseSavedGif: 'استخدام GIF المحفوظ', apUseSavedImage: 'استخدام الصورة المحفوظة', apBgBlurSub: 'تنعيم تفاصيل الصورة المخصصة (0 = حادة)', apBgAnimationsSub: 'رقائق بيضاء خفيفة مع إيقاف تلقائي عند الإخفاء', apModeDisabled: 'معطّل', apModeReduced: 'مخفّض', apModeFull: 'كامل', apRestoreNoxDefaults: 'استعادة افتراضيات Nox', apLayoutDescNox: 'هوية Obsidian مع شريط عائم وإبرازات تحريرية', apLayoutDescYokai: 'مضغوط ومباشر مع سجل مدمج', apLayoutDescTadami: 'كلاسيكي متعدد الوسائط مع غلاف جانبي', apLayoutDescKomikku: 'ترويسة تحريرية وشارات مرئية موسعة', apLayoutDescMihon: 'بسيط ومطابق لـ Material 3 الأصلي', setAllCategories: 'جميع الفئات', setCatAppearance: 'المظهر', setSearchPlaceholder: 'البحث في الإعدادات...', setNoResults: 'لم يتم العثور على إعدادات.', setGrpPersonalization: 'التخصيص', setGrpContent: 'المحتوى', setGrpServices: 'الخدمات', setGrpSystem: 'النظام', apThemeMode: 'وضع السمة', apDark: 'داكن', apPureBlack: 'أسود نقي في الوضع الداكن', apThemePalettes: 'لوحات السمات', apFilterPalette: 'تصفية اللوحة...', apColorCustomization: 'تخصيص الألوان', apPrimaryColor: 'اللون الأساسي', apSecondaryColor: 'اللون الثانوي', apApply: 'تطبيق', apPreview: 'معاينة', apBgAnimated: 'خلفية التطبيق — متحركة', apBgStatic: 'خلفية التطبيق — ثابتة', apCustomBgAndImage: 'الخلفية المخصصة وإعدادات الصورة', apCustomBg: 'خلفية مخصصة', apCustomBgActive: 'صورة مخصصة نشطة', apChooseImageGif: 'اختر صورة / GIF', apReplaceImage: 'استبدال', apRestoreDefault: 'استعادة الافتراضي', apBgOverlayOpacity: 'عتامة طبقة الخلفية', apBgOverlayOpacitySub: 'طبقة داكنة في الوضع الداكن/AMOLED وفاتحة في الوضع الفاتح (0% = بلا طبقة)', apBgBlur: 'ضبابية صورة الخلفية', apBgAnimations: 'حركات وجسيمات الخلفية', apBgAnimMode: 'وضع حركة الخلفية', apBgEffects: 'تأثيرات الخلفية', apEffectIntensity: 'شدة التأثير', apEffectOff: 'متوقف', apEffectSnow: 'ثلج', apEffectSakura: 'ساكورا', apEffectAurora: 'شفق قطبي', apEffectFireflies: 'يراعات', apEffectRain: 'مطر', apEffectShootingStars: 'شهب', apEffectEmbers: 'جمر', apEffectFireworks: 'ألعاب نارية', apLevelLow: 'منخفضة', apLevelMedium: 'متوسطة', apLevelHigh: 'عالية', apDisplaySection: 'العرض', apAppLanguage: 'لغة التطبيق', apUiScale: 'مقياس الواجهة', apRestore: 'استعادة', apDetailAndAmbient: 'صفحة التفاصيل وNox Ambient',
    chapters: 'الفصول',
    episodes: 'الحلقات',
  },
  de: { ...en, library: 'Bibliothek', updates: 'Updates', history: 'Verlauf', browse: 'Durchsuchen', more: 'Mehr', sources: 'Quellen', extensions: 'Erweiterungen', migrate: 'Migrieren', syncTitle: 'Synchronisierung', settings: 'Einstellungen', support: 'Projekt unterstützen', about: 'Über', search: 'Suchen...', language: 'Sprache' },
  es: { ...en, apLayoutStyle: 'Estilo de diseño', apThemeMode: 'Modo de tema', apDark: 'Oscuro', apThemePalettes: 'Paletas de tema', apFilterPalette: 'Filtrar paleta...', apCustomBg: 'Fondo personalizado', apBgOverlayOpacity: 'Opacidad de la capa del fondo', apBgBlur: 'Desenfoque de imagen de fondo', apBgEffects: 'Efectos de fondo', apEffectIntensity: 'Intensidad del efecto', apEffectOff: 'Desactivado', apEffectRain: 'Lluvia', apLevelLow: 'Baja', apLevelMedium: 'Media', apLevelHigh: 'Alta', apDisplaySection: 'Pantalla', apAppLanguage: 'Idioma de la app', apUiScale: 'Escala de interfaz', library: 'Biblioteca', updates: 'Actualizaciones', history: 'Historial', browse: 'Explorar', more: 'Más', sources: 'Fuentes', extensions: 'Extensiones', migrate: 'Migrar', syncTitle: 'Sincronización', settings: 'Ajustes', support: 'Apoyar el proyecto', about: 'Acerca de', search: 'Buscar...', language: 'Idioma' },
  fr: { ...en, library: 'Bibliothèque', updates: 'Mises à jour', history: 'Historique', browse: 'Parcourir', more: 'Plus', sources: 'Sources', extensions: 'Extensions', migrate: 'Migrer', syncTitle: 'Synchronisation', settings: 'Paramètres', support: 'Soutenir le projet', about: 'À propos', search: 'Rechercher...', language: 'Langue' },
  id: { ...en, library: 'Perpustakaan', updates: 'Pembaruan', history: 'Riwayat', browse: 'Jelajahi', more: 'Lainnya', sources: 'Sumber', extensions: 'Ekstensi', syncTitle: 'Sinkronisasi', settings: 'Setelan', support: 'Dukung proyek', about: 'Tentang', search: 'Cari...', language: 'Bahasa' },
  it: { ...en, library: 'Libreria', updates: 'Aggiornamenti', history: 'Cronologia', browse: 'Sfoglia', more: 'Altro', sources: 'Fonti', extensions: 'Estensioni', migrate: 'Migra', syncTitle: 'Sincronizzazione', settings: 'Impostazioni', support: 'Supporta il progetto', about: 'Info', search: 'Cerca...', language: 'Lingua' },
  ja: { ...en, theme: 'テーマ', apLayoutStyle: 'レイアウトスタイル', lightTheme: 'ライト', apThemeModeSub: 'ライト、ダーク、または純黒AMOLED', apPureBlack: 'ダークモードで純黒を使用', apPureBlackSub: '最大コントラストのための完全な黒背景', apColorIndependent: '独立したUIカラー', apColorIndependentSub: 'HEX検証とリアルタイムWCAGコントラストでメインとサブの色を個別に選択できます。', apRestoreColors: 'デフォルト色に戻す', apPrimaryColor: 'メインカラー', apSecondaryColor: 'サブカラー', apApply: '適用', apThemeDefault: 'テーマ標準', apPreview: 'プレビュー', apBgAnimated: 'アプリ背景 — アニメーション', apBgStatic: 'アプリ背景 — 静止画', apCustomBgAndImage: 'カスタム背景と画像設定', apCustomBgActive: 'カスタム画像が有効', apCustomBgHint: 'PNG、JPEG、WebP、またはGIF画像を選択（最大24 MB）', apChooseImageGif: '画像 / GIFを選択', apReplaceImage: '置き換え', apUseSavedGif: '保存済みGIFを使用', apUseSavedImage: '保存済み画像を使用', apRestoreDefault: 'デフォルトに戻す', apBgBlurSub: 'カスタム画像のディテールをぼかす（0 = シャープ）', apBgAnimations: '背景アニメーションと粒子', apBgAnimationsSub: '非表示時に自動停止する繊細な白い粒子', apBgAnimMode: '背景アニメーションモード', apModeDisabled: '無効', apModeReduced: '軽減', apModeFull: 'フル', apRestoreNoxDefaults: 'Noxデフォルトに戻す', apRestore: '復元', apDetailAndAmbient: '作品詳細ページとNox Ambient', apLayoutDescNox: 'フローティングバーを備えたObsidianデザイン', apLayoutDescYokai: 'コンパクトで履歴を統合したレイアウト', apLayoutDescTadami: '作品詳細にサイドカバーを備えたクラシック構成', apLayoutDescKomikku: '見やすいヘッダーと拡大バッジ構成', apLayoutDescMihon: 'オリジナルMaterial 3に忠実なミニマル構成', setAllCategories: 'すべてのカテゴリ', setCatAppearance: '外観', setSearchPlaceholder: '設定を検索...', setNoResults: '一致する設定はありません。', setGrpPersonalization: 'パーソナライズ', setGrpContent: 'コンテンツ', setGrpServices: 'サービス', setGrpSystem: 'システム', apThemeMode: 'テーマモード', apDark: 'ダーク', apThemePalettes: 'テーマパレット', apFilterPalette: 'パレットを検索...', apCustomBg: 'カスタム背景', apBgOverlayOpacity: '背景オーバーレイの不透明度', apBgOverlayOpacitySub: 'ダーク/AMOLEDでは暗く、ライトでは明るいベール (0% = なし)', apBgBlur: '背景画像のぼかし', apBgEffects: '背景エフェクト', apEffectIntensity: 'エフェクトの強度', apEffectOff: 'オフ', apEffectSnow: '雪', apEffectSakura: '桜', apEffectAurora: 'オーロラ', apEffectFireflies: 'ホタル', apEffectRain: '雨', apEffectShootingStars: '流れ星', apEffectEmbers: '火の粉', apEffectFireworks: '花火', apLevelLow: '低', apLevelMedium: '中', apLevelHigh: '高', apDisplaySection: '表示', apAppLanguage: 'アプリ言語', apUiScale: 'UIスケール', library: 'ライブラリ', updates: '更新', history: '履歴', browse: '探す', more: 'その他', sources: 'ソース', extensions: '拡張機能', syncTitle: '同期', settings: '設定', support: 'プロジェクトを支援', about: '情報', search: '検索...', language: '言語' },
  ko: { ...en, theme: '테마', apLayoutStyle: '레이아웃 스타일', apThemeMode: '테마 모드', apDark: '다크', apThemePalettes: '테마 팔레트', apFilterPalette: '팔레트 필터...', apCustomBg: '사용자 지정 배경', apBgOverlayOpacity: '배경 오버레이 불투명도', apBgBlur: '배경 이미지 흐림', apBgEffects: '배경 효과', apEffectIntensity: '효과 강도', apEffectOff: '끄기', apEffectSnow: '눈', apEffectSakura: '벚꽃', apEffectAurora: '오로라', apEffectFireflies: '반딧불이', apEffectRain: '비', apEffectShootingStars: '유성', apEffectEmbers: '불씨', apEffectFireworks: '불꽃놀이', apLevelLow: '낮음', apLevelMedium: '중간', apLevelHigh: '높음', apDisplaySection: '화면', apAppLanguage: '앱 언어', apUiScale: '인터페이스 배율', library: '라이브러리', updates: '업데이트', history: '기록', browse: '탐색', more: '더보기', sources: '소스', extensions: '확장 프로그램', syncTitle: '동기화', settings: '설정', support: '프로젝트 후원', about: '정보', search: '검색...', language: '언어' },
  pl: { ...en, library: 'Biblioteka', updates: 'Aktualizacje', history: 'Historia', browse: 'Przeglądaj', more: 'Więcej', sources: 'Źródła', extensions: 'Rozszerzenia', syncTitle: 'Synchronizacja', settings: 'Ustawienia', support: 'Wesprzyj projekt', about: 'O aplikacji', search: 'Szukaj...', language: 'Język' },
  ru: { ...en, library: 'Библиотека', updates: 'Обновления', history: 'История', browse: 'Обзор', more: 'Ещё', sources: 'Источники', extensions: 'Расширения', syncTitle: 'Синхронизация', settings: 'Настройки', support: 'Поддержать проект', about: 'О приложении', search: 'Поиск...', language: 'Язык' },
  tr: { ...en, library: 'Kütüphane', updates: 'Güncellemeler', history: 'Geçmiş', browse: 'Keşfet', more: 'Daha fazla', sources: 'Kaynaklar', extensions: 'Eklentiler', syncTitle: 'Eşitleme', settings: 'Ayarlar', support: 'Projeyi destekle', about: 'Hakkında', search: 'Ara...', language: 'Dil' },
  uk: { ...en, library: 'Бібліотека', updates: 'Оновлення', history: 'Історія', browse: 'Огляд', more: 'Більше', sources: 'Джерела', extensions: 'Розширення', syncTitle: 'Синхронізація', settings: 'Налаштування', support: 'Підтримати проєкт', about: 'Про програму', search: 'Пошук...', language: 'Мова' },
  vi: { ...en, library: 'Thư viện', updates: 'Cập nhật', history: 'Lịch sử', browse: 'Khám phá', more: 'Thêm', sources: 'Nguồn', extensions: 'Tiện ích', syncTitle: 'Đồng bộ', settings: 'Cài đặt', support: 'Ủng hộ dự án', about: 'Giới thiệu', search: 'Tìm kiếm...', language: 'Ngôn ngữ' },
  'zh-CN': { ...en, theme: '主题', apLayoutStyle: '布局样式', apThemeMode: '主题模式', apDark: '深色', apThemePalettes: '主题配色', apFilterPalette: '筛选配色...', apCustomBg: '自定义背景', apBgOverlayOpacity: '背景遮罩不透明度', apBgBlur: '背景图片模糊', apBgEffects: '背景效果', apEffectIntensity: '效果强度', apEffectOff: '关闭', apEffectSnow: '雪', apEffectSakura: '樱花', apEffectAurora: '极光', apEffectFireflies: '萤火虫', apEffectRain: '雨', apEffectShootingStars: '流星', apEffectEmbers: '余烬', apEffectFireworks: '烟花', apLevelLow: '低', apLevelMedium: '中', apLevelHigh: '高', apDisplaySection: '显示', apAppLanguage: '应用语言', apUiScale: '界面缩放', library: '书架', updates: '更新', history: '历史', browse: '浏览', more: '更多', sources: '图源', extensions: '扩展', syncTitle: '同步', settings: '设置', support: '支持项目', about: '关于', search: '搜索...', language: '语言' },
  'zh-TW': { ...en, theme: '主題', apLayoutStyle: '版面樣式', apThemeMode: '主題模式', apDark: '深色', apThemePalettes: '主題配色', apFilterPalette: '篩選配色...', apCustomBg: '自訂背景', apBgOverlayOpacity: '背景遮罩不透明度', apBgBlur: '背景圖片模糊', apBgEffects: '背景效果', apEffectIntensity: '效果強度', apEffectOff: '關閉', apEffectSnow: '雪', apEffectSakura: '櫻花', apEffectAurora: '極光', apEffectFireflies: '螢火蟲', apEffectRain: '雨', apEffectShootingStars: '流星', apEffectEmbers: '餘燼', apEffectFireworks: '煙火', apLevelLow: '低', apLevelMedium: '中', apLevelHigh: '高', apDisplaySection: '顯示', apAppLanguage: '應用程式語言', apUiScale: '介面縮放', library: '書櫃', updates: '更新', history: '紀錄', browse: '瀏覽', more: '更多', sources: '來源', extensions: '擴充功能', syncTitle: '同步', settings: '設定', support: '支持專案', about: '關於', search: '搜尋...', language: '語言' },
};

export const LOCALE_LIST: { code: LocaleCode; label: string }[] = [
  { code: 'pt-BR', label: 'Português (Brasil)' },
  { code: 'en', label: 'English' },
  { code: 'pt', label: 'Português (Portugal)' },
  { code: 'es', label: 'Español' },
  { code: 'ar', label: 'العربية (RTL)' },
  { code: 'fr', label: 'Français' },
  { code: 'de', label: 'Deutsch' },
  { code: 'it', label: 'Italiano' },
  { code: 'ja', label: '日本語' },
  { code: 'ko', label: '한국어' },
  { code: 'zh-CN', label: '中文 (简体)' },
  { code: 'zh-TW', label: '中文 (繁體)' },
  { code: 'ru', label: 'Русский' },
  { code: 'uk', label: 'Українська' },
  { code: 'pl', label: 'Polski' },
  { code: 'tr', label: 'Türkçe' },
  { code: 'id', label: 'Bahasa Indonesia' },
  { code: 'vi', label: 'Tiếng Việt' },
];
