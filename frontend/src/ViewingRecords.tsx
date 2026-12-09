import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { useIdentityAction, writeWithCsrf } from './identity'
import { FilmPageSummary, NumberedPagination } from './FilmPagination'
import type { PageTotals } from './FilmPagination'
import { useI18n } from './i18n'

export type ViewingStatus = 'WATCHED' | 'WATCHLIST'
type ViewingRecord = { movieId: number; status: ViewingStatus; watchedOn: string | null }
type FilmEntry = {
  record: ViewingRecord
  title: string
  year: number | null
  userRating?: number | null
  imdbRating?: number | null
  imdbVotes?: number | null
}
type FilmPage = PageTotals<FilmEntry>
type ReadState<T> = { status: 'loading' | 'guest' | 'error' } | { status: 'ready'; data: T | null }

export const statusLabels = { WATCHED: 'Watched', WATCHLIST: 'Watchlist' }

export function usePrivateRecord<T>(path: string, timeoutMs = 10000) {
  const [state, setState] = useState<ReadState<T>>({ status: 'loading' })

  useEffect(() => {
    let active: AbortController | undefined
    async function load() {
      active?.abort()
      const controller = new AbortController()
      active = controller
      setState({ status: 'loading' })
      try {
        const response = await fetch(path, {
          cache: 'no-store',
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(timeoutMs)]),
        })
        if (controller.signal.aborted) return
        if (response.ok) {
          const data: T | null = response.status === 204 ? null : await response.json()
          if (!controller.signal.aborted) setState({ status: 'ready', data })
        } else {
          setState({ status: response.status === 401 ? 'guest' : 'error' })
        }
      } catch {
        if (!controller.signal.aborted) setState({ status: 'error' })
      }
    }
    function restore(event: PageTransitionEvent) {
      if (event.persisted) void load()
    }
    void load()
    window.addEventListener('pageshow', restore)
    return () => {
      active?.abort()
      window.removeEventListener('pageshow', restore)
    }
  }, [path, timeoutMs])
  return state
}

export function FilmViewingRecord({ movieId }: { movieId: string }) {
  const { t } = useI18n()
  const path = `/api/me/movies/${movieId}`
  const state = usePrivateRecord<ViewingRecord>(path)
  return (
    <section className="catalog-section">
      <h2>{t('viewing.heading')}</h2>
      {state.status === 'guest' && <p><a href="/sign-in">{t('nav.signIn')}</a>{t('viewing.signInPrompt')}</p>}
      {state.status === 'loading' && <p role="status">{t('viewing.loading')}</p>}
      {state.status === 'error' && <p role="alert">{t('viewing.loadError')}</p>}
      {state.status === 'ready' && <ViewingForm path={path} initial={state.data} />}
    </section>
  )
}

export function RecentWatchedFilms() {
  const { t } = useI18n()
  const state = usePrivateRecord<FilmPage>('/api/me/movies?status=WATCHED')
  if (state.status !== 'ready' || !state.data?.items.length) return null

  return (
    <section className="catalog-section" aria-labelledby="recently-watched">
      <h2 id="recently-watched">{t('viewing.recentHeading')}</h2>
      <ul className="film-list">
        {state.data.items.slice(0, 3).map(({ record, title, year, userRating, imdbRating }) => (
          <li key={record.movieId}>
            <h3><a href={`/movies/${record.movieId}`}>{title}</a></h3>
            <p className="film-meta">
              <span>{year ?? t('common.yearUnknown')}</span>
              {userRating != null && <span className="user-rating">★ {userRating.toFixed(1)}</span>}
              {imdbRating != null && <span className="imdb-rating">IMDb {imdbRating.toFixed(1)}</span>}
            </p>
          </li>
        ))}
      </ul>
      <p><a href="/my-films?status=WATCHED">{t('viewing.viewWatched')}</a></p>
    </section>
  )
}

function ViewingForm({ path, initial }: { path: string; initial: ViewingRecord | null }) {
  const { t } = useI18n()
  const [record, setRecord] = useState(initial)
  const [status, setStatus] = useState<ViewingStatus>(initial?.status ?? 'WATCHLIST')
  const [date, setDate] = useState(initial?.watchedOn ?? '')
  const [message, setMessage] = useState('')
  const { pending, error, run } = useIdentityAction()

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setMessage('')
    void run(async () => {
      const response = await writeWithCsrf(path, 'PUT', { status, watchedOn: status === 'WATCHED' ? date || null : null })
      const updated: ViewingRecord = await response.json()
      setRecord(updated)
      setDate(updated.watchedOn ?? '')
      setMessage(t('viewing.saved'))
    })
  }

  function remove() {
    setMessage('')
    void run(async () => {
      await writeWithCsrf(path, 'DELETE')
      setRecord(null)
      setStatus('WATCHLIST')
      setDate('')
      setMessage(t('viewing.removed'))
    })
  }

  return (
    <form className="account-form" onSubmit={save}>
      {!record && !message && <p>{t('viewing.empty')}</p>}
      <label>{t('viewing.status')}<select name="status" value={status} disabled={pending}
        onChange={event => setStatus(event.currentTarget.value === 'WATCHED' ? 'WATCHED' : 'WATCHLIST')}>
        <option value="WATCHLIST">{t('common.watchlist')}</option>
        <option value="WATCHED">{t('common.watched')}</option>
      </select></label>
      {status === 'WATCHED' && <label>{t('viewing.watchedOn')}<input name="watchedOn" type="date" value={date}
        disabled={pending} onChange={event => setDate(event.currentTarget.value)} /></label>}
      <div className="account-links">
        <button disabled={pending}>{t('viewing.save')}</button>
        {record && <button type="button" className="text-button" disabled={pending} onClick={remove}>{t('viewing.remove')}</button>}
      </div>
      {message && <p role="status">{message}</p>}
      {error && <p role="alert">{error}</p>}
    </form>
  )
}

export function MyFilms({ params }: { params: URLSearchParams }) {
  const { t } = useI18n()
  const status = viewingStatus(params.get('status'))
  const filters = new URLSearchParams()
  if (status) filters.set('status', status)
  const query = new URLSearchParams(filters)
  query.set('page', params.get('page') ?? '0')
  const state = usePrivateRecord<FilmPage>(`/api/me/movies?${query}`)
  const page = state.status === 'ready' ? state.data : null

  return (
    <section className="hero">
      <div className="dna-header">
        <h1>{t('myFilms.title')}</h1>
        <div className="dna-header-links">
          <a href="/cinematic-dna">{t('dna.title')}</a>
          <a href="/taste-grid">{t('grid.title')}</a>
        </div>
      </div>
      {state.status === 'guest' && <p><a href="/sign-in">{t('nav.signIn')}</a>{t('myFilms.signInPrompt')}</p>}
      {state.status === 'loading' && <p role="status">{t('myFilms.loading')}</p>}
      {state.status === 'error' && <p role="alert">{t('myFilms.loadError')}</p>}
      {page && (
        <section id="saved-films" className="catalog-section" aria-label={t('myFilms.sectionAria')}>
          <ViewingStatusFilters path="/my-films" status={status} />
          <FilmPageSummary data={page} />
          {page.items.length ? (
            <ul className="film-list">
              {page.items.map(({ record, title, year, userRating, imdbRating }) => (
                <li key={record.movieId}>
                  <h3><a href={`/movies/${record.movieId}`}>{title}</a></h3>
                  <p>
                    {[year ?? t('common.yearUnknown'), record.status === 'WATCHED' ? t('common.watched') : t('common.watchlist'), record.watchedOn].filter(Boolean).join(' · ')}
                    {userRating != null && <> · <span className="user-rating">★ {userRating.toFixed(1)}</span></>}
                    {imdbRating != null && <> · <span className="imdb-rating">IMDb {imdbRating.toFixed(1)}</span></>}
                  </p>
                </li>
              ))}
            </ul>
          ) : <p className="notice" role="status">{page.totalItems ? t('myFilms.emptyPage') : t('myFilms.emptyView')}</p>}
          <NumberedPagination data={page} params={filters} label={t('myFilms.pagesAria')} resultsId="saved-films" />
        </section>
      )}
    </section>
  )
}

export function viewingStatus(value: string | null): ViewingStatus | null {
  return value === 'WATCHED' || value === 'WATCHLIST' ? value : null
}

export function ViewingStatusFilters({ path, status }: { path: string; status: ViewingStatus | null }) {
  const { t } = useI18n()
  return (
    <nav className="account-links" aria-label={t('viewing.statusAria')}>
      {([null, 'WATCHED', 'WATCHLIST'] as const).map(filter => (
        <a key={filter ?? 'all'} href={filter ? `${path}?status=${filter}` : path}
          aria-current={status === filter ? 'page' : undefined}>
          {filter === 'WATCHED' ? t('common.watched') : filter === 'WATCHLIST' ? t('common.watchlist') : t('common.all')}
        </a>
      ))}
    </nav>
  )
}
