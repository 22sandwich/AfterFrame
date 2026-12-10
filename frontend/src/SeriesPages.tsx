import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { writeWithCsrf } from './identity'
import { FilmPageSummary, NumberedPagination } from './FilmPagination'
import type { PageTotals } from './FilmPagination'
import { useI18n } from './i18n'
import type { MessageKey } from './locales/en'

export type MediaType = 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'

type SeriesItem = {
  id: number
  title: string
  originalTitle: string | null
  year: number | null
  runtimeMinutes: number | null
  directors: { id: number; name: string }[]
  imdbRating?: number | null
  posterUrl?: string | null
  mediaType?: MediaType
}

type SeriesPage = PageTotals<SeriesItem>

type SeasonInfo = {
  id: number
  seasonNumber: number
  title: string | null
  airYear: number | null
  episodeCount: number
  posterUrl: string | null
}

type SeriesOverview = {
  mediaType: MediaType
  endYear: number | null
  seriesStatus: string | null
  seasonCount: number
  episodeCount: number
  seasons: SeasonInfo[]
}

type SeasonRecord = {
  seasonId: number
  watched: boolean
  rating: number | null
}

type MemberSeriesProgress = {
  currentSeason: number | null
  currentEpisode: number | null
  seasonRecords: Record<number, SeasonRecord>
}

const RATINGS = [0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0, 4.5, 5.0]

export function mediaTypeLabelKey(type?: string | null): MessageKey {
  switch (type) {
    case 'TV_SERIES': return 'media.tvSeries'
    case 'ANIME': return 'media.anime'
    case 'DOCUMENTARY': return 'media.documentary'
    default: return 'media.movie'
  }
}

export function SeriesCatalogPage({ params }: { params: URLSearchParams }) {
  const { t, locale } = useI18n()
  const rawType = params.get('type') ?? 'SERIES'
  const activeType = ['SERIES', 'TV_SERIES', 'ANIME', 'DOCUMENTARY'].includes(rawType) ? rawType : 'SERIES'
  const query = (params.get('query') ?? '').trim()
  const page = Math.max(0, Number.parseInt(params.get('page') ?? '0', 10) || 0)

  const [input, setInput] = useState(query)
  const [state, setState] = useState<{ status: 'loading' | 'error' } | { status: 'ready'; data: SeriesPage }>({ status: 'loading' })

  useEffect(() => {
    setInput(query)
  }, [query])

  useEffect(() => {
    const controller = new AbortController()
    async function load() {
      setState({ status: 'loading' })
      try {
        const endpoint = query
          ? `/api/movies?query=${encodeURIComponent(query)}&mediaType=${encodeURIComponent(activeType)}&page=${page}&size=18`
          : `/api/movies/browse?mediaType=${encodeURIComponent(activeType)}&page=${page}&size=18`
        const res = await fetch(endpoint, { signal: controller.signal })
        if (!res.ok) {
          if (!controller.signal.aborted) setState({ status: 'error' })
          return
        }
        const data: SeriesPage = await res.json()
        if (!controller.signal.aborted) setState({ status: 'ready', data })
      } catch {
        if (!controller.signal.aborted) setState({ status: 'error' })
      }
    }
    void load()
    return () => controller.abort()
  }, [activeType, query, page, locale])

  function submitSearch(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const next = new URLSearchParams()
    if (activeType !== 'SERIES') next.set('type', activeType)
    if (input.trim()) next.set('query', input.trim())
    window.location.assign(`/series${next.toString() ? `?${next}` : ''}`)
  }

  const filterParams = new URLSearchParams()
  if (activeType !== 'SERIES') filterParams.set('type', activeType)
  if (query) filterParams.set('query', query)

  const tabs: { value: string; label: string }[] = [
    { value: 'SERIES', label: t('series.tabAll') },
    { value: 'TV_SERIES', label: t('media.tvSeries') },
    { value: 'ANIME', label: t('media.anime') },
    { value: 'DOCUMENTARY', label: t('media.documentary') },
  ]

  return (
    <section className="hero">
      <h1>{t('series.title')}</h1>
      <p className="dna-subtitle">{t('series.subtitle')}</p>

      <nav className="collection-chip-row series-tabs" aria-label={t('series.tabsAria')}>
        {tabs.map(tab => {
          const href = tab.value === 'SERIES' ? '/series' : `/series?type=${tab.value}`
          return (
            <a
              key={tab.value}
              href={href}
              className={`collection-chip ${activeType === tab.value ? 'active' : ''}`}
              aria-current={activeType === tab.value ? 'page' : undefined}
            >
              {tab.label}
            </a>
          )
        })}
      </nav>

      <form className="search-form series-search" onSubmit={submitSearch}>
        <label>
          {t('series.searchLabel')}
          <input
            type="search"
            value={input}
            placeholder={t('series.searchPlaceholder')}
            onChange={e => setInput(e.currentTarget.value)}
          />
        </label>
        <button type="submit">{t('common.search')}</button>
      </form>

      {state.status === 'loading' && <p className="notice" role="status">{t('common.loadingCatalog')}</p>}
      {state.status === 'error' && <p role="alert">{t('common.catalogLoadError')}</p>}
      {state.status === 'ready' && (
        <section id="series-results" className="catalog-section">
          <FilmPageSummary data={state.data} />
          {state.data.items.length === 0 ? (
            <p className="notice" role="status">{t('series.emptyCatalog')}</p>
          ) : (
            <ul className="catalog-grid">
              {state.data.items.map(item => (
                <li key={item.id} className={item.posterUrl ? 'recommendation-card has-poster' : 'recommendation-card'}>
                  {item.posterUrl && (
                    <a href={`/movies/${item.id}`} className="film-poster-cover" tabIndex={-1} aria-hidden="true">
                      <img src={item.posterUrl} alt="" loading="lazy" decoding="async" />
                    </a>
                  )}
                  <div className="recommendation-body">
                    <h3><a href={`/movies/${item.id}`}>{item.title}</a></h3>
                    <div className="recommendation-details">
                      <p>
                        <span className="media-type-badge">{t(mediaTypeLabelKey(item.mediaType))}</span>
                      </p>
                      <p>
                        {item.year ?? t('common.yearUnknown')}
                        {item.imdbRating != null && <> · <span className="imdb-rating">IMDb {item.imdbRating.toFixed(1)}</span></>}
                      </p>
                    </div>
                  </div>
                </li>
              ))}
            </ul>
          )}
          <NumberedPagination
            data={state.data}
            params={filterParams}
            label={t('series.pagesAria')}
            resultsId="series-results"
          />
        </section>
      )}
    </section>
  )
}

export function SeriesTrackingWidget({ movieId, startYear }: { movieId: string; startYear: number | null }) {
  const { t } = useI18n()
  const [info, setInfo] = useState<SeriesOverview | null>(null)
  const [progress, setProgress] = useState<MemberSeriesProgress | null>(null)
  const [isMember, setIsMember] = useState(false)
  const [seasonInput, setSeasonInput] = useState('1')
  const [episodeInput, setEpisodeInput] = useState('0')
  const [busy, setBusy] = useState(false)
  const [showSpecials, setShowSpecials] = useState(false)
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')

  useEffect(() => {
    const controller = new AbortController()
    async function load() {
      try {
        const res = await fetch(`/api/movies/${movieId}/series`, { signal: controller.signal })
        if (res.ok) {
          const data: SeriesOverview = await res.json()
          if (!controller.signal.aborted) setInfo(data)
        }
      } catch {
        // ignore
      }
      try {
        const pRes = await fetch(`/api/me/movies/${movieId}/series-progress`, {
          cache: 'no-store',
          signal: controller.signal,
        })
        if (pRes.ok) {
          const pData: MemberSeriesProgress = await pRes.json()
          if (!controller.signal.aborted) {
            setIsMember(true)
            setProgress(pData)
            setSeasonInput(String(pData.currentSeason ?? 1))
            setEpisodeInput(String(pData.currentEpisode ?? 0))
          }
        }
      } catch {
        // guest or error
      }
    }
    void load()
    return () => controller.abort()
  }, [movieId])

  if (!info || info.mediaType === 'MOVIE') return null

  async function saveProgress(payload: { currentSeason?: number; currentEpisode?: number; incrementEpisode?: boolean }) {
    if (busy) return
    setBusy(true)
    setNotice('')
    setError('')
    try {
      const res = await writeWithCsrf(`/api/me/movies/${movieId}/series-progress`, 'PUT', payload)
      const updated: MemberSeriesProgress = await res.json()
      setProgress(updated)
      setSeasonInput(String(updated.currentSeason ?? 1))
      setEpisodeInput(String(updated.currentEpisode ?? 0))
      setNotice(t('series.progressSaved'))
    } catch {
      setError(t('series.progressError'))
    } finally {
      setBusy(false)
    }
  }

  async function saveSeason(seasonId: number, watched: boolean, rating: number | null) {
    if (busy) return
    setBusy(true)
    setError('')
    try {
      if (!watched && rating == null) {
        await writeWithCsrf(`/api/me/seasons/${seasonId}`, 'DELETE')
        setProgress(prev => {
          if (!prev) return prev
          const copy = { ...prev.seasonRecords }
          delete copy[seasonId]
          return { ...prev, seasonRecords: copy }
        })
      } else {
        const res = await writeWithCsrf(`/api/me/seasons/${seasonId}`, 'PUT', { watched, rating })
        const rec: SeasonRecord = await res.json()
        setProgress(prev => ({
          currentSeason: prev?.currentSeason ?? 1,
          currentEpisode: prev?.currentEpisode ?? 0,
          seasonRecords: { ...(prev?.seasonRecords ?? {}), [seasonId]: rec },
        }))
      }
    } catch {
      setError(t('series.progressError'))
    } finally {
      setBusy(false)
    }
  }

  const yearSpan = startYear
    ? info.endYear && info.endYear !== startYear
      ? `${startYear}–${info.endYear}`
      : info.seriesStatus === 'RETURNING'
      ? `${startYear}–${t('series.statusOngoing')}`
      : String(startYear)
    : null

  return (
    <section className="catalog-section series-tracker" aria-labelledby="series-seasons-heading">
      <div className="dna-header">
        <h2 id="series-seasons-heading">{t('series.detailsHeading')}</h2>
        <span className="media-type-badge">{t(mediaTypeLabelKey(info.mediaType))}</span>
      </div>

      <p className="catalog-page-summary">
        {[
          yearSpan,
          info.seasonCount > 0 ? t('series.seasonCountLabel', { count: info.seasonCount }) : null,
          info.episodeCount > 0 ? t('series.episodeCountLabel', { count: info.episodeCount }) : null,
        ].filter(Boolean).join(' · ')}
      </p>

      {isMember && (
        <div className="series-progress-box">
          <h3>{t('series.progressHeading')}</h3>
          <form
            className="series-progress-form"
            onSubmit={e => {
              e.preventDefault()
              void saveProgress({
                currentSeason: Math.max(0, Number.parseInt(seasonInput, 10) || 1),
                currentEpisode: Math.max(0, Number.parseInt(episodeInput, 10) || 0),
              })
            }}
          >
            <label>
              {t('series.seasonLabel')}
              <input
                type="number"
                min={0}
                max={200}
                value={seasonInput}
                disabled={busy}
                onChange={e => setSeasonInput(e.currentTarget.value)}
              />
            </label>
            <label>
              {t('series.episodeLabel')}
              <input
                type="number"
                min={0}
                max={5000}
                value={episodeInput}
                disabled={busy}
                onChange={e => setEpisodeInput(e.currentTarget.value)}
              />
            </label>
            <button type="submit" disabled={busy}>{t('series.saveProgressBtn')}</button>
            <button
              type="button"
              className="text-button"
              disabled={busy}
              onClick={() => void saveProgress({ incrementEpisode: true })}
            >
              +1 {t('series.episodeShort')}
            </button>
          </form>
          {notice && <p role="status">{notice}</p>}
          {error && <p role="alert">{error}</p>}
        </div>
      )}

      {info.seasons.length > 0 && (() => {
        const regularSeasons = info.seasons.filter(s => s.seasonNumber >= 1)
        const specialSeasons = info.seasons.filter(s => s.seasonNumber === 0)
        const visibleSeasons = showSpecials ? [...regularSeasons, ...specialSeasons] : regularSeasons
        const formatTitle = (season: SeasonInfo) => {
          if (season.seasonNumber === 0) return t('series.specialsTitle')
          if (!season.title || /^season\s+\d+$/i.test(season.title.trim())) {
            return t('series.seasonNumberTitle', { num: season.seasonNumber })
          }
          return season.title
        }
        return (
          <div className="series-seasons-list">
            <h3>{t('series.seasonsHeading')}</h3>
            <ul>
              {visibleSeasons.map(season => {
                const rec = progress?.seasonRecords?.[season.id]
                const watched = rec?.watched ?? false
                const rating = rec?.rating ?? null
                return (
                  <li key={season.id} className="series-season-row">
                    <div className="series-season-info">
                      <strong>{formatTitle(season)}</strong>
                      <span className="dna-bar-meta">
                        {[
                          season.airYear,
                          season.episodeCount > 0 ? t('series.episodeCountLabel', { count: season.episodeCount }) : null,
                        ].filter(Boolean).join(' · ')}
                      </span>
                    </div>
                    {isMember && (
                      <div className="series-season-controls">
                        <label className="dna-toggle">
                          <input
                            type="checkbox"
                            checked={watched}
                            disabled={busy}
                            onChange={e => void saveSeason(season.id, e.currentTarget.checked, e.currentTarget.checked ? rating : null)}
                          />
                          <span>{t('common.watched')}</span>
                        </label>
                        <select
                          aria-label={t('series.rateSeasonAria', { num: season.seasonNumber })}
                          value={rating == null ? '' : rating.toFixed(1)}
                          disabled={busy}
                          onChange={e => {
                            const val = e.currentTarget.value ? Number.parseFloat(e.currentTarget.value) : null
                            void saveSeason(season.id, val != null ? true : watched, val)
                          }}
                        >
                          <option value="">{t('series.unratedOption')}</option>
                          {RATINGS.map(r => (
                            <option key={r} value={r.toFixed(1)}>★ {r.toFixed(1)}</option>
                          ))}
                        </select>
                      </div>
                    )}
                  </li>
                )
              })}
            </ul>
            {specialSeasons.length > 0 && (
              <p className="series-specials-toggle">
                <button type="button" className="text-button" onClick={() => setShowSpecials(v => !v)}>
                  {showSpecials ? t('series.hideSpecials') : t('series.showSpecials')}
                </button>
              </p>
            )}
          </div>
        )
      })()}
    </section>
  )
}
