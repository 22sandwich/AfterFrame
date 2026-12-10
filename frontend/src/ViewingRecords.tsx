import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { useIdentityAction, writeWithCsrf } from './identity'
import { FilmPageSummary, NumberedPagination } from './FilmPagination'
import type { PageTotals } from './FilmPagination'
import { useI18n } from './i18n'
import { mediaTypeLabelKey } from './SeriesPages'

export type ViewingStatus = 'WATCHED' | 'WATCHLIST' | 'WATCHING' | 'DROPPED'
type ViewingRecord = { movieId: number; status: ViewingStatus; watchedOn: string | null }
type FilmEntry = {
  record: ViewingRecord
  title: string
  year: number | null
  mediaType?: string
  userRating?: number | null
  imdbRating?: number | null
  imdbVotes?: number | null
  currentSeason?: number | null
  currentEpisode?: number | null
  posterUrl?: string | null
}
type FilmPage = PageTotals<FilmEntry>
type ReadState<T> = { status: 'loading' | 'guest' | 'error' } | { status: 'ready'; data: T | null }

export const statusLabels = { WATCHED: 'Watched', WATCHLIST: 'Watchlist', WATCHING: 'Watching', DROPPED: 'Dropped' }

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

export function FilmViewingRecord({ movieId, mediaType }: { movieId: string; mediaType?: string }) {
  const { t } = useI18n()
  const path = `/api/me/movies/${movieId}`
  const state = usePrivateRecord<ViewingRecord>(path)
  return (
    <section className="catalog-section">
      <h2>{t('viewing.heading')}</h2>
      {state.status === 'guest' && <p><a href="/sign-in">{t('nav.signIn')}</a>{t('viewing.signInPrompt')}</p>}
      {state.status === 'loading' && <p role="status">{t('viewing.loading')}</p>}
      {state.status === 'error' && <p role="alert">{t('viewing.loadError')}</p>}
      {state.status === 'ready' && <ViewingForm path={path} initial={state.data} isSeries={Boolean(mediaType && mediaType !== 'MOVIE')} />}
    </section>
  )
}

export function RecentWatchedFilms({ mediaType = 'MOVIE' }: { mediaType?: 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY' }) {
  const { t } = useI18n()
  const state = usePrivateRecord<FilmPage>(`/api/me/movies?status=WATCHED&mediaType=${mediaType}`)
  if (state.status !== 'ready' || !state.data?.items.length) return null

  const viewAllLabel = mediaType === 'TV_SERIES' ? t('viewing.viewWatchedTv')
    : mediaType === 'ANIME' ? t('viewing.viewWatchedAnime')
    : mediaType === 'DOCUMENTARY' ? t('viewing.viewWatchedDoc')
    : t('viewing.viewWatched')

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
      <p><a href={`/my-films?status=WATCHED&mediaType=${mediaType}`}>{viewAllLabel}</a></p>
    </section>
  )
}

function ViewingForm({ path, initial, isSeries = false }: { path: string; initial: ViewingRecord | null; isSeries?: boolean }) {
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
        onChange={event => {
          const val = viewingStatus(event.currentTarget.value)
          if (val) setStatus(val)
        }}>
        <option value="WATCHLIST">{t('common.watchlist')}</option>
        {(isSeries || status === 'WATCHING') && <option value="WATCHING">{t('common.watching')}</option>}
        <option value="WATCHED">{t('common.watched')}</option>
        {(isSeries || status === 'DROPPED') && <option value="DROPPED">{t('common.dropped')}</option>}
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

function readStoredViewMode(key: string): 'grid' | 'list' {
  try {
    return window.localStorage.getItem(key) === 'list' ? 'list' : 'grid'
  } catch {
    return 'grid'
  }
}

function LibraryPosterCard({ entry, statusText }: { entry: FilmEntry; statusText: (s: ViewingStatus) => string }) {
  const { t } = useI18n()
  const [posterFailed, setPosterFailed] = useState(false)
  const { record, title, year, mediaType: itemType, userRating, imdbRating, currentSeason, currentEpisode, posterUrl } = entry
  const showPoster = Boolean(posterUrl) && !posterFailed
  return (
    <li className={showPoster ? 'recommendation-card has-poster' : 'recommendation-card'}>
      {showPoster && (
        <a className="film-poster-cover" href={`/movies/${record.movieId}`} tabIndex={-1} aria-hidden="true">
          <img src={posterUrl!} alt="" loading="lazy" decoding="async" onError={() => setPosterFailed(true)} />
        </a>
      )}
      <div className="recommendation-body">
        <h3>
          <a href={`/movies/${record.movieId}`}>{title}</a>
          {itemType && itemType !== 'MOVIE' && (
            <> <span className="media-type-badge">{t(mediaTypeLabelKey(itemType))}</span></>
          )}
        </h3>
        <div className="recommendation-details">
          <p>
            {[
              year ?? t('common.yearUnknown'),
              statusText(record.status),
              currentSeason != null && (currentEpisode ?? 0) > 0 ? `S${currentSeason}E${currentEpisode}` : null,
            ].filter(Boolean).join(' · ')}
          </p>
          {(userRating != null || imdbRating != null) && (
            <p>
              {userRating != null && <span className="user-rating">★ {userRating.toFixed(1)}</span>}
              {userRating != null && imdbRating != null && ' · '}
              {imdbRating != null && <span className="imdb-rating">IMDb {imdbRating.toFixed(1)}</span>}
            </p>
          )}
        </div>
      </div>
    </li>
  )
}

export function MyFilms({ params }: { params: URLSearchParams }) {
  const { t } = useI18n()
  const [viewMode, setViewMode] = useState<'grid' | 'list'>(() => readStoredViewMode('afterframe.libraryView'))
  const status = viewingStatus(params.get('status'))
  const rawMedia = params.get('mediaType')
  const mediaType: 'ALL' | 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY' =
    rawMedia === 'MOVIE' || rawMedia === 'TV_SERIES' || rawMedia === 'ANIME' || rawMedia === 'DOCUMENTARY'
      ? rawMedia : 'ALL'
  const filters = new URLSearchParams()
  if (status) filters.set('status', status)
  if (mediaType !== 'ALL') filters.set('mediaType', mediaType)
  const query = new URLSearchParams(filters)
  query.set('page', params.get('page') ?? '0')
  query.set('size', '18')
  const state = usePrivateRecord<FilmPage>(`/api/me/movies?${query}`)
  const page = state.status === 'ready' ? state.data : null

  function changeViewMode(next: 'grid' | 'list') {
    setViewMode(next)
    try {
      window.localStorage.setItem('afterframe.libraryView', next)
    } catch {
      // ignore storage errors
    }
  }

  function statusText(s: ViewingStatus) {
    if (s === 'WATCHED') return t('common.watched')
    if (s === 'WATCHING') return t('common.watching')
    if (s === 'DROPPED') return t('common.dropped')
    return t('common.watchlist')
  }

  function mediaHref(nextMedia: 'ALL' | 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY') {
    const p = new URLSearchParams()
    if (status) p.set('status', status)
    if (nextMedia !== 'ALL') p.set('mediaType', nextMedia)
    const qs = p.toString()
    return qs ? `/my-films?${qs}` : '/my-films'
  }

  const mediaTabs: readonly { value: 'ALL' | 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'; label: string }[] = [
    { value: 'ALL', label: t('common.all') },
    { value: 'MOVIE', label: t('media.moviesPlural') },
    { value: 'TV_SERIES', label: t('media.tvSeries') },
    { value: 'ANIME', label: t('media.anime') },
    { value: 'DOCUMENTARY', label: t('media.documentary') },
  ]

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
          <div className="view-toolbar">
            <nav className="collection-chip-row my-films-media-tabs" aria-label={t('series.mediaFilterAria')}>
              {mediaTabs.map(tab => (
                <a
                  key={tab.value}
                  href={mediaHref(tab.value)}
                  className={`collection-chip ${mediaType === tab.value ? 'active' : ''}`}
                  aria-current={mediaType === tab.value ? 'page' : undefined}
                >
                  {tab.label}
                </a>
              ))}
            </nav>
            <div className="view-toggle" role="group" aria-label={t('common.viewModeAria')}>
              <button
                type="button"
                className={viewMode === 'grid' ? 'active' : undefined}
                aria-pressed={viewMode === 'grid'}
                onClick={() => changeViewMode('grid')}
              >
                {t('common.viewGrid')}
              </button>
              <button
                type="button"
                className={viewMode === 'list' ? 'active' : undefined}
                aria-pressed={viewMode === 'list'}
                onClick={() => changeViewMode('list')}
              >
                {t('common.viewList')}
              </button>
            </div>
          </div>
          <ViewingStatusFilters path="/my-films" status={status} mediaType={mediaType === 'ALL' ? undefined : mediaType} includeSeriesStatuses={mediaType !== 'MOVIE'} />
          <FilmPageSummary data={page} mediaType={mediaType} />
          {page.items.length ? (
            viewMode === 'grid' ? (
              <ul className="catalog-grid">
                {page.items.map(entry => (
                  <LibraryPosterCard key={entry.record.movieId} entry={entry} statusText={statusText} />
                ))}
              </ul>
            ) : (
              <ul className="film-list">
                {page.items.map(({ record, title, year, mediaType: itemType, userRating, imdbRating, currentSeason, currentEpisode }) => (
                  <li key={record.movieId}>
                    <div>
                      <h3>
                        <a href={`/movies/${record.movieId}`}>{title}</a>
                        {itemType && itemType !== 'MOVIE' && (
                          <> <span className="media-type-badge">{t(mediaTypeLabelKey(itemType))}</span></>
                        )}
                      </h3>
                    </div>
                    <p>
                      {[
                        year ?? t('common.yearUnknown'),
                        statusText(record.status),
                        record.watchedOn,
                        currentSeason != null && (currentEpisode ?? 0) > 0 ? `S${currentSeason}E${currentEpisode}` : null,
                      ].filter(Boolean).join(' · ')}
                      {userRating != null && <> · <span className="user-rating">★ {userRating.toFixed(1)}</span></>}
                      {imdbRating != null && <> · <span className="imdb-rating">IMDb {imdbRating.toFixed(1)}</span></>}
                    </p>
                  </li>
                ))}
              </ul>
            )
          ) : <p className="notice" role="status">{page.totalItems ? t('myFilms.emptyPage') : t('myFilms.emptyView')}</p>}
          <NumberedPagination data={page} params={filters} label={t('myFilms.pagesAria')} resultsId="saved-films" />
        </section>
      )}
    </section>
  )
}

export function viewingStatus(value: string | null): ViewingStatus | null {
  return value === 'WATCHED' || value === 'WATCHLIST' || value === 'WATCHING' || value === 'DROPPED' ? value : null
}

export function ViewingStatusFilters({ path, status, mediaType, includeSeriesStatuses = false }: {
  path: string; status: ViewingStatus | null; mediaType?: string; includeSeriesStatuses?: boolean
}) {
  const { t } = useI18n()
  const options: readonly (ViewingStatus | null)[] = includeSeriesStatuses
    ? [null, 'WATCHING', 'WATCHED', 'WATCHLIST', 'DROPPED']
    : [null, 'WATCHED', 'WATCHLIST']
  function href(filter: ViewingStatus | null) {
    const p = new URLSearchParams()
    if (filter) p.set('status', filter)
    if (mediaType) p.set('mediaType', mediaType)
    const qs = p.toString()
    return qs ? `${path}?${qs}` : path
  }
  return (
    <nav className="account-links" aria-label={t('viewing.statusAria')}>
      {options.map(filter => (
        <a key={filter ?? 'all'} href={href(filter)}
          aria-current={status === filter ? 'page' : undefined}>
          {filter === 'WATCHED' ? t('common.watched')
            : filter === 'WATCHLIST' ? t('common.watchlist')
            : filter === 'WATCHING' ? t('common.watching')
            : filter === 'DROPPED' ? t('common.dropped')
            : t('common.all')}
        </a>
      ))}
    </nav>
  )
}
