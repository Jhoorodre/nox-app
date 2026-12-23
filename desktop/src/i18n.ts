export type LocaleCode =
  | 'pt-BR' | 'en' | 'pt' | 'ar' | 'de' | 'es' | 'fr' | 'id' | 'it'
  | 'ja' | 'ko' | 'pl' | 'ru' | 'tr' | 'uk' | 'vi' | 'zh-CN' | 'zh-TW';

export interface Strings {
  dir: 'ltr' | 'rtl';
  library: string;
  updates: string;
  history: string;
  browse: string;
  sync: string;
  translation: string;
  more: string;
  settings: string;
  support: string;
  search: string;
  localFolder: string;
  externalRepos: string;
  extensions: string;
  manga: string;
  anime: string;
  novel: string;
  checkUpdates: string;
  layout: string;
  theme: string;
  language: string;
  noItems: string;
  addRepo: string;
  pairCode: string;
  renewCode: string;
  scanLan: string;
  skippedSameLang: string;
  playerTitle: string;
  nsfwShield: string;
}

const en: Strings = {
  dir: 'ltr',
  library: 'Library',
  updates: 'Feed / Updates',
  history: 'History',
  browse: 'Browse',
  sync: 'Synchronization',
  translation: 'OCR & Translation',
  more: 'More',
  settings: 'Settings',
  support: 'Support the project',
  search: 'Search...',
  localFolder: 'Unified Local Folder',
  externalRepos: 'External Repositories & Add-ons',
  extensions: 'APK Extensions',
  manga: 'Manga',
  anime: 'Anime',
  novel: 'Light Novel',
  checkUpdates: 'Check for updates',
  layout: 'Layout',
  theme: 'Theme',
  language: 'Language',
  noItems: 'No entries yet.',
  addRepo: 'Add repository',
  pairCode: 'Pairing code',
  renewCode: 'Renew code',
  scanLan: 'Scan LAN',
  skippedSameLang: 'Already in target language (skipped)',
  playerTitle: 'Anime Player (mpv)',
  nsfwShield: 'Discord NSFW Shield',
};

const ptBR: Strings = {
  dir: 'ltr',
  library: 'Biblioteca',
  updates: 'Feed / Atualizações',
  history: 'Histórico',
  browse: 'Explorar',
  sync: 'Sincronização',
  translation: 'OCR e Tradução',
  more: 'Mais',
  settings: 'Configurações',
  support: 'Apoiar o projeto',
  search: 'Pesquisar...',
  localFolder: 'Pasta Local Unificada',
  externalRepos: 'Repositórios externos e add-ons',
  extensions: 'Extensões APK',
  manga: 'Mangá',
  anime: 'Anime',
  novel: 'Light Novel',
  checkUpdates: 'Verificar atualizações',
  layout: 'Layout',
  theme: 'Tema',
  language: 'Idioma',
  noItems: 'Nenhum item ainda.',
  addRepo: 'Adicionar repositório',
  pairCode: 'Código de pareamento',
  renewCode: 'Renovar código',
  scanLan: 'Buscar na LAN',
  skippedSameLang: 'Já está no idioma de destino (dispensado)',
  playerTitle: 'Player de Anime (mpv)',
  nsfwShield: 'Escudo NSFW do Discord',
};

export const LOCALES: Record<LocaleCode, Strings> = {
  'pt-BR': ptBR,
  en,
  pt: { ...ptBR, checkUpdates: 'Procurar atualizações', scanLan: 'Procurar na LAN' },
  ar: {
    dir: 'rtl',
    library: 'المكتبة',
    updates: 'التحديثات',
    history: 'السجل',
    browse: 'استكشاف',
    sync: 'المزامنة',
    translation: 'الترجمة وOCR',
    more: 'المزيد',
    settings: 'الإعدادات',
    support: 'ادعم المشروع',
    search: 'بحث...',
    localFolder: 'المجلد المحلي الموحد',
    externalRepos: 'المستودعات والإضافات الخارجية',
    extensions: 'إضافات APK',
    manga: 'مانغا',
    anime: 'أنمي',
    novel: 'رواية خفيفة',
    checkUpdates: 'التحقق من التحديثات',
    layout: 'التخطيط',
    theme: 'المظهر',
    language: 'اللغة',
    noItems: 'لا توجد عناصر بعد.',
    addRepo: 'إضافة مستودع',
    pairCode: 'رمز الإقران',
    renewCode: 'تجديد الرمز',
    scanLan: 'فحص الشبكة',
    skippedSameLang: 'بنفس اللغة المستهدفة (تم التخطي)',
    playerTitle: 'مشغل الأنمي (mpv)',
    nsfwShield: 'حماية Discord للمحتوى الحساس',
  },
  de: { ...en, library: 'Bibliothek', updates: 'Updates', history: 'Verlauf', browse: 'Durchsuchen', sync: 'Synchronisierung', more: 'Mehr', settings: 'Einstellungen', support: 'Projekt unterstützen', search: 'Suchen...', language: 'Sprache' },
  es: { ...en, library: 'Biblioteca', updates: 'Actualizaciones', history: 'Historial', browse: 'Explorar', sync: 'Sincronización', more: 'Más', settings: 'Ajustes', support: 'Apoyar el proyecto', search: 'Buscar...', language: 'Idioma' },
  fr: { ...en, library: 'Bibliothèque', updates: 'Mises à jour', history: 'Historique', browse: 'Parcourir', sync: 'Synchronisation', more: 'Plus', settings: 'Paramètres', support: 'Soutenir le projet', search: 'Rechercher...', language: 'Langue' },
  id: { ...en, library: 'Perpustakaan', updates: 'Pembaruan', history: 'Riwayat', browse: 'Jelajahi', sync: 'Sinkronisasi', more: 'Lainnya', settings: 'Setelan', support: 'Dukung proyek', search: 'Cari...', language: 'Bahasa' },
  it: { ...en, library: 'Libreria', updates: 'Aggiornamenti', history: 'Cronologia', browse: 'Sfoglia', sync: 'Sincronizzazione', more: 'Altro', settings: 'Impostazioni', support: 'Supporta il progetto', search: 'Cerca...', language: 'Lingua' },
  ja: { ...en, library: 'ライブラリ', updates: '更新', history: '履歴', browse: '探す', sync: '同期', more: 'その他', settings: '設定', support: 'プロジェクトを支援', search: '検索...', language: '言語' },
  ko: { ...en, library: '라이브러리', updates: '업데이트', history: '기록', browse: '탐색', sync: '동기화', more: '더보기', settings: '설정', support: '프로젝트 후원', search: '검색...', language: '언어' },
  pl: { ...en, library: 'Biblioteka', updates: 'Aktualizacje', history: 'Historia', browse: 'Przeglądaj', sync: 'Synchronizacja', more: 'Więcej', settings: 'Ustawienia', support: 'Wesprzyj projekt', search: 'Szukaj...', language: 'Język' },
  ru: { ...en, library: 'Библиотека', updates: 'Обновления', history: 'История', browse: 'Обзор', sync: 'Синхронизация', more: 'Ещё', settings: 'Настройки', support: 'Поддержать проект', search: 'Поиск...', language: 'Язык' },
  tr: { ...en, library: 'Kütüphane', updates: 'Güncellemeler', history: 'Geçmiş', browse: 'Keşfet', sync: 'Eşitleme', more: 'Daha fazla', settings: 'Ayarlar', support: 'Projeyi destekle', search: 'Ara...', language: 'Dil' },
  uk: { ...en, library: 'Бібліотека', updates: 'Оновлення', history: 'Історія', browse: 'Огляд', sync: 'Синхронізація', more: 'Більше', settings: 'Налаштування', support: 'Підтримати проєкт', search: 'Пошук...', language: 'Мова' },
  vi: { ...en, library: 'Thư viện', updates: 'Cập nhật', history: 'Lịch sử', browse: 'Khám phá', sync: 'Đồng bộ', more: 'Thêm', settings: 'Cài đặt', support: 'Ủng hộ dự án', search: 'Tìm kiếm...', language: 'Ngôn ngữ' },
  'zh-CN': { ...en, library: '书架', updates: '更新', history: '历史', browse: '浏览', sync: '同步', more: '更多', settings: '设置', support: '支持项目', search: '搜索...', language: '语言' },
  'zh-TW': { ...en, library: '書櫃', updates: '更新', history: '紀錄', browse: '瀏覽', sync: '同步', more: '更多', settings: '設定', support: '支持專案', search: '搜尋...', language: '語言' },
};

export const LOCALE_LIST: LocaleCode[] = Object.keys(LOCALES) as LocaleCode[];
