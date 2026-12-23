export function canonicalizeLang(raw: string): string {
  const clean = (raw || '').trim().replace(/_/g, '-');
  if (!clean) return 'all';
  const lo = clean.toLowerCase();
  if (lo === 'pt-br' || lo === 'pt-brasil' || lo === 'ptbr') return 'pt-BR';
  if (lo === 'pt-pt') return 'pt-PT';
  if (lo === 'pt') return 'pt';
  if (lo === 'zh-cn' || lo === 'zh-hans' || lo === 'zh-sg') return 'zh-CN';
  if (lo === 'zh-tw' || lo === 'zh-hant' || lo === 'zh-hk') return 'zh-TW';
  if (lo === 'en-us' || lo === 'en-gb' || lo === 'en') return 'en';
  if (lo === 'es-419' || lo === 'es-la') return 'es-419';
  if (lo === 'es-es') return 'es';
  if (lo === 'in') return 'id';
  if (lo === 'multi' || lo === 'all' || lo === 'other') return 'all';
  return lo;
}

const LANG_NAMES: Record<string, string> = {
  all: 'Multi',
  'pt-BR': 'Português (Brasil)',
  'pt-PT': 'Português (Portugal)',
  pt: 'Português',
  en: 'English',
  es: 'Español',
  'es-419': 'Español (Latinoamérica)',
  fr: 'Français',
  de: 'Deutsch',
  it: 'Italiano',
  ja: '日本語',
  ko: '한국어',
  'zh-CN': '中文 (简体)',
  'zh-TW': '中文 (繁體)',
  ru: 'Русский',
  uk: 'Українська',
  ar: 'العربية',
  fa: 'فارسی',
  tr: 'Türkçe',
  pl: 'Polski',
  id: 'Bahasa Indonesia',
  vi: 'Tiếng Việt',
  th: 'ไทย',
  hi: 'हिन्दी',
  bg: 'Български',
  nl: 'Nederlands',
  cs: 'Čeština',
  hu: 'Magyar',
  ro: 'Română',
  sv: 'Svenska',
};

const LANG_CODES_BADGE: Record<string, string> = {
  all: 'MULTI',
  'pt-BR': 'BR',
  'pt-PT': 'PT',
  pt: 'PT',
  en: 'EN',
  es: 'ES',
  'es-419': 'LA',
  fr: 'FR',
  de: 'DE',
  it: 'IT',
  ja: 'JP',
  ko: 'KR',
  'zh-CN': 'CN',
  'zh-TW': 'TW',
  ru: 'RU',
  uk: 'UA',
  ar: 'AR',
  fa: 'IR',
  tr: 'TR',
  pl: 'PL',
  id: 'ID',
  vi: 'VI',
  th: 'TH',
  hi: 'IN',
  bg: 'BG',
  nl: 'NL',
  cs: 'CS',
  hu: 'HU',
  ro: 'RO',
  sv: 'SV',
};

export function langDisplayName(code: string): string {
  const c = canonicalizeLang(code);
  return LANG_NAMES[c] ?? c.toUpperCase();
}

export function langBadge(code: string): string {
  const c = canonicalizeLang(code);
  return LANG_CODES_BADGE[c] ?? c.slice(0, 3).toUpperCase();
}

/**
 * Returns default enabled extension languages for a clean install based on user app locale.
 * NEVER picks an arbitrary language alphabetically (e.g., never "bg"!).
 */
export function defaultEnabledExtLangs(appLocale: string): string[] {
  const c = canonicalizeLang(appLocale);
  if (c === 'pt-BR') return ['pt-BR', 'pt', 'all'];
  if (c === 'pt' || c === 'pt-PT') return ['pt', 'pt-PT', 'pt-BR', 'all'];
  if (c === 'es') return ['es', 'es-419', 'all'];
  if (c === 'zh-CN') return ['zh-CN', 'all'];
  if (c === 'zh-TW') return ['zh-TW', 'all'];
  return [c, 'all'];
}

/**
 * Checks whether an extension language matches any enabled language filter (with PT-BR aliases).
 */
export function extMatchesEnabledLangs(extLang: string, enabledLangs: string[]): boolean {
  if (enabledLangs.length === 0) return true;
  const norm = canonicalizeLang(extLang);
  if (enabledLangs.includes(norm)) return true;
  // Alias handling: pt-BR matches pt and vice-versa when user explicitly enabled Brazilian Portuguese
  if ((norm === 'pt' || norm === 'pt-BR') && (enabledLangs.includes('pt-BR') || enabledLangs.includes('pt'))) {
    return true;
  }
  return false;
}
