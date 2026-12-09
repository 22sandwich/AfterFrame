import { createContext, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { enMessages } from './locales/en'
import type { MessageKey } from './locales/en'
import { esMxMessages } from './locales/es-MX'

export type Locale = 'en' | 'es-MX'

const STORAGE_KEY = 'afterframe.locale'
const CATALOGS: Record<Locale, Record<MessageKey, string>> = {
  en: enMessages,
  'es-MX': esMxMessages,
}

export function normalizeLocale(raw: string | null | undefined): Locale {
  if (!raw) return 'en'
  const lower = raw.trim().toLowerCase()
  if (lower === 'es' || lower.startsWith('es-')) return 'es-MX'
  return 'en'
}

function readStoredLocale(): Locale {
  try {
    const saved = window.localStorage.getItem(STORAGE_KEY)
    if (saved) return normalizeLocale(saved)
  } catch {
    // Ignore storage access errors in private contexts.
  }
  return 'en'
}

type I18nContextValue = {
  locale: Locale
  setLocale: (next: Locale) => void
  t: (key: MessageKey, params?: Record<string, string | number>) => string
  formatNumber: (value: number) => string
}

const I18nContext = createContext<I18nContextValue>({
  locale: 'en',
  setLocale: () => {},
  t: key => enMessages[key],
  formatNumber: value => value.toLocaleString('en'),
})

export function I18nProvider({ children }: { children: ReactNode }) {
  const [locale, setLocaleState] = useState<Locale>(readStoredLocale)

  useEffect(() => {
    document.documentElement.lang = locale
    try {
      window.localStorage.setItem(STORAGE_KEY, locale)
    } catch {
      // Ignore storage access errors.
    }
  }, [locale])

  useEffect(() => {
    function onStorage(event: StorageEvent) {
      if (event.key === STORAGE_KEY) {
        setLocaleState(normalizeLocale(event.newValue))
      }
    }
    window.addEventListener('storage', onStorage)
    return () => window.removeEventListener('storage', onStorage)
  }, [])

  const value = useMemo<I18nContextValue>(() => ({
    locale,
    setLocale: next => setLocaleState(normalizeLocale(next)),
    t: (key, params) => {
      const template = CATALOGS[locale][key] ?? enMessages[key]
      if (!params) return template
      return template.replace(/\{([a-zA-Z0-9_]+)\}/g, (_, name: string) =>
        Object.prototype.hasOwnProperty.call(params, name) ? String(params[name]) : '')
    },
    formatNumber: number => number.toLocaleString(locale),
  }), [locale])

  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>
}

export function useI18n() {
  return useContext(I18nContext)
}

export function LanguageSwitcher() {
  const { locale, setLocale, t } = useI18n()
  return (
    <div className="language-switcher" role="group" aria-label={t('nav.languageLabel')}>
      <button
        type="button"
        className={locale === 'en' ? 'lang-option active' : 'lang-option'}
        aria-pressed={locale === 'en'}
        onClick={() => setLocale('en')}
      >
        EN
      </button>
      <button
        type="button"
        className={locale === 'es-MX' ? 'lang-option active' : 'lang-option'}
        aria-pressed={locale === 'es-MX'}
        onClick={() => setLocale('es-MX')}
      >
        ES
      </button>
    </div>
  )
}
