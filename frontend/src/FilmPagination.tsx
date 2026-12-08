import { useState } from 'react'
import type { FormEvent } from 'react'
import { field } from './identity'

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
      setJumpError(`Enter a page number from 1 to ${last}.`)
      return
    }
    window.location.assign(href(page))
  }

  return (
    <nav className="catalog-pagination" aria-label={label}>
      <div className="catalog-page-links">
        {current > 1 && <a href={href(Math.min(current - 1, last))}>Previous</a>}
        {pages.map((page, index) => (
          <span key={page} className={page === 1 || page === last || page === current ? undefined : 'nearby-page'}>
            {index > 0 && page - pages[index - 1] > 1 && <span className="page-gap" aria-hidden="true">…</span>}
            <a href={href(page)} aria-label={`Page ${page}`} aria-current={page === current ? 'page' : undefined}>{page}</a>
          </span>
        ))}
        {data.hasMore && <a href={href(current + 1)}>Next</a>}
      </div>
      <form className="catalog-page-jump" onSubmit={jump}>
        <label htmlFor="catalog-page-number">Go to page</label>
        <input id="catalog-page-number" name="pageNumber" inputMode="numeric"
          aria-invalid={jumpError ? true : undefined} aria-describedby={jumpError ? 'catalog-page-error' : undefined}
          onChange={() => setJumpError('')} />
        <button type="submit">Go</button>
        {jumpError && <p id="catalog-page-error" role="alert">{jumpError}</p>}
      </form>
    </nav>
  )
}

export function FilmPageSummary({ data, singular = 'film', plural = 'films' }: {
  data: PageTotals; singular?: string; plural?: string
}) {
  if (!data.totalItems) return null
  return (
    <p className="catalog-page-summary">
      {data.totalItems.toLocaleString('en')} {data.totalItems === 1 ? singular : plural}
      {data.items.length > 0 && ` · Page ${data.page + 1} of ${data.totalPages}`}
    </p>
  )
}
