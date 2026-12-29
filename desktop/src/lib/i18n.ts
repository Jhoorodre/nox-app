import type { LocaleCode } from './types';

export interface Strings {
  dir: 'ltr' | 'rtl';
  library: string;
  updates: string;
  history: string;
  browse: string;
  more: string;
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
}

const ptBR: Strings = {
  dir: 'ltr',
  library: 'Biblioteca',
  updates: 'Atualizações',
  history: 'Histórico',
  browse: 'Explorar',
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
    chapters: 'الفصول',
    episodes: 'الحلقات',
  },
  de: { ...en, library: 'Bibliothek', updates: 'Updates', history: 'Verlauf', browse: 'Durchsuchen', more: 'Mehr', sources: 'Quellen', extensions: 'Erweiterungen', migrate: 'Migrieren', syncTitle: 'Synchronisierung', settings: 'Einstellungen', support: 'Projekt unterstützen', about: 'Über', search: 'Suchen...', language: 'Sprache' },
  es: { ...en, library: 'Biblioteca', updates: 'Actualizaciones', history: 'Historial', browse: 'Explorar', more: 'Más', sources: 'Fuentes', extensions: 'Extensiones', migrate: 'Migrar', syncTitle: 'Sincronización', settings: 'Ajustes', support: 'Apoyar el proyecto', about: 'Acerca de', search: 'Buscar...', language: 'Idioma' },
  fr: { ...en, library: 'Bibliothèque', updates: 'Mises à jour', history: 'Historique', browse: 'Parcourir', more: 'Plus', sources: 'Sources', extensions: 'Extensions', migrate: 'Migrer', syncTitle: 'Synchronisation', settings: 'Paramètres', support: 'Soutenir le projet', about: 'À propos', search: 'Rechercher...', language: 'Langue' },
  id: { ...en, library: 'Perpustakaan', updates: 'Pembaruan', history: 'Riwayat', browse: 'Jelajahi', more: 'Lainnya', sources: 'Sumber', extensions: 'Ekstensi', syncTitle: 'Sinkronisasi', settings: 'Setelan', support: 'Dukung proyek', about: 'Tentang', search: 'Cari...', language: 'Bahasa' },
  it: { ...en, library: 'Libreria', updates: 'Aggiornamenti', history: 'Cronologia', browse: 'Sfoglia', more: 'Altro', sources: 'Fonti', extensions: 'Estensioni', migrate: 'Migra', syncTitle: 'Sincronizzazione', settings: 'Impostazioni', support: 'Supporta il progetto', about: 'Info', search: 'Cerca...', language: 'Lingua' },
  ja: { ...en, library: 'ライブラリ', updates: '更新', history: '履歴', browse: '探す', more: 'その他', sources: 'ソース', extensions: '拡張機能', syncTitle: '同期', settings: '設定', support: 'プロジェクトを支援', about: '情報', search: '検索...', language: '言語' },
  ko: { ...en, library: '라이브러리', updates: '업데이트', history: '기록', browse: '탐색', more: '더보기', sources: '소스', extensions: '확장 프로그램', syncTitle: '동기화', settings: '설정', support: '프로젝트 후원', about: '정보', search: '검색...', language: '언어' },
  pl: { ...en, library: 'Biblioteka', updates: 'Aktualizacje', history: 'Historia', browse: 'Przeglądaj', more: 'Więcej', sources: 'Źródła', extensions: 'Rozszerzenia', syncTitle: 'Synchronizacja', settings: 'Ustawienia', support: 'Wesprzyj projekt', about: 'O aplikacji', search: 'Szukaj...', language: 'Język' },
  ru: { ...en, library: 'Библиотека', updates: 'Обновления', history: 'История', browse: 'Обзор', more: 'Ещё', sources: 'Источники', extensions: 'Расширения', syncTitle: 'Синхронизация', settings: 'Настройки', support: 'Поддержать проект', about: 'О приложении', search: 'Поиск...', language: 'Язык' },
  tr: { ...en, library: 'Kütüphane', updates: 'Güncellemeler', history: 'Geçmiş', browse: 'Keşfet', more: 'Daha fazla', sources: 'Kaynaklar', extensions: 'Eklentiler', syncTitle: 'Eşitleme', settings: 'Ayarlar', support: 'Projeyi destekle', about: 'Hakkında', search: 'Ara...', language: 'Dil' },
  uk: { ...en, library: 'Бібліотека', updates: 'Оновлення', history: 'Історія', browse: 'Огляд', more: 'Більше', sources: 'Джерела', extensions: 'Розширення', syncTitle: 'Синхронізація', settings: 'Налаштування', support: 'Підтримати проєкт', about: 'Про програму', search: 'Пошук...', language: 'Мова' },
  vi: { ...en, library: 'Thư viện', updates: 'Cập nhật', history: 'Lịch sử', browse: 'Khám phá', more: 'Thêm', sources: 'Nguồn', extensions: 'Tiện ích', syncTitle: 'Đồng bộ', settings: 'Cài đặt', support: 'Ủng hộ dự án', about: 'Giới thiệu', search: 'Tìm kiếm...', language: 'Ngôn ngữ' },
  'zh-CN': { ...en, library: '书架', updates: '更新', history: '历史', browse: '浏览', more: '更多', sources: '图源', extensions: '扩展', syncTitle: '同步', settings: '设置', support: '支持项目', about: '关于', search: '搜索...', language: '语言' },
  'zh-TW': { ...en, library: '書櫃', updates: '更新', history: '紀錄', browse: '瀏覽', more: '更多', sources: '來源', extensions: '擴充功能', syncTitle: '同步', settings: '設定', support: '支持專案', about: '關於', search: '搜尋...', language: '語言' },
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
