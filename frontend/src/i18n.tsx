import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { enMessages } from './locales/en'
import type { MessageKey } from './locales/en'
import { esMxMessages } from './locales/es-MX'
import { zhCnMessages } from './locales/zh-CN'
import { writeWithCsrf } from './identity'

export type Locale = 'en' | 'es-MX' | 'zh-CN'

const STORAGE_KEY = 'afterframe.locale'
const LOCALE_HEADER = 'X-AfterFrame-Locale'
const CATALOGS: Record<Locale, Record<MessageKey, string>> = {
  en: enMessages,
  'es-MX': esMxMessages,
  'zh-CN': zhCnMessages,
}

export function normalizeLocale(raw: string | null | undefined): Locale {
  if (!raw) return 'en'
  const lower = raw.trim().toLowerCase()
  if (lower === 'es' || lower.startsWith('es-')) return 'es-MX'
  if (lower === 'zh' || lower.startsWith('zh-')) return 'zh-CN'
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

// Attach X-AfterFrame-Locale to all same-origin /api/ requests so catalog titles localize automatically.
let currentActiveLocale: Locale = readStoredLocale()
if (typeof window !== 'undefined' && typeof window.fetch === 'function') {
  const originalFetch = window.fetch.bind(window)
  window.fetch = (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
    const isSameOriginApi = url.startsWith('/api/') || url.startsWith(`${window.location.origin}/api/`)
    if (!isSameOriginApi) {
      return originalFetch(input, init)
    }
    const headers = new Headers(init?.headers ?? (input instanceof Request ? input.headers : undefined))
    if (!headers.has(LOCALE_HEADER)) {
      headers.set(LOCALE_HEADER, currentActiveLocale)
    }
    return originalFetch(input, { ...init, headers })
  }
}

type I18nContextValue = {
  locale: Locale
  setLocale: (next: Locale, persistAccount?: boolean) => void
  syncAccountLocale: (preferredLocale: string | undefined) => void
  t: (key: MessageKey, params?: Record<string, string | number>) => string
  formatNumber: (value: number) => string
}

const I18nContext = createContext<I18nContextValue>({
  locale: 'en',
  setLocale: () => {},
  syncAccountLocale: () => {},
  t: key => enMessages[key],
  formatNumber: value => value.toLocaleString('en'),
})

export function I18nProvider({ children }: { children: ReactNode }) {
  const [locale, setLocaleState] = useState<Locale>(readStoredLocale)

  useEffect(() => {
    currentActiveLocale = locale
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
        const next = normalizeLocale(event.newValue)
        currentActiveLocale = next
        setLocaleState(next)
      }
    }
    window.addEventListener('storage', onStorage)
    return () => window.removeEventListener('storage', onStorage)
  }, [])

  const setLocale = useCallback((next: Locale, persistAccount = false) => {
    const normalized = normalizeLocale(next)
    if (normalized === currentActiveLocale) return
    currentActiveLocale = normalized
    try {
      window.localStorage.setItem(STORAGE_KEY, normalized)
    } catch {
      // Ignore storage access errors.
    }
    setLocaleState(normalized)
    if (persistAccount) {
      void writeWithCsrf('/api/me/profile/locale', 'PUT', { locale: normalized })
        .catch(() => {})
        .finally(() => window.location.reload())
    } else {
      window.location.reload()
    }
  }, [])

  const syncAccountLocale = useCallback((preferredLocale: string | undefined) => {
    if (!preferredLocale) return
    let hasLocal = false
    try {
      hasLocal = window.localStorage.getItem(STORAGE_KEY) !== null
    } catch {
      hasLocal = false
    }
    if (!hasLocal) {
      const normalized = normalizeLocale(preferredLocale)
      currentActiveLocale = normalized
      setLocaleState(normalized)
    }
  }, [])

  const value = useMemo<I18nContextValue>(() => ({
    locale,
    setLocale,
    syncAccountLocale,
    t: (key, params) => {
      const template = CATALOGS[locale][key] ?? enMessages[key]
      if (!params) return template
      return template.replace(/\{([a-zA-Z0-9_]+)\}/g, (_, name: string) =>
        Object.prototype.hasOwnProperty.call(params, name) ? String(params[name]) : '')
    },
    formatNumber: number => number.toLocaleString(locale),
  }), [locale, setLocale, syncAccountLocale])

  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>
}

export function useI18n() {
  return useContext(I18nContext)
}

export function LanguageSwitcher({ signedIn = false }: { signedIn?: boolean }) {
  const { locale, setLocale, t } = useI18n()
  return (
    <div className="language-switcher" role="group" aria-label={t('nav.languageLabel')}>
      <button
        type="button"
        className={locale === 'en' ? 'lang-option active' : 'lang-option'}
        aria-pressed={locale === 'en'}
        onClick={() => setLocale('en', signedIn)}
      >
        EN
      </button>
      <button
        type="button"
        className={locale === 'es-MX' ? 'lang-option active' : 'lang-option'}
        aria-pressed={locale === 'es-MX'}
        onClick={() => setLocale('es-MX', signedIn)}
      >
        ES
      </button>
      <button
        type="button"
        className={locale === 'zh-CN' ? 'lang-option active' : 'lang-option'}
        aria-pressed={locale === 'zh-CN'}
        onClick={() => setLocale('zh-CN', signedIn)}
      >
        中文
      </button>
    </div>
  )
}
