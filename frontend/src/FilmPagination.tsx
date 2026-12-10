import { useState } from 'react'
import type { FormEvent } from 'react'
import { field } from './identity'
import { useI18n } from './i18n'

export type PageTotals<Item = unknown> = {
  items: readonly Item[]
  page: number
  hasMore: boolean
  totalItems: number
  totalPages: number
}

function pageHref(params: URLSearchParams, page: number) {
  const next = new URLSearchParams(params)
  if (page === 0) next.delete('page')
  else next.set('page', String(page))
  const query = next.toString()
  return query ? `?${query}` : window.location.pathname
}

export function NumberedPagination({ data, params, label, resultsId }: {
  data: PageTotals; params: URLSearchParams; label: string; resultsId: string
}) {
  const { t } = useI18n()
  const [jumpError, setJumpError] = useState('')
  const current = data.page + 1
  const last = data.totalPages
  if (last === 0 || (last === 1 && current === 1)) return null

  const focus = Math.min(current, last)
  const start = Math.max(1, Math.min(focus - 1, last - 3))
  const end = Math.min(last, Math.max(focus + 1, 4))
  const pages = [...new Set([1, ...Array.from({ length: end - start + 1 }, (_, index) => start + index), last])]
  const href = (page: number) => `${pageHref(params, page - 1)}#${resultsId}`

  function jump(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const raw = field(new FormData(event.currentTarget), 'pageNumber').trim()
    const page = Number(raw)
    if (!/^\d+$/.test(raw) || !Number.isSafeInteger(page) || page < 1 || page > last) {
      setJumpError(t('common.pageJumpError', { last }))
      return
    }
    window.location.assign(href(page))
  }

  return (
    <nav className="catalog-pagination" aria-label={label}>
      <div className="catalog-page-links">
        {current > 1 && <a href={href(Math.min(current - 1, last))}>{t('common.previous')}</a>}
        {pages.map((page, index) => (
          <span key={page} className={page === 1 || page === last || page === current ? undefined : 'nearby-page'}>
            {index > 0 && page - pages[index - 1] > 1 && <span className="page-gap" aria-hidden="true">…</span>}
            <a href={href(page)} aria-label={t('common.pageAria', { page })} aria-current={page === current ? 'page' : undefined}>{page}</a>
          </span>
        ))}
        {data.hasMore && <a href={href(current + 1)}>{t('common.next')}</a>}
      </div>
      <form className="catalog-page-jump" onSubmit={jump}>
        <label htmlFor="catalog-page-number">{t('common.goToPage')}</label>
        <input id="catalog-page-number" name="pageNumber" inputMode="numeric"
          aria-invalid={jumpError ? true : undefined} aria-describedby={jumpError ? 'catalog-page-error' : undefined}
          onChange={() => setJumpError('')} />
        <button type="submit">{t('common.go')}</button>
        {jumpError && <p id="catalog-page-error" role="alert">{jumpError}</p>}
      </form>
    </nav>
  )
}

export function FilmPageSummary({ data, singular, plural, mediaType }: {
  data: PageTotals; singular?: string; plural?: string; mediaType?: string
}) {
  const { t, formatNumber } = useI18n()
  if (!data.totalItems) return null
  const defaultSingular = mediaType === 'TV_SERIES' ? t('common.tvSeriesSingular')
    : mediaType === 'ANIME' ? t('common.animeSingular')
    : mediaType === 'DOCUMENTARY' ? t('common.docSingular')
    : mediaType === 'ALL' ? t('common.titleSingular')
    : t('common.filmSingular')
  const defaultPlural = mediaType === 'TV_SERIES' ? t('common.tvSeriesPlural')
    : mediaType === 'ANIME' ? t('common.animePlural')
    : mediaType === 'DOCUMENTARY' ? t('common.docPlural')
    : mediaType === 'ALL' ? t('common.titlePlural')
    : t('common.filmPlural')
  const unit = data.totalItems === 1 ? (singular ?? defaultSingular) : (plural ?? defaultPlural)
  return (
    <p className="catalog-page-summary">
      {formatNumber(data.totalItems)} {unit}
      {data.items.length > 0 && t('common.pageOf', { page: data.page + 1, total: data.totalPages })}
    </p>
  )
}

export function ClientPagination({
  page, totalPages, label, sectionId, onChange,
}: {
  page: number
  totalPages: number
  label: string
  sectionId: string
  onChange: (nextPage: number) => void
}) {
  const { t } = useI18n()
  const current = page + 1
  if (totalPages <= 1) return null

  const focus = Math.min(current, totalPages)
  const start = Math.max(1, Math.min(focus - 1, totalPages - 3))
  const end = Math.min(totalPages, Math.max(focus + 1, 4))
  const pages = [...new Set([1, ...Array.from({ length: end - start + 1 }, (_, i) => start + i), totalPages])]

  function go(nextOneBased: number) {
    onChange(nextOneBased - 1)
    document.getElementById(sectionId)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }

  return (
    <nav className="catalog-pagination" aria-label={label}>
      <div className="catalog-page-links">
        {current > 1 && (
          <button type="button" className="text-button" onClick={() => go(current - 1)}>
            {t('common.previous')}
          </button>
        )}
        {pages.map((p, index) => (
          <span key={p} className={p === 1 || p === totalPages || p === current ? undefined : 'nearby-page'}>
            {index > 0 && p - pages[index - 1] > 1 && <span className="page-gap" aria-hidden="true">…</span>}
            <button
              type="button"
              className="text-button"
              aria-label={t('common.pageAria', { page: p })}
              aria-current={p === current ? 'page' : undefined}
              onClick={() => go(p)}
            >
              {p}
            </button>
          </span>
        ))}
        {current < totalPages && (
          <button type="button" className="text-button" onClick={() => go(current + 1)}>
            {t('common.next')}
          </button>
        )}
      </div>
    </nav>
  )
}
