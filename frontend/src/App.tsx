import { useCallback, useEffect, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { AccountNav, Register, SignIn } from './AccountPages'
import { AccountProfile } from './AccountProfile'
import { AdminInvitations } from './AdminInvitations'
import { AdminConsole } from './AdminConsole'
import { AdminAuditLogs } from './AdminAuditLogs'
import { AdminUserDetails, AdminUsers } from './AdminUsers'
import { AdminCatalogDirectory, CatalogEntryEditor } from './AdminCatalog'
import { AdminSettings } from './AdminSettings'
import { useSiteStatus } from './siteStatus'
import { AdminSystem } from './AdminSystem'
import { AdminAiUsage } from './AdminAiUsage'
import { AdminAssets } from './AdminAssets'
import { AdminCatalogImports } from './AdminCatalogImports'
import { FilmViewingRecord, MyFilms, RecentWatchedFilms, usePrivateRecord, viewingStatus, ViewingStatusFilters } from './ViewingRecords'
import { FilmJournal, ratings } from './FilmJournal'
import { FilmPageSummary, NumberedPagination } from './FilmPagination'
import type { PageTotals } from './FilmPagination'
import type { ViewingStatus } from './ViewingRecords'
import { PasswordReset } from './PasswordReset'
import { PrivacyNotice } from './PrivacyNotice'
import { RecommendationPromptForm } from './RecommendationPromptForm'
import type { AskResult } from './RecommendationPromptForm'
import { DirectorPortrait } from './CatalogArtwork'
import { DirectorAffinityPage } from './DirectorAffinity'
import { FriendsPage, FriendMovieRatings, MemberProfilePage } from './FriendsPages'
import { MovieMatchPage } from './MovieMatchPage'
import { CollectionDetailPage, CollectionsPage, FilmCollectionsWidget } from './CollectionsPages'
import { CinematicDnaPage } from './CinematicDnaPage'
import { TasteGridPage } from './TasteGridPage'
import { FilmCompatibilityPage } from './FilmCompatibilityPage'
import { SeriesTrackingWidget, mediaTypeLabelKey } from './SeriesPages'
import { field, useIdentityAction, writeWithCsrf } from './identity'
import type { Member } from './identity'
import { useI18n } from './i18n'

type Director = { id: number; name: string; wikidataQid?: string | null; portraitUrl?: string | null }
type Film = {
  id: number
  title: string
  originalTitle: string | null
  year: number | null
  runtimeMinutes: number | null
  directors: Director[]
  imdbRating?: number | null
  imdbVotes?: number | null
  posterUrl?: string | null
  mediaType?: string
  totalSeasons?: number | null
}
type FilmPage = { items: Film[]; page: number; size: number; hasMore: boolean }
type CountedFilmPage = PageTotals<Film> & { size: number }
type DirectorEvidence = { directorId: number; ratedFilmCount: number }
type FeatureEvidence = { featureType: string; label: string; matchedFilmCount: number }
type QualityPriorEvidence = { averageRating: number; numVotes: number }
type RecommendationPage = CountedFilmPage & {
  maxRuntimeMinutes?: number | null
  directorEvidence?: Readonly<Partial<Record<number, DirectorEvidence>>>
  watchlistEvidence?: Readonly<Partial<Record<number, number>>>
  featureEvidence?: Readonly<Partial<Record<number, FeatureEvidence>>>
  qualityPriorEvidence?: Readonly<Partial<Record<number, QualityPriorEvidence>>>
}
type CuratedRecommendations = {
  mode: 'openai' | 'cold_start' | 'fallback' | 'empty' | 'unavailable'
  cached: boolean
  items: Film[]
  reasons: Readonly<Partial<Record<number, string>>>
  generatedAt: string | null
  notice: string | null
}
type Source = { provider: string; itemId: string; url: string; license: string; licenseUrl: string }
type FilmDetails = { movie: Film; sources: Source[]; genres?: string[]; countries?: string[] }
type DirectorDetails = { director: Director; sources: Source[]; collectedFilms: CountedFilmPage }
type FilmStatuses = Readonly<Partial<Record<number, ViewingStatus>>>
type MemberDirectorDetails = DirectorDetails & { viewingStatuses: FilmStatuses }

type CatalogState<T> =
  | { status: 'loading' }
  | { status: 'ready'; data: T }
  | { status: 'error'; message: string; retryable: boolean }

function CatalogRequest<T>({ endpoint, children }: { endpoint: string; children: (data: T) => ReactNode }) {
  const { t } = useI18n()
  const [attempt, retry] = useState(0)
  const [state, setState] = useState<CatalogState<T>>({ status: 'loading' })

  useEffect(() => {
    const controller = new AbortController()
    const timeout = AbortSignal.timeout(10000)

    async function load() {
      try {
        const response = await fetch(endpoint, {
          headers: { Accept: 'application/json, application/problem+json' },
          signal: AbortSignal.any([controller.signal, timeout]),
        })
        if (!response.ok) {
          const contentType = response.headers.get('Content-Type') ?? ''
          const problem = contentType.includes('application/problem+json') ? await response.json() : null
          const detail = typeof problem?.detail === 'string' ? problem.detail : null
          if (controller.signal.aborted) return
          setState({
            status: 'error',
            message: response.status >= 500 ? t('common.catalogLoadError')
              : response.status === 404 ? t('common.catalogNotFound')
              : detail ?? t('common.catalogLoadError'),
            retryable: response.status >= 500,
          })
          return
        }
        const data: T = await response.json()
        if (!controller.signal.aborted) setState({ status: 'ready', data })
      } catch {
        if (!controller.signal.aborted) setState({ status: 'error', message: t('common.catalogLoadError'), retryable: true })
      }
    }
    void load()
    return () => controller.abort()
  }, [endpoint, attempt, t])

  if (state.status === 'loading') return <p className="notice" role="status">{t('common.loadingCatalog')}</p>
  if (state.status === 'error') {
    return (
      <div className="notice">
        <p role="alert">{state.message}</p>
        {state.retryable && (
          <button type="button" onClick={() => {
            setState({ status: 'loading' })
            retry(value => value + 1)
          }}>
            {t('common.tryAgain')}
          </button>
        )}
      </div>
    )
  }
  return children(state.data)
}

function DirectorLinks({ directors }: { directors: Director[] }) {
  const { t } = useI18n()
  if (!directors.length) return <span>{t('common.directorUnknown')}</span>
  return directors.map((director, index) => (
    <span key={director.id}>
      {index > 0 && ', '}
      <a href={`/directors/${director.id}`}>{director.name}</a>
    </span>
  ))
}

type MovieStatusBadge = { status: ViewingStatus | null; userRating: number | null }
type CatalogStatusMap = Partial<Record<number, MovieStatusBadge>>

function useCatalogStatuses(films: readonly Film[]): CatalogStatusMap {
  const [badges, setBadges] = useState<CatalogStatusMap>({})
  const key = films.map(f => f.id).join(',')
  useEffect(() => {
    if (!key) { setBadges({}); return }
    const controller = new AbortController()
    fetch(`/api/me/movies/statuses?ids=${encodeURIComponent(key)}`, { signal: controller.signal, cache: 'no-store' })
      .then(res => res.ok ? res.json() : {})
      .then((data: CatalogStatusMap) => setBadges(data ?? {}))
      .catch(() => {})
    return () => controller.abort()
  }, [key])
  return badges
}

function StatusBadgeLabel({ badge }: { badge: MovieStatusBadge }) {
  const { t } = useI18n()
  const statusText = badge.status === 'WATCHED' ? t('common.watched')
    : badge.status === 'WATCHLIST' ? t('common.watchlist')
    : badge.status === 'WATCHING' ? t('common.watching')
    : badge.status === 'DROPPED' ? t('common.dropped')
    : null
  return (
    <>
      {statusText}
      {statusText && badge.userRating != null && ' · '}
      {badge.userRating != null && <span className="user-rating">★ {badge.userRating.toFixed(1)}</span>}
    </>
  )
}

function FilmList({ films, statuses, statusBadges, showMediaBadge = false }: {
  films: readonly Film[]; statuses?: FilmStatuses; statusBadges?: CatalogStatusMap; showMediaBadge?: boolean
}) {
  const { t } = useI18n()
  return (
    <ul className="film-list">
      {films.map(film => {
        const status = statuses?.[film.id]
        const badge = statusBadges?.[film.id]
        return (
          <li key={film.id}>
            <div>
              <h3>
                <a href={`/movies/${film.id}`}>{film.title}</a>
                {showMediaBadge && (
                  <> <span className="media-type-badge">{t(mediaTypeLabelKey(film.mediaType ?? 'MOVIE'))}</span></>
                )}
              </h3>
              {film.originalTitle && film.originalTitle !== film.title && <p>{film.originalTitle}</p>}
            </div>
            <p className="film-meta">
              <span>{film.year ?? t('common.yearUnknown')}</span>
              <span><DirectorLinks directors={film.directors} /></span>
              {film.imdbRating != null && <span className="imdb-rating">IMDb {film.imdbRating.toFixed(1)}</span>}
              {badge ? (
                <span className="film-status"><StatusBadgeLabel badge={badge} /></span>
              ) : status ? (
                <span className="film-status">{status === 'WATCHED' ? t('common.watched') : t('common.watchlist')}</span>
              ) : null}
            </p>
          </li>
        )
      })}
    </ul>
  )
}

function FilmCard({ film, heading: Heading = 'h2', statusBadge, children }: {
  film: Film; heading?: 'h2' | 'h3'; statusBadge?: MovieStatusBadge; children?: ReactNode
}) {
  const { t } = useI18n()
  const [posterFailed, setPosterFailed] = useState(false)
  const showPoster = Boolean(film.posterUrl) && !posterFailed
  return (
    <li className={showPoster ? 'recommendation-card has-poster' : 'recommendation-card'}>
      {showPoster && (
        <a className="film-poster-cover" href={`/movies/${film.id}`} tabIndex={-1} aria-hidden="true">
          <img src={film.posterUrl!} alt="" loading="lazy" decoding="async" onError={() => setPosterFailed(true)} />
          {statusBadge && (
            <span className={`poster-status-badge status-${(statusBadge.status ?? 'RATED').toLowerCase()}`}>
              <StatusBadgeLabel badge={statusBadge} />
            </span>
          )}
        </a>
      )}
      <div className="recommendation-body">
        <Heading><a href={`/movies/${film.id}`}>{film.title}</a></Heading>
        <div className="recommendation-details">
          <p>
            {film.year ?? t('common.yearUnknown')}
            {film.mediaType && film.mediaType !== 'MOVIE' ? (
              film.totalSeasons != null && film.totalSeasons > 0 ? (
                <> · {t(film.totalSeasons === 1 ? 'common.seasonSingular' : 'common.seasonPlural', { count: film.totalSeasons })}</>
              ) : null
            ) : (
              <> · {film.runtimeMinutes === null ? t('common.runtimeUnknown') : t('common.minutes', { minutes: film.runtimeMinutes })}</>
            )}
            {film.imdbRating != null && <> · <span className="imdb-rating">IMDb {film.imdbRating.toFixed(1)}</span></>}
          </p>
          <p><DirectorLinks directors={film.directors} /></p>
          {!showPoster && statusBadge && (
            <p><span className="film-status"><StatusBadgeLabel badge={statusBadge} /></span></p>
          )}
        </div>
      </div>
      {children && <div className="recommendation-card-extra">{children}</div>}
    </li>
  )
}

function CatalogGridWithStatuses({ films }: { films: readonly Film[] }) {
  const badges = useCatalogStatuses(films)
  return (
    <ul className="catalog-grid">
      {films.map(film => <FilmCard key={film.id} film={film} heading="h3" statusBadge={badges[film.id]} />)}
    </ul>
  )
}

function FilmListWithStatuses({ films, showMediaBadge = false }: { films: readonly Film[]; showMediaBadge?: boolean }) {
  const badges = useCatalogStatuses(films)
  return <FilmList films={films} statusBadges={badges} showMediaBadge={showMediaBadge} />
}

function FilmDetailPoster({ title, posterUrl }: { title: string; posterUrl?: string | null }) {
  const { t } = useI18n()
  const [failed, setFailed] = useState(false)
  if (!posterUrl || failed) return null
  return (
    <figure className="catalog-artwork film-detail-poster">
      <img src={posterUrl} alt={t('film.posterAlt', { title })} decoding="async" onError={() => setFailed(true)} />
    </figure>
  )
}

function RecommendationCard({ film, evidence, watchlistDirectorId, featureEvidence, qualityPrior, runtimeLimit }: {
  film: Film
  evidence?: DirectorEvidence
  watchlistDirectorId?: number
  featureEvidence?: FeatureEvidence
  qualityPrior?: QualityPriorEvidence
  runtimeLimit: number | null
}) {
  const { t } = useI18n()
  const director = film.directors.find(item => item.id === evidence?.directorId)
  const watchlistDirector = film.directors.find(item => item.id === watchlistDirectorId)
  const fitsRuntime = runtimeLimit !== null && film.runtimeMinutes !== null && film.runtimeMinutes <= runtimeLimit
  const hasReason = Boolean(fitsRuntime || (director && evidence) || featureEvidence || watchlistDirector || qualityPrior)
  return (
    <FilmCard film={film}>
      <div className="recommendation-reason">
        {fitsRuntime && <p>{t('rec.fitsRuntime', { limit: runtimeLimit! })}</p>}
        {director && evidence && (() => {
          const params = {
            count: evidence.ratedFilmCount,
            unit: evidence.ratedFilmCount === 1 ? t('common.filmSingular') : t('common.filmPlural'),
          }
          return (
            <p>{t('rec.directorEvidencePrefix', params)}<a href={`/directors/${director.id}`}>{director.name}</a>{t('rec.directorEvidenceSuffix', params)}</p>
          )
        })()}
        {featureEvidence && (
          <p>{t('rec.featureEvidence', {
            label: featureEvidence.label,
            count: featureEvidence.matchedFilmCount,
            unit: featureEvidence.matchedFilmCount === 1 ? t('rec.ratedFilmSingular') : t('rec.ratedFilmPlural'),
          })}</p>
        )}
        {watchlistDirector && (
          <p>{t('rec.watchlistPrefix')}<a href={`/directors/${watchlistDirector.id}`}>{watchlistDirector.name}</a>{t('rec.watchlistSuffix')}</p>
        )}
        {qualityPrior && (
          <p>{t('rec.qualityPrior', { rating: qualityPrior.averageRating.toFixed(1) })}</p>
        )}
        {!hasReason && <p>{t('rec.unwatchedFallback')}</p>}
      </div>
    </FilmCard>
  )
}

function CuratedRecommendationsSection({ maxRuntime, mediaScope, onVisibleIds }: {
  maxRuntime: string
  mediaScope: string
  onVisibleIds: (ids: readonly number[]) => void
}) {
  const { t, locale } = useI18n()
  const params = new URLSearchParams({ locale, mediaScope })
  if (maxRuntime) params.set('maxRuntimeMinutes', maxRuntime)
  const query = `?${params}`
  const initial = usePrivateRecord<CuratedRecommendations>(`/api/me/recommendations/curated${query}`, 20000)
  const [override, setOverride] = useState<CuratedRecommendations | null>(null)
  const { pending, error, run } = useIdentityAction()

  useEffect(() => {
    setOverride(null)
  }, [query])

  const data = initial.status === 'ready' ? (override ?? initial.data) : null

  useEffect(() => {
    if (initial.status !== 'ready') return
    if (data?.mode === 'openai' && data.items.length > 0) {
      onVisibleIds(data.items.map(item => item.id))
    } else {
      onVisibleIds([])
    }
  }, [initial.status, data, onVisibleIds])

  if (!data) return null
  if (data.mode === 'unavailable' || data.mode === 'empty') return null

  function refresh() {
    void run(async () => {
      const response = await writeWithCsrf(`/api/me/recommendations/curated/refresh${query}`, 'POST', undefined, 25000)
      setOverride(await response.json())
    })
  }

  if (data.mode === 'cold_start') {
    return data.notice ? <p className="notice">{data.notice}</p> : null
  }
  if (data.mode === 'fallback') {
    return (
      <div className="curated-header">
        {data.notice && <p className="notice">{data.notice}</p>}
        <button type="button" className="text-button" disabled={pending} onClick={refresh}>
          {pending ? t('rec.refreshing') : t('rec.refreshPicks')}
        </button>
      </div>
    )
  }

  return (
    <section className="catalog-section" aria-labelledby="ai-curated-heading">
      <div className="curated-header">
        <div>
          <h2 id="ai-curated-heading">{t('rec.curatedHeading')}</h2>
          <p className="catalog-page-summary">
            {data.cached ? t('rec.curatedCached') : t('rec.curatedFresh')}
          </p>
        </div>
        <button type="button" className="text-button" disabled={pending} onClick={refresh}>
          {pending ? t('rec.refreshing') : t('rec.refreshPicks')}
        </button>
      </div>
      {error && <p className="notice" role="alert">{error}</p>}
      <ul className="recommendation-grid">
        {data.items.map(film => (
          <FilmCard key={film.id} film={film} heading="h3">
            {data.reasons[film.id] && (
              <div className="recommendation-reason">
                <p>{data.reasons[film.id]}</p>
              </div>
            )}
          </FilmCard>
        ))}
      </ul>
    </section>
  )
}

function AskResultsSection({ result, onClear }: { result: AskResult<Film>; onClear: () => void }) {
  const { t } = useI18n()
  const { filters, items, reasons, notice, prompt } = result
  const chips: string[] = []
  if (filters.maxRuntimeMinutes !== null) chips.push(`≤ ${t('common.minutes', { minutes: filters.maxRuntimeMinutes })}`)
  if (filters.minYear !== null && filters.maxYear !== null) chips.push(`${filters.minYear}–${filters.maxYear}`)
  else if (filters.minYear !== null) chips.push(t('rec.askFromYear', { year: filters.minYear }))
  else if (filters.maxYear !== null) chips.push(t('rec.askUpToYear', { year: filters.maxYear }))
  if (filters.languages?.length) chips.push(filters.languages.join(', '))
  if (filters.countries?.length) chips.push(filters.countries.join(', '))
  if (filters.keywords.length) chips.push(filters.keywords.join(', '))

  return (
    <section className="catalog-section" aria-labelledby="ai-ask-results-heading">
      <div className="curated-header">
        <div>
          <h2 id="ai-ask-results-heading">{t('rec.askHeading', { prompt })}</h2>
          {chips.length > 0 && <p className="catalog-page-summary">{t('rec.askFilters', { filters: chips.join(' · ') })}</p>}
        </div>
        <button type="button" className="text-button" onClick={onClear}>{t('rec.askClear')}</button>
      </div>
      {notice && <p className="notice" role="status">{notice}</p>}
      {items.length > 0 && (
        <ul className="recommendation-grid">
          {items.map(film => (
            <FilmCard key={film.id} film={film} heading="h3">
              {reasons[film.id] && (
                <div className="recommendation-reason">
                  <p>{reasons[film.id]}</p>
                </div>
              )}
            </FilmCard>
          ))}
        </ul>
      )}
    </section>
  )
}

function RecommendationsPage({ params }: { params: URLSearchParams }) {
  const { t } = useI18n()
  const rawScope = params.get('mediaScope') ?? 'MOVIE'
  const mediaScope: 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY' =
    rawScope === 'TV_SERIES' || rawScope === 'ANIME' || rawScope === 'DOCUMENTARY' ? rawScope : 'MOVIE'
  const maxRuntime = mediaScope === 'MOVIE' ? (params.get('maxRuntimeMinutes') ?? '') : ''
  const page = params.get('page')
  const isFirstPage = page === null || page === '0'
  const [askResult, setAskResult] = useState<AskResult<Film> | null>(null)
  const [curatedIds, setCuratedIds] = useState<readonly number[]>([])
  const updateCuratedIds = useCallback((next: readonly number[]) => {
    setCuratedIds(prev => (prev.length === next.length && prev.every((id, i) => id === next[i]) ? prev : next))
  }, [])
  const filters = new URLSearchParams()
  if (maxRuntime) filters.set('maxRuntimeMinutes', maxRuntime)
  if (mediaScope !== 'MOVIE') filters.set('mediaScope', mediaScope)
  const query = new URLSearchParams(filters)
  if (page !== null) query.set('page', page)
  query.set('size', '6')
  if (isFirstPage && !askResult && curatedIds.length > 0) {
    query.set('exclude', curatedIds.join(','))
  }
  const state = usePrivateRecord<RecommendationPage>(`/api/me/recommendations/candidates?${query}`, 25000)
  const [lastResult, setLastResult] = useState<RecommendationPage | null>(null)
  useEffect(() => {
    if (state.status === 'ready') setLastResult(state.data)
    if (state.status === 'guest') setLastResult(null)
  }, [state])
  const result = state.status === 'ready' ? state.data : (state.status === 'loading' ? lastResult : null)
  const requestedLimit = Number(maxRuntime)
  const fallbackLimit = Number.isInteger(requestedLimit) && requestedLimit > 0 && requestedLimit <= 2147483647
    ? requestedLimit : null
  const appliedLimit = result?.maxRuntimeMinutes === undefined ? fallbackLimit : result.maxRuntimeMinutes
  const curatedIdSet = isFirstPage && !askResult ? new Set(curatedIds) : null
  const visibleCatalogItems = result
    ? (curatedIdSet && curatedIdSet.size > 0 ? result.items.filter(film => !curatedIdSet.has(film.id)) : result.items)
    : []

  const scopeTabs: readonly { value: 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'; label: string }[] = [
    { value: 'MOVIE', label: t('media.moviesPlural') },
    { value: 'TV_SERIES', label: t('media.tvSeries') },
    { value: 'ANIME', label: t('media.anime') },
    { value: 'DOCUMENTARY', label: t('media.documentary') },
  ]

  function scopeHref(nextScope: 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY') {
    if (nextScope === 'MOVIE') return '/recommendations'
    return `/recommendations?mediaScope=${nextScope}`
  }

  return (
    <>
      <section className="hero">
        <h1>{t('rec.title')}</h1>
        <nav className="collection-chip-row rec-media-tabs" aria-label={t('series.mediaFilterAria')}>
          {scopeTabs.map(tab => (
            <a
              key={tab.value}
              href={scopeHref(tab.value)}
              className={`collection-chip ${mediaScope === tab.value ? 'active' : ''}`}
              aria-current={mediaScope === tab.value ? 'page' : undefined}
            >
              {tab.label}
            </a>
          ))}
        </nav>
        {result && <RecommendationPromptForm<Film> mediaScope={mediaScope} onAskResult={setAskResult} />}
        {mediaScope === 'MOVIE' && (result || state.status === 'error') && (
          <form className="recommendation-filter" action="/recommendations" method="get">
            <label>
              <span>{t('rec.maxRuntime')}</span>
              <input name="maxRuntimeMinutes" type="number" min="1" max="2147483647" step="1"
                defaultValue={maxRuntime} placeholder={t('rec.noLimit')} />
            </label>
            <button>{t('rec.applyFilter')}</button>
            {maxRuntime && <a href="/recommendations">{t('rec.clearFilter')}</a>}
          </form>
        )}
        {state.status === 'guest' && <p className="notice"><a href="/sign-in">{t('nav.signIn')}</a>{t('rec.signInPrompt')}</p>}
        {state.status === 'loading' && !result && <p className="notice" role="status">{t('rec.loading')}</p>}
        {state.status === 'error' && (
          <div className="notice">
            <p role="alert">{t('rec.loadError')}</p>
            <button type="button" onClick={() => window.location.reload()}>{t('common.tryAgain')}</button>
          </div>
        )}
      </section>
      {askResult && <AskResultsSection result={askResult} onClear={() => setAskResult(null)} />}
      {state.status !== 'guest' && isFirstPage && !askResult && (
        <CuratedRecommendationsSection maxRuntime={maxRuntime} mediaScope={mediaScope} onVisibleIds={updateCuratedIds} />
      )}
      {result && (
        <section id="recommendation-results" className="catalog-section" aria-label={t('rec.sectionAria')}>
          {curatedIdSet && curatedIdSet.size > 0 && <h2>{t('rec.moreHeading')}</h2>}
          <FilmPageSummary data={result} mediaType={mediaScope} />
          {visibleCatalogItems.length ? (
            <ul className="recommendation-grid">
              {visibleCatalogItems.map(film => (
                <RecommendationCard key={film.id} film={film} evidence={result.directorEvidence?.[film.id]}
                  watchlistDirectorId={result.watchlistEvidence?.[film.id]}
                  featureEvidence={result.featureEvidence?.[film.id]}
                  qualityPrior={result.qualityPriorEvidence?.[film.id]}
                  runtimeLimit={appliedLimit} />
              ))}
            </ul>
          ) : (
            <p className="notice" role="status">{result.totalItems > 0
              ? (curatedIdSet && curatedIdSet.size > 0 ? t('rec.allInCurated') : t('rec.noneOnPage'))
              : maxRuntime ? t('rec.noneFitRuntime') : t('rec.noneAvailable')}</p>
          )}
          <NumberedPagination data={result} params={filters} label={t('rec.pagesAria')} resultsId="recommendation-results" />
        </section>
      )}
    </>
  )
}

function Sources({ sources }: { sources: Source[] }) {
  const { t } = useI18n()
  if (!sources.length) return null
  return (
    <section className="sources" aria-label={t('common.sources')}>
      <h2>{t('common.sources')}</h2>
      <ul>
        {sources.map(source => (
          <li key={`${source.provider}-${source.itemId}`}>
            <a href={source.url}>{source.provider} · {source.itemId}</a>
            <a href={source.licenseUrl}>{source.license}</a>
          </li>
        ))}
      </ul>
    </section>
  )
}

function SearchPage({ params }: { params: URLSearchParams }) {
  const { t } = useI18n()
  const rawType = params.get('type') ?? 'MOVIE'
  const mediaType: 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY' =
    rawType === 'TV_SERIES' || rawType === 'ANIME' || rawType === 'DOCUMENTARY' ? rawType : 'MOVIE'
  const rawSearchType = params.get('searchType') ?? 'ALL'
  const searchMediaType: 'ALL' | 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY' =
    rawSearchType === 'MOVIE' || rawSearchType === 'TV_SERIES' || rawSearchType === 'ANIME' || rawSearchType === 'DOCUMENTARY'
      ? rawSearchType : 'ALL'
  const rawSort = params.get('sort') ?? 'latest'
  const browseSort: 'latest' | 'rating' | 'popular' =
    rawSort === 'rating' || rawSort === 'popular' ? rawSort : 'latest'
  const query = params.get('query')?.trim() ?? ''
  const year = params.get('year') ?? ''
  const page = params.get('page')
  const endpoint = new URLSearchParams({ query, mediaType: searchMediaType, size: '18' })
  const browseEndpoint = new URLSearchParams({ mediaType, sort: browseSort, size: '18' })
  if (year) endpoint.set('year', year)
  if (page !== null) {
    endpoint.set('page', page)
    browseEndpoint.set('page', page)
  }

  const tabs: readonly { value: 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'; label: string }[] = [
    { value: 'MOVIE', label: t('media.moviesPlural') },
    { value: 'TV_SERIES', label: t('media.tvSeries') },
    { value: 'ANIME', label: t('media.anime') },
    { value: 'DOCUMENTARY', label: t('media.documentary') },
  ]

  const searchFilterTabs: readonly { value: 'ALL' | 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'; label: string }[] = [
    { value: 'ALL', label: t('common.all') },
    { value: 'MOVIE', label: t('media.moviesPlural') },
    { value: 'TV_SERIES', label: t('media.tvSeries') },
    { value: 'ANIME', label: t('media.anime') },
    { value: 'DOCUMENTARY', label: t('media.documentary') },
  ]

  function browseTabHref(nextType: 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY') {
    const p = new URLSearchParams()
    if (nextType !== 'MOVIE') p.set('type', nextType)
    if (browseSort !== 'latest') p.set('sort', browseSort)
    const qs = p.toString()
    return qs ? `/?${qs}` : '/'
  }

  function searchFilterHref(nextSearchType: 'ALL' | 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY') {
    const p = new URLSearchParams()
    p.set('query', query)
    if (year) p.set('year', year)
    if (nextSearchType !== 'ALL') p.set('searchType', nextSearchType)
    return `/?${p.toString()}#catalog-results`
  }

  function changeSort(nextSort: string) {
    const p = new URLSearchParams()
    if (mediaType !== 'MOVIE') p.set('type', mediaType)
    if (nextSort !== 'latest') p.set('sort', nextSort)
    const qs = p.toString()
    window.location.assign(qs ? `/?${qs}` : '/')
  }

  const heroTitle = mediaType === 'TV_SERIES' ? t('search.titleTv')
    : mediaType === 'ANIME' ? t('search.titleAnime')
    : mediaType === 'DOCUMENTARY' ? t('search.titleDoc')
    : t('search.title')
  const browseHeading = mediaType === 'TV_SERIES' ? t('search.browseTv')
    : mediaType === 'ANIME' ? t('search.browseAnime')
    : mediaType === 'DOCUMENTARY' ? t('search.browseDoc')
    : t('search.browseHeading')

  return (
    <>
      <section className="hero">
        <h1>{heroTitle}</h1>
        <nav className="collection-chip-row series-tabs" aria-label={t('series.mediaFilterAria')}>
          {tabs.map(tab => (
            <a
              key={tab.value}
              href={browseTabHref(tab.value)}
              className={`collection-chip ${!query && mediaType === tab.value ? 'active' : ''}`}
              aria-current={!query && mediaType === tab.value ? 'page' : undefined}
            >
              {tab.label}
            </a>
          ))}
        </nav>
        <form className="search-form" action="/" method="get" role="search" aria-label={t('search.aria')}>
          <label>
            <span>{t('search.allTitle')}</span>
            <input name="query" type="search" defaultValue={query} required placeholder={t('search.placeholderAll')} />
          </label>
          <label>
            <span>{t('search.year')} <small>{t('search.optional')}</small></span>
            <input name="year" type="number" min="1" max="2147483647" defaultValue={year} placeholder="2010" />
          </label>
          <button>{t('common.search')}</button>
        </form>
      </section>
      {query ? (
        <section id="catalog-results" className="catalog-section" aria-label={t('search.resultsHeading')}>
          <div className="browse-header-row">
            <h2>{t('search.resultsHeading')}</h2>
            <a href="/" className="back-nav-link">{t('search.backToBrowse')}</a>
          </div>
          <nav className="collection-chip-row my-films-media-tabs" aria-label={t('series.mediaFilterAria')}>
            {searchFilterTabs.map(tab => (
              <a
                key={tab.value}
                href={searchFilterHref(tab.value)}
                className={`collection-chip ${searchMediaType === tab.value ? 'active' : ''}`}
                aria-current={searchMediaType === tab.value ? 'page' : undefined}
              >
                {tab.label}
              </a>
            ))}
          </nav>
          <CatalogRequest<CountedFilmPage> endpoint={`/api/movies?${endpoint}`}>
            {data => (
              <>
                <FilmPageSummary data={data} mediaType={searchMediaType} />
                {data.items.length ? <FilmListWithStatuses films={data.items} showMediaBadge /> : (
                  <p className="notice" role="status">{data.page > 0 ? t('search.noFilmsOnPage') : t('search.noMatches')}</p>
                )}
                <NumberedPagination data={data} params={params} label={t('search.catalogPagesAria')} resultsId="catalog-results" />
              </>
            )}
          </CatalogRequest>
        </section>
      ) : params.has('query') ? (
        <p className="notice" role="alert">{t('search.enterTitle')}</p>
      ) : (
        <>
          <section id="catalog-results" className="catalog-section" aria-labelledby="browse-films">
            <div className="browse-header-row">
              <h2 id="browse-films">{browseHeading}</h2>
              <label className="browse-sort-control">
                <span>{t('search.sortLabel')}</span>
                <select value={browseSort} onChange={e => changeSort(e.target.value)}>
                  <option value="latest">{t('search.sortLatest')}</option>
                  <option value="rating">{t('search.sortRating')}</option>
                  <option value="popular">{t('search.sortPopular')}</option>
                </select>
              </label>
            </div>
            <CatalogRequest<CountedFilmPage> endpoint={`/api/movies/browse?${browseEndpoint}`}>
              {data => (
                <>
                  <FilmPageSummary data={data} mediaType={mediaType} />
                  {data.items.length ? (
                    <CatalogGridWithStatuses films={data.items} />
                  ) : <p className="notice" role="status">{data.totalItems ? t('search.noFilmsOnPage') : t('search.catalogEmpty')}</p>}
                  <NumberedPagination data={data} params={params} label={t('search.catalogPagesAria')} resultsId="catalog-results" />
                </>
              )}
            </CatalogRequest>
          </section>
          <RecentWatchedFilms mediaType={mediaType} />
        </>
      )}
    </>
  )
}

type OnboardingSelection = { movieId: number; title: string; mediaType: string; status: ViewingStatus; rating: number | null }

function OnboardingPosterCard({
  film, choice, pending, showTypeBadge, onSelect, onRate,
}: {
  film: Film
  choice?: OnboardingSelection
  pending: boolean
  showTypeBadge: boolean
  onSelect: (status: ViewingStatus | null) => void
  onRate: (rating: number | null) => void
}) {
  const { t } = useI18n()
  const [posterFailed, setPosterFailed] = useState(false)
  const showPoster = Boolean(film.posterUrl) && !posterFailed
  const itemType = film.mediaType ?? 'MOVIE'
  const isSeries = itemType !== 'MOVIE'
  const isWatched = choice?.status === 'WATCHED'
  const isWatching = choice?.status === 'WATCHING'
  const isWatchlist = choice?.status === 'WATCHLIST'
  const canRate = isWatched || isWatching
  const typeLabel = t(mediaTypeLabelKey(itemType))
  return (
    <li className={`recommendation-card${showPoster ? ' has-poster' : ''}${choice ? ' onboarding-card-selected' : ''}`}>
      {showPoster && (
        <div className="film-poster-cover">
          <img src={film.posterUrl!} alt={t('film.posterAlt', { title: film.title })} loading="lazy" decoding="async" onError={() => setPosterFailed(true)} />
          {showTypeBadge && <span className="poster-type-badge">{typeLabel}</span>}
        </div>
      )}
      <div className="recommendation-body">
        <h3 className="onboarding-card-title">
          {film.title}
          {showTypeBadge && !showPoster && <> <span className="media-type-badge">{typeLabel}</span></>}
        </h3>
        <div className="recommendation-details">
          <p>
            {film.year ?? t('common.yearUnknown')}
            {isSeries && film.totalSeasons != null && film.totalSeasons > 0 && (
              <> · {t(film.totalSeasons === 1 ? 'common.seasonSingular' : 'common.seasonPlural', { count: film.totalSeasons })}</>
            )}
            {film.imdbRating != null && <> · <span className="imdb-rating">IMDb {film.imdbRating.toFixed(1)}</span></>}
          </p>
          <div className="onboarding-quick-actions">
            <button
              type="button"
              className={`collection-chip${isWatched ? ' active' : ''}`}
              disabled={pending}
              aria-pressed={isWatched}
              onClick={() => onSelect(isWatched ? null : 'WATCHED')}
            >
              {t('common.watched')}
            </button>
            {isSeries && (
              <button
                type="button"
                className={`collection-chip${isWatching ? ' active' : ''}`}
                disabled={pending}
                aria-pressed={isWatching}
                onClick={() => onSelect(isWatching ? null : 'WATCHING')}
              >
                {t('common.watching')}
              </button>
            )}
            <button
              type="button"
              className={`collection-chip${isWatchlist ? ' active' : ''}`}
              disabled={pending}
              aria-pressed={isWatchlist}
              onClick={() => onSelect(isWatchlist ? null : 'WATCHLIST')}
            >
              {t('common.wantToWatch')}
            </button>
          </div>
          {canRate && (
            <select
              className="onboarding-rating-select"
              aria-label={`${t('journal.rating')}: ${film.title}`}
              value={choice.rating ?? ''}
              disabled={pending}
              onChange={event => onRate(event.currentTarget.value ? Number(event.currentTarget.value) : null)}
            >
              <option value="">{t('onboarding.noRating')}</option>
              {ratings.map(rating => <option key={rating} value={rating}>{t('journal.stars', { rating })}</option>)}
            </select>
          )}
        </div>
      </div>
    </li>
  )
}

function OnboardingPage() {
  const { t } = useI18n()
  const member = usePrivateRecord<Member>('/api/auth/session')
  const [mediaType, setMediaType] = useState<'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'>('MOVIE')
  const [query, setQuery] = useState('')
  const [browsePage, setBrowsePage] = useState(0)
  const [selected, setSelected] = useState<OnboardingSelection[]>([])
  const { pending, error, run } = useIdentityAction()

  if (member.status === 'loading') return <p className="notice" role="status">{t('onboarding.loading')}</p>
  if (member.status === 'guest') return <p className="notice"><a href="/sign-in">{t('nav.signIn')}</a>{t('onboarding.signInPrompt')}</p>
  if (member.status === 'error') return <p className="notice" role="alert">{t('onboarding.loadError')}</p>
  if (member.status !== 'ready' || !member.data?.onboardingPending) {
    return <p className="notice"><a href="/">{t('onboarding.goCatalog')}</a></p>
  }

  function search(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setQuery(field(new FormData(event.currentTarget), 'query').trim())
  }

  function select(film: Film, status: ViewingStatus | null) {
    setSelected(previous => {
      const existing = previous.find(item => item.movieId === film.id)
      const retained = previous.filter(item => item.movieId !== film.id)
      const keepRating = (status === 'WATCHED' || status === 'WATCHING') ? (existing?.rating ?? null) : null
      return status
        ? [...retained, { movieId: film.id, title: film.title, mediaType: film.mediaType ?? mediaType, status, rating: keepRating }]
        : retained
    })
  }

  function finish(selections: OnboardingSelection[]) {
    void run(async () => {
      await writeWithCsrf('/api/auth/onboarding', 'PUT', {
        selections: selections.map(({ movieId, status, rating }) => ({ movieId, status, rating })),
      })
      window.location.assign('/')
    })
  }

  const tabs: readonly { value: 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'; label: string }[] = [
    { value: 'MOVIE', label: t('media.moviesPlural') },
    { value: 'TV_SERIES', label: t('media.tvSeries') },
    { value: 'ANIME', label: t('media.anime') },
    { value: 'DOCUMENTARY', label: t('media.documentary') },
  ]

  const browseHeading = mediaType === 'TV_SERIES' ? t('onboarding.browseTv')
    : mediaType === 'ANIME' ? t('onboarding.browseAnime')
    : mediaType === 'DOCUMENTARY' ? t('onboarding.browseDoc')
    : t('onboarding.browseFilms')

  const endpoint = query
    ? `/api/movies?${new URLSearchParams({ query, mediaType: 'ALL', size: '18' })}`
    : `/api/movies/browse?${new URLSearchParams({ mediaType, sort: 'popular', size: '18', page: String(browsePage) })}`
  return (
    <section className="hero">
      <h1>{t('onboarding.title')}</h1>
      <p className="catalog-page-summary">{t('onboarding.subtitle')}</p>
      <nav className="collection-chip-row series-tabs" aria-label={t('series.mediaFilterAria')}>
        {tabs.map(tab => {
          const count = selected.filter(s => s.mediaType === tab.value).length
          return (
            <button
              key={tab.value}
              type="button"
              className={`collection-chip ${!query && mediaType === tab.value ? 'active' : ''}`}
              aria-pressed={!query && mediaType === tab.value}
              onClick={() => { setMediaType(tab.value); setQuery(''); setBrowsePage(0) }}
            >
              {tab.label}{count > 0 ? ` (${count})` : ''}
            </button>
          )
        })}
      </nav>
      <form className="search-form" onSubmit={search}>
        <label>
          <span>{t('search.allTitle')}</span>
          <input name="query" type="search" required maxLength={120} disabled={pending} placeholder={t('search.placeholderAll')} />
        </label>
        <button disabled={pending}>{t('common.search')}</button>
        {query && (
          <button type="button" className="text-button" disabled={pending} onClick={() => setQuery('')}>
            {t('rec.askClear')}
          </button>
        )}
      </form>
      <section className="catalog-section" aria-label={query ? t('search.resultsHeading') : t('onboarding.filmsToChooseAria')}>
        <div className="browse-header-row">
          <h2>{query ? t('search.resultsHeading') : browseHeading}</h2>
          {!query && (
            <div className="account-links">
              {browsePage > 0 && (
                <button type="button" className="text-button" disabled={pending} onClick={() => setBrowsePage(p => Math.max(0, p - 1))}>
                  {t('onboarding.prevFilms')}
                </button>
              )}
              <button type="button" className="text-button" disabled={pending} onClick={() => setBrowsePage(p => p + 1)}>
                {t('onboarding.moreFilms')}
              </button>
            </div>
          )}
        </div>
        <CatalogRequest<FilmPage> key={endpoint} endpoint={endpoint}>
          {data => data.items.length ? (
            <ul className="catalog-grid">
              {data.items.map(film => {
                const choice = selected.find(item => item.movieId === film.id)
                return (
                  <OnboardingPosterCard
                    key={film.id}
                    film={film}
                    choice={choice}
                    pending={pending}
                    showTypeBadge={Boolean(query)}
                    onSelect={status => select(film, status)}
                    onRate={rating => setSelected(previous => previous.map(item => item.movieId === film.id
                      ? { ...item, rating } : item))}
                  />
                )
              })}
            </ul>
          ) : <p className="notice" role="status">{query ? t('search.noMatches') : t('search.catalogEmpty')}</p>}
        </CatalogRequest>
      </section>
      {selected.length > 0 && (
        <section className="catalog-section" aria-labelledby="onboarding-selections">
          <h2 id="onboarding-selections">{t('onboarding.selectionsHeading', { count: selected.length })}</h2>
          <ul className="film-list">
            {selected.map(item => (
              <li key={item.movieId}>
                <div>
                  <h3>
                    {item.title}
                    {' '}<span className="media-type-badge">{t(mediaTypeLabelKey(item.mediaType))}</span>
                  </h3>
                  <p>
                    {item.status === 'WATCHED' ? t('common.watched') : item.status === 'WATCHING' ? t('common.watching') : t('common.watchlist')}
                    {item.rating !== null && ` · ★ ${item.rating.toFixed(1)}`}
                  </p>
                </div>
                <button type="button" className="text-button" disabled={pending} aria-label={`${t('common.remove')} ${item.title}`}
                  onClick={() => setSelected(previous => previous.filter(selection => selection.movieId !== item.movieId))}>
                  {t('common.remove')}
                </button>
              </li>
            ))}
          </ul>
        </section>
      )}
      <div className="onboarding-footer-bar">
        <span className="catalog-page-summary">
          {selected.length > 0 ? t('onboarding.selectionsHeading', { count: selected.length }) : t('onboarding.subtitle')}
        </span>
        <div className="account-links">
          <button type="button" disabled={pending || !selected.length} onClick={() => finish(selected)}>{t('onboarding.saveContinue')}</button>
          <button type="button" className="text-button" disabled={pending} onClick={() => finish([])}>{t('onboarding.skip')}</button>
        </div>
      </div>
      {error && <p className="notice" role="alert">{error}</p>}
    </section>
  )
}

function BackNav({ fallback = '/' }: { fallback?: string }) {
  const { t } = useI18n()
  function goBack() {
    let sameOriginReferrer = false
    try {
      if (document.referrer) {
        sameOriginReferrer = new URL(document.referrer).origin === window.location.origin
      }
    } catch {
      sameOriginReferrer = false
    }
    if (sameOriginReferrer && window.history.length > 1) {
      window.history.back()
    } else {
      window.location.assign(fallback)
    }
  }
  return (
    <p className="detail-back-nav">
      <button type="button" className="text-button back-nav-button" onClick={goBack}>
        {t('common.back')}
      </button>
    </p>
  )
}

const GENRE_LABELS: Record<string, { en: string; 'zh-CN': string; 'es-MX': string }> = {
  drama: { en: 'Drama', 'zh-CN': '剧情', 'es-MX': 'Drama' },
  comedy: { en: 'Comedy', 'zh-CN': '喜剧', 'es-MX': 'Comedia' },
  'comedy-drama': { en: 'Comedy-Drama', 'zh-CN': '喜剧剧情', 'es-MX': 'Comedia dramática' },
  'romantic comedy': { en: 'Romantic Comedy', 'zh-CN': '爱情喜剧', 'es-MX': 'Comedia romántica' },
  romance: { en: 'Romance', 'zh-CN': '爱情', 'es-MX': 'Romance' },
  action: { en: 'Action', 'zh-CN': '动作', 'es-MX': 'Acción' },
  adventure: { en: 'Adventure', 'zh-CN': '冒险', 'es-MX': 'Aventura' },
  thriller: { en: 'Thriller', 'zh-CN': '惊悚', 'es-MX': 'Suspenso' },
  'psychological thriller': { en: 'Psychological Thriller', 'zh-CN': '心理惊悚', 'es-MX': 'Suspenso psicológico' },
  crime: { en: 'Crime', 'zh-CN': '犯罪', 'es-MX': 'Crimen' },
  mystery: { en: 'Mystery', 'zh-CN': '悬疑', 'es-MX': 'Misterio' },
  'science fiction': { en: 'Sci-Fi', 'zh-CN': '科幻', 'es-MX': 'Ciencia ficción' },
  'sci-fi': { en: 'Sci-Fi', 'zh-CN': '科幻', 'es-MX': 'Ciencia ficción' },
  fantasy: { en: 'Fantasy', 'zh-CN': '奇幻', 'es-MX': 'Fantasía' },
  horror: { en: 'Horror', 'zh-CN': '恐怖', 'es-MX': 'Terror' },
  animation: { en: 'Animation', 'zh-CN': '动画', 'es-MX': 'Animación' },
  animated: { en: 'Animation', 'zh-CN': '动画', 'es-MX': 'Animación' },
  documentary: { en: 'Documentary', 'zh-CN': '纪录片', 'es-MX': 'Documental' },
  family: { en: 'Family', 'zh-CN': '家庭', 'es-MX': 'Familiar' },
  war: { en: 'War', 'zh-CN': '战争', 'es-MX': 'Bélico' },
  history: { en: 'History', 'zh-CN': '历史', 'es-MX': 'Historia' },
  historical: { en: 'History', 'zh-CN': '历史', 'es-MX': 'Historia' },
  biography: { en: 'Biography', 'zh-CN': '传记', 'es-MX': 'Biografía' },
  biographical: { en: 'Biography', 'zh-CN': '传记', 'es-MX': 'Biografía' },
  music: { en: 'Music', 'zh-CN': '音乐', 'es-MX': 'Música' },
  musical: { en: 'Musical', 'zh-CN': '歌舞', 'es-MX': 'Musical' },
  western: { en: 'Western', 'zh-CN': '西部', 'es-MX': 'Western' },
  sports: { en: 'Sports', 'zh-CN': '运动', 'es-MX': 'Deportes' },
  'martial arts': { en: 'Martial Arts', 'zh-CN': '武侠/功夫', 'es-MX': 'Artes marciales' },
  'film noir': { en: 'Film Noir', 'zh-CN': '黑色电影', 'es-MX': 'Cine negro' },
  'coming-of-age': { en: 'Coming-of-Age', 'zh-CN': '成长', 'es-MX': 'Coming-of-age' },
  superhero: { en: 'Superhero', 'zh-CN': '超级英雄', 'es-MX': 'Superhéroes' },
  melodrama: { en: 'Melodrama', 'zh-CN': '情节点/伦理', 'es-MX': 'Melodrama' },
  disaster: { en: 'Disaster', 'zh-CN': '灾难', 'es-MX': 'Catástrofe' },
  spy: { en: 'Spy', 'zh-CN': '谍战', 'es-MX': 'Espionaje' },
  satire: { en: 'Satire', 'zh-CN': '讽刺', 'es-MX': 'Sátira' },
  reality: { en: 'Reality', 'zh-CN': '真人秀', 'es-MX': 'Reality' },
  'talk show': { en: 'Talk Show', 'zh-CN': '脱口秀', 'es-MX': 'Talk show' },
}

function formatGenreLabel(raw: string, locale: 'en' | 'zh-CN' | 'es-MX'): string {
  const cleaned = raw
    .trim()
    .replace(/\s+(film|movie|television series|tv series|television program|genre)$/i, '')
    .trim()
  const key = cleaned.toLowerCase()
  const mapped = GENRE_LABELS[key]
  if (mapped) return mapped[locale]
  return cleaned ? cleaned.charAt(0).toUpperCase() + cleaned.slice(1) : raw
}

function FilmPageView({ id }: { id: string }) {
  const { t, locale, formatNumber } = useI18n()
  return (
    <>
      <BackNav />
      <CatalogRequest<FilmDetails> endpoint={`/api/movies/${id}`}>
        {({ movie, sources, genres = [], countries = [] }) => {
          const displayGenres = [...new Set(genres.map(g => formatGenreLabel(g, locale)))].slice(0, 6)
          return (
            <>
              <header className="hero artwork-hero">
                <div>
                  <p className="media-type-badge">{t(mediaTypeLabelKey(movie.mediaType ?? 'MOVIE'))}</p>
                  <h1>{movie.title}</h1>
                  {movie.originalTitle && movie.originalTitle !== movie.title && (
                    <p className="original-title">{movie.originalTitle}</p>
                  )}
                  {displayGenres.length > 0 && (
                    <ul className="film-genre-list" aria-label={t('film.genres')}>
                      {displayGenres.map(label => (
                        <li key={label} className="film-genre-pill">{label}</li>
                      ))}
                    </ul>
                  )}
                </div>
                <FilmDetailPoster title={movie.title} posterUrl={movie.posterUrl} />
              </header>
              <dl className="facts">
                <div><dt>{t('film.releaseYear')}</dt><dd>{movie.year ?? t('common.unknown')}</dd></div>
                <div><dt>{t('film.runtime')}</dt><dd>{movie.runtimeMinutes === null ? t('common.unknown') : t('common.minutes', { minutes: movie.runtimeMinutes })}</dd></div>
                <div>
                  <dt>{t('film.imdbRating')}</dt>
                  <dd>
                    {movie.imdbRating != null ? (
                      <>
                        <span className="imdb-rating">{movie.imdbRating.toFixed(1)}</span> / 10
                        {movie.imdbVotes != null && t('film.votes', { count: formatNumber(movie.imdbVotes) })}
                      </>
                    ) : t('common.unavailable')}
                  </dd>
                </div>
                <div><dt>{movie.directors.length > 1 ? t('film.directors') : t('film.director')}</dt><dd><DirectorLinks directors={movie.directors} /></dd></div>
                {countries.length > 0 && (
                  <div><dt>{t('film.country')}</dt><dd>{countries.slice(0, 3).join(', ')}</dd></div>
                )}
              </dl>
              <Sources sources={sources} />
              <SeriesTrackingWidget movieId={id} startYear={movie.year} />
              <FriendMovieRatings movieId={id} />
              <FilmCollectionsWidget movieId={id} />
              <FilmViewingRecord movieId={id} mediaType={movie.mediaType} />
              <FilmJournal key={id} movieId={id} />
            </>
          )
        }}
      </CatalogRequest>
    </>
  )
}

function DirectorPageView({ id, params }: { id: string; params: URLSearchParams }) {
  const { t } = useI18n()
  const page = params.get('page') ?? '0'
  const status = viewingStatus(params.get('status'))
  const publicQuery = new URLSearchParams({ page, size: '12' })
  const memberQuery = new URLSearchParams(publicQuery)
  if (status) memberQuery.set('status', status)
  const member = usePrivateRecord<MemberDirectorDetails>(`/api/me/directors/${id}/movies?${memberQuery}`)
  if (member.status === 'loading') return <p className="notice" role="status">{t('common.loadingCatalog')}</p>
  if (member.status === 'ready' && member.data) {
    const filters = new URLSearchParams()
    if (status) filters.set('status', status)
    return <DirectorContent data={member.data} params={filters} statuses={member.data.viewingStatuses}
      controls={<ViewingStatusFilters path={`/directors/${id}`} status={status} />} filtered={status !== null} />
  }

  return (
    <CatalogRequest<DirectorDetails> endpoint={`/api/directors/${id}/movies?${publicQuery}`}>
      {data => <DirectorContent data={data} params={new URLSearchParams()} controls={member.status === 'error' &&
        <p role="status">{t('director.statusLoadError')}</p>} />}
    </CatalogRequest>
  )
}

function DirectorContent({ data, params, statuses, controls, filtered = false }: {
  data: DirectorDetails; params: URLSearchParams; statuses?: FilmStatuses; controls?: ReactNode; filtered?: boolean
}) {
  const { t } = useI18n()
  const { director, sources, collectedFilms } = data
  const empty = collectedFilms.totalItems > 0 ? t('search.noFilmsOnPage')
    : filtered ? t('director.noSavedMatches') : t('director.noCollected')
  return (
    <>
      <BackNav />
      <header className="hero artwork-hero">
        <h1>{director.name}</h1>
        <DirectorPortrait id={director.id} name={director.name} portraitUrl={director.portraitUrl} />
      </header>
      <section id="director-films" className="catalog-section" aria-labelledby="director-films-heading">
        <h2 id="director-films-heading">{t('director.collectedHeading')}</h2>
        {controls}
        <FilmPageSummary data={collectedFilms} />
        {collectedFilms.items.length ? <FilmList films={collectedFilms.items} statuses={statuses} />
          : <p className="notice" role="status">{empty}</p>}
        <NumberedPagination data={collectedFilms} params={params} label={t('director.pagesAria')} resultsId="director-films" />
      </section>
      <Sources sources={sources} />
    </>
  )
}

export function App() {
  const { t } = useI18n()
  const site = useSiteStatus()
  const { pathname, search } = window.location
  const params = new URLSearchParams(search)
  const detail = /^\/(movies|directors)\/([1-9]\d*)\/?$/.exec(pathname)
  const memberDetail = /^\/members\/([1-9]\d*)\/?$/.exec(pathname)
  const matchDetail = /^\/match\/([1-9]\d*)\/?$/.exec(pathname)
  const compatDetail = /^\/compatibility\/([1-9]\d*)\/?$/.exec(pathname)
  const collectionDetail = /^\/collections\/([1-9]\d*)\/?$/.exec(pathname)
  const adminUser = /^\/admin\/users\/([1-9]\d*)\/?$/.exec(pathname)
  const adminCatalog = /^\/admin\/catalog\/(movies|directors)(?:\/([1-9]\d*))?\/?$/.exec(pathname)
  const adminImport = /^\/admin\/catalog\/imports(?:\/([1-9]\d*))?\/?$/.exec(pathname)
  const adminAsset = /^\/admin\/assets(?:\/([1-9]\d*))?\/?$/.exec(pathname)
  let page: ReactNode
  if (pathname === '/') page = <SearchPage params={params} />
  else if (pathname === '/series') {
    const legacy = new URLSearchParams(params)
    if (!legacy.get('type') || legacy.get('type') === 'SERIES') legacy.set('type', 'TV_SERIES')
    page = <SearchPage params={legacy} />
  }
  else if (pathname === '/sign-in') page = <SignIn accountCreated={params.get('registered') === '1'}
    registrationOpen={site?.registrationOpen === true} />
  else if (pathname === '/register') page = site?.registrationOpen ? <Register /> : (
    <section className="hero">
      <h1>{t('auth.joinTitle')}</h1>
      <p role="status">{site === undefined ? t('auth.checkingReg')
        : site === null ? t('auth.regCheckFailed')
        : t('auth.regClosed')}</p>
      <a href="/sign-in">{t('auth.alreadyMember')}</a>
    </section>
  )
  else if (pathname === '/onboarding') page = <OnboardingPage />
  else if (pathname === '/reset-password') page = <PasswordReset />
  else if (pathname === '/privacy') page = <PrivacyNotice />
  else if (pathname === '/account') page = <AccountProfile />
  else if (pathname === '/admin' || pathname === '/admin/overview') page = <AdminConsole page="overview" />
  else if (pathname === '/admin/invitations') {
    page = <AdminConsole page="invitations"><AdminInvitations beforeId={params.get('beforeId')} /></AdminConsole>
  }
  else if (pathname === '/admin/audit-logs') {
    page = <AdminConsole page="audit"><AdminAuditLogs params={params} /></AdminConsole>
  }
  else if (pathname === '/admin/users') page = <AdminConsole page="users"><AdminUsers params={params} /></AdminConsole>
  else if (adminUser) page = <AdminConsole page="users"><AdminUserDetails id={adminUser[1]} /></AdminConsole>
  else if (pathname === '/admin/settings') page = <AdminConsole page="settings"><AdminSettings /></AdminConsole>
  else if (pathname === '/admin/system') page = <AdminConsole page="system"><AdminSystem /></AdminConsole>
  else if (pathname === "/admin/ai-usage") page = <AdminConsole page="ai"><AdminAiUsage /></AdminConsole>
  else if (adminAsset) page = <AdminConsole page="assets"><AdminAssets id={adminAsset[1]} params={params} /></AdminConsole>
  else if (adminImport) page = <AdminConsole page="catalog"><AdminCatalogImports id={adminImport[1]} params={params} /></AdminConsole>
  else if (adminCatalog) {
    const kind = adminCatalog[1] === 'movies' ? 'movies' : 'directors'
    page = <AdminConsole page="catalog">{adminCatalog[2]
      ? <CatalogEntryEditor kind={kind} id={adminCatalog[2]} />
      : <AdminCatalogDirectory kind={kind} params={params} />}</AdminConsole>
  }
  else if (pathname === '/recommendations') page = <RecommendationsPage params={params} />
  else if (pathname === '/my-films') page = <MyFilms params={params} />
  else if (pathname === '/my-directors') page = <DirectorAffinityPage />
  else if (pathname === '/cinematic-dna') page = <CinematicDnaPage />
  else if (pathname === '/taste-grid') page = <TasteGridPage />
  else if (pathname === '/friends') page = <FriendsPage />
  else if (pathname === '/collections') page = <CollectionsPage />
  else if (collectionDetail) page = <CollectionDetailPage id={collectionDetail[1]} />
  else if (memberDetail) page = <MemberProfilePage id={memberDetail[1]} />
  else if (matchDetail) page = <MovieMatchPage friendId={matchDetail[1]} />
  else if (compatDetail) page = <FilmCompatibilityPage friendId={compatDetail[1]} />
  else if (detail?.[1] === 'movies') page = <FilmPageView id={detail[2]} />
  else if (detail?.[1] === 'directors') page = <DirectorPageView id={detail[2]} params={params} />
  else page = <section className="hero"><h1>{t('site.notFoundTitle')}</h1><a href="/">{t('site.returnCatalog')}</a></section>

  return (
    <div className="site">
      <header className="site-header">
        <a href="/" className="wordmark">
          <img src="/favicon.svg" alt="" className="wordmark-logo" width={32} height={32} aria-hidden="true" />
          <span>AfterFrame<span className="wordmark-dot" aria-hidden="true">.</span></span>
        </a>
        <AccountNav showCatalog={pathname !== '/'} />
      </header>
      {site?.maintenanceMode && <p className="notice" role="status">{t('site.maintenance')}</p>}
      {site?.announcement && <p className="notice site-announcement">{site.announcement}</p>}
      <main>{page}</main>
      <footer className="site-footer">
        <a href="/privacy" aria-current={pathname === '/privacy' ? 'page' : undefined}>{t('footer.privacy')}</a>
        <span className="footer-attributions">
          {t('footer.imdbPrefix')}<a href="https://www.imdb.com">IMDb</a>{t('footer.tmdbMid')}
          <a href="https://www.themoviedb.org">TMDB</a>{t('footer.tmdbSuffix')}
        </span>
      </footer>
    </div>
  )
}
