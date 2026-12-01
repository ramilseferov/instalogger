export type Language = 'az' | 'tr' | 'en' | 'ru' | 'es' | 'zh' | 'de' | 'fr';

export interface LanguageOption {
  code: Language;
  nativeName: string;
  englishName: string;
  shortCode: string;
  localeTag: string;
}

export const SUPPORTED_LANGUAGES: readonly LanguageOption[] = [
  { code: 'az', nativeName: 'Azərbaycan', englishName: 'Azerbaijani', shortCode: 'AZ', localeTag: 'az-AZ' },
  { code: 'tr', nativeName: 'Türkçe', englishName: 'Turkish', shortCode: 'TR', localeTag: 'tr-TR' },
  { code: 'en', nativeName: 'English', englishName: 'English', shortCode: 'EN', localeTag: 'en-US' },
  { code: 'ru', nativeName: 'Русский', englishName: 'Russian', shortCode: 'RU', localeTag: 'ru-RU' },
  { code: 'es', nativeName: 'Español', englishName: 'Spanish', shortCode: 'ES', localeTag: 'es-ES' },
  { code: 'zh', nativeName: '中文', englishName: 'Chinese', shortCode: 'ZH', localeTag: 'zh-CN' },
  { code: 'de', nativeName: 'Deutsch', englishName: 'German', shortCode: 'DE', localeTag: 'de-DE' },
  { code: 'fr', nativeName: 'Français', englishName: 'French', shortCode: 'FR', localeTag: 'fr-FR' },
] as const;

const SUPPORTED_SET = new Set<string>(SUPPORTED_LANGUAGES.map((l) => l.code));

export function isSupportedLanguage(value: unknown): value is Language {
  return typeof value === 'string' && SUPPORTED_SET.has(value);
}

export const DEFAULT_LANGUAGE: Language = 'en';

export function normalizeLanguage(value: unknown, fallback: Language = DEFAULT_LANGUAGE): Language {
  if (typeof value !== 'string') return fallback;
  const base = value.trim().toLowerCase().split(/[-_]/)[0];
  return SUPPORTED_SET.has(base) ? (base as Language) : fallback;
}

export function detectBrowserLanguage(fallback: Language = DEFAULT_LANGUAGE): Language {
  try {
    if (typeof navigator === 'undefined') return fallback;
    const candidates = [
      ...(Array.isArray(navigator.languages) ? navigator.languages : []),
      navigator.language,
    ];
    for (const candidate of candidates) {
      if (typeof candidate !== 'string') continue;
      const base = candidate.trim().toLowerCase().split(/[-_]/)[0];
      if (SUPPORTED_SET.has(base)) return base as Language;
    }
    return fallback;
  } catch {
    return fallback;
  }
}

export function getLocaleTag(language: Language): string {
  return SUPPORTED_LANGUAGES.find((l) => l.code === language)?.localeTag ?? 'en-US';
}
