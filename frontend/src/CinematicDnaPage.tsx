import { useEffect, useState } from 'react'
import { writeWithCsrf } from './identity'
import { useI18n } from './i18n'
import type { MessageKey } from './locales/en'

type FeatureStat = { label: string; count: number; avgRating: number | null }
type DirectorStat = { directorId: number; name: string; ratedCount: number; avgRating: number | null }
type DecadeStat = { decade: number; count: number; avgRating: number | null }
type RatingBucket = { stars: number; count: number }
type TopFilm = { movieId: number; title: string; year: number | null; rating: number | null }
type TasteDimension = { key: string; score: number; matchedCount: number }
type PeriodSummary = {
  from: string
  to: string
  count: number
  avgRating: number | null
  avgReleaseYear: number | null
  topGenre: string | null
}
type PeriodComparison = { earlier: PeriodSummary; recent: PeriodSummary }
type DnaSettings = { aiEnabled: boolean; includeNotes: boolean }
type AiSummary = {
  headline: string
  summary: string
  tags: string[]
  periodNote: string | null
  generatedAt: string | null
}
type DnaResponse = {
  settings: DnaSettings
  evidenceLevel: 'EMPTY' | 'INSUFFICIENT' | 'READY'
  watchedCount: number
  ratedCount: number
  watchlistCount: number
  averageRating: number | null
  earliestWatchedOn: string | null
  latestWatchedOn: string | null
  topGenres: FeatureStat[]
  topCountries: FeatureStat[]
  topLanguages: FeatureStat[]
  topDirectors: DirectorStat[]
  decades: DecadeStat[]
  ratingDistribution: RatingBucket[]
  topFilms: TopFilm[]
  dimensionsSufficient: boolean
  dimensions: TasteDimension[]
  periodComparison: PeriodComparison | null
  aiStatus: 'READY' | 'CACHED' | 'DISABLED' | 'INSUFFICIENT_EVIDENCE' | 'QUOTA_EXCEEDED' | 'UNAVAILABLE'
  aiSummary: AiSummary | null
}

type LoadState =
  | { status: 'loading' }
  | { status: 'guest' }
  | { status: 'error' }
  | { status: 'ready'; data: DnaResponse }

const DIMENSION_LABEL_KEYS: Record<string, MessageKey> = {
  narrative: 'dna.dimNarrative',
  visual: 'dna.dimVisual',
  suspense: 'dna.dimSuspense',
  realism: 'dna.dimRealism',
  speculative: 'dna.dimSpeculative',
  worldClassic: 'dna.dimWorldClassic',
}

function RadarChart({ dimensions, t }: { dimensions: TasteDimension[]; t: (key: MessageKey) => string }) {
  const size = 260
  const center = size / 2
  const radius = 86
  const count = dimensions.length || 6
  const rings = [0.25, 0.5, 0.75, 1]

  function point(index: number, ratio: number) {
    const angle = (Math.PI * 2 * index) / count - Math.PI / 2
    return {
      x: center + Math.cos(angle) * radius * ratio,
      y: center + Math.sin(angle) * radius * ratio,
    }
  }

  const polygonPoints = dimensions
    .map((d, i) => {
      const p = point(i, Math.max(0.08, Math.min(1, d.score / 100)))
      return `${p.x.toFixed(1)},${p.y.toFixed(1)}`
    })
    .join(' ')

  return (
    <svg
      className="dna-radar"
      viewBox={`0 0 ${size} ${size}`}
      role="img"
      aria-label={t('dna.dimensionsTitle')}
    >
      {rings.map(r => (
        <polygon
          key={r}
          className="dna-radar-grid"
          points={dimensions
            .map((_, i) => {
              const p = point(i, r)
              return `${p.x.toFixed(1)},${p.y.toFixed(1)}`
            })
            .join(' ')}
        />
      ))}
      {dimensions.map((_, i) => {
        const outer = point(i, 1)
        return (
          <line
            key={i}
            className="dna-radar-axis"
            x1={center}
            y1={center}
            x2={outer.x.toFixed(1)}
            y2={outer.y.toFixed(1)}
          />
        )
      })}
      <polygon className="dna-radar-area" points={polygonPoints} />
      {dimensions.map((d, i) => {
        const dot = point(i, Math.max(0.08, Math.min(1, d.score / 100)))
        const labelPos = point(i, 1.24)
        const labelKey = DIMENSION_LABEL_KEYS[d.key]
        const label = labelKey ? t(labelKey) : d.key
        return (
          <g key={d.key}>
            <circle className="dna-radar-dot" cx={dot.x.toFixed(1)} cy={dot.y.toFixed(1)} r={3.5} />
            <text
              className="dna-radar-label"
              x={labelPos.x.toFixed(1)}
              y={labelPos.y.toFixed(1)}
              textAnchor="middle"
              dominantBaseline="middle"
            >
              {label}
            </text>
          </g>
        )
      })}
    </svg>
  )
}

export function CinematicDnaPage() {
  const { t, locale } = useI18n()
  const [state, setState] = useState<LoadState>({ status: 'loading' })
  const [busy, setBusy] = useState(false)
  const [actionError, setActionError] = useState('')

  useEffect(() => {
    const controller = new AbortController()
    async function load() {
      setState({ status: 'loading' })
      setActionError('')
      try {
        const response = await fetch('/api/me/cinematic-dna', {
          cache: 'no-store',
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(20000)]),
        })
        if (controller.signal.aborted) return
        if (response.status === 401) {
          setState({ status: 'guest' })
          return
        }
        if (!response.ok) {
          setState({ status: 'error' })
          return
        }
        const data: DnaResponse = await response.json()
        if (!controller.signal.aborted) setState({ status: 'ready', data })
      } catch {
        if (!controller.signal.aborted) setState({ status: 'error' })
      }
    }
    void load()
    return () => controller.abort()
  }, [locale])

  async function updateSettings(patch: Partial<DnaSettings>) {
    if (state.status !== 'ready' || busy) return
    setBusy(true)
    setActionError('')
    try {
      const response = await writeWithCsrf('/api/me/cinematic-dna/settings', 'PUT', {
        aiEnabled: patch.aiEnabled ?? state.data.settings.aiEnabled,
        includeNotes: patch.includeNotes ?? state.data.settings.includeNotes,
      })
      const updated: DnaResponse = await response.json()
      setState({ status: 'ready', data: updated })
    } catch {
      setActionError(t('dna.actionError'))
    } finally {
      setBusy(false)
    }
  }

  async function refreshAi() {
    if (state.status !== 'ready' || busy) return
    setBusy(true)
    setActionError('')
    try {
      const response = await writeWithCsrf('/api/me/cinematic-dna/refresh', 'POST', {})
      const updated: DnaResponse = await response.json()
      setState({ status: 'ready', data: updated })
    } catch {
      setActionError(t('dna.actionError'))
    } finally {
      setBusy(false)
    }
  }

  if (state.status === 'loading') {
    return (
      <section className="hero">
        <h1>{t('dna.title')}</h1>
        <p className="notice" role="status">{t('dna.loading')}</p>
      </section>
    )
  }

  if (state.status === 'guest') {
    return (
      <section className="hero">
        <h1>{t('dna.title')}</h1>
        <p><a href="/sign-in">{t('nav.signIn')}</a>{t('dna.signInPrompt')}</p>
      </section>
    )
  }

  if (state.status === 'error') {
    return (
      <section className="hero">
        <h1>{t('dna.title')}</h1>
        <p role="alert">{t('dna.loadError')}</p>
      </section>
    )
  }

  const data = state.data
  const maxDecadeCount = Math.max(1, ...data.decades.map(d => d.count))
  const maxRatingCount = Math.max(1, ...data.ratingDistribution.map(b => b.count))

  return (
    <section className="hero dna-page">
      <div className="dna-header">
        <div>
          <h1>{t('dna.title')}</h1>
          <p className="dna-subtitle">{t('dna.subtitle')}</p>
        </div>
        <div className="dna-header-links">
          <a href="/my-films">{t('nav.myFilms')}</a>
          <a href="/my-directors">{t('nav.myDirectors')}</a>
          <a href="/taste-grid">{t('grid.title')}</a>
        </div>
      </div>

      <p className="dna-privacy-note">{t('dna.privacyNote')}</p>

      <section className="dna-controls" aria-label={t('dna.controlsAria')}>
        <label className="dna-toggle">
          <input
            type="checkbox"
            checked={data.settings.aiEnabled}
            disabled={busy}
            onChange={e => void updateSettings({ aiEnabled: e.currentTarget.checked })}
          />
          <span>{t('dna.toggleAi')}</span>
        </label>
        <label className="dna-toggle">
          <input
            type="checkbox"
            checked={data.settings.includeNotes}
            disabled={busy || !data.settings.aiEnabled}
            onChange={e => void updateSettings({ includeNotes: e.currentTarget.checked })}
          />
          <span>{t('dna.toggleNotes')}</span>
        </label>
        <button
          type="button"
          className="dna-refresh-btn"
          disabled={busy || !data.settings.aiEnabled || data.evidenceLevel !== 'READY'}
          onClick={() => void refreshAi()}
        >
          {busy ? t('dna.refreshing') : t('dna.refreshBtn')}
        </button>
      </section>
      {actionError && <p role="alert">{actionError}</p>}

      <section className="dna-ai-card" aria-labelledby="dna-ai-heading">
        <div className="dna-ai-card-header">
          <h2 id="dna-ai-heading">{t('dna.aiHeading')}</h2>
          {data.aiSummary && (
            <span className="dna-status-pill">
              {data.aiStatus === 'CACHED' ? t('dna.statusCached') : t('dna.statusFresh')}
            </span>
          )}
        </div>

        {data.aiSummary ? (
          <>
            <h3 className="dna-ai-headline">{data.aiSummary.headline}</h3>
            <p className="dna-ai-summary">{data.aiSummary.summary}</p>
            {data.aiSummary.tags.length > 0 && (
              <ul className="dna-tag-list" aria-label={t('dna.tagsAria')}>
                {data.aiSummary.tags.map(tag => (
                  <li key={tag} className="dna-tag">{tag}</li>
                ))}
              </ul>
            )}
            {data.aiSummary.periodNote && (
              <p className="dna-period-note">{data.aiSummary.periodNote}</p>
            )}
            {data.aiStatus === 'QUOTA_EXCEEDED' && (
              <p className="dna-inline-notice" role="status">{t('dna.aiQuotaExceeded')}</p>
            )}
            {data.aiStatus === 'UNAVAILABLE' && (
              <p className="dna-inline-notice" role="status">{t('dna.aiUnavailable')}</p>
            )}
          </>
        ) : (
          <p className="dna-ai-empty" role="status">
            {data.aiStatus === 'DISABLED' && t('dna.aiDisabled')}
            {data.aiStatus === 'INSUFFICIENT_EVIDENCE' && t('dna.aiInsufficient')}
            {data.aiStatus === 'QUOTA_EXCEEDED' && t('dna.aiQuotaExceeded')}
            {data.aiStatus === 'UNAVAILABLE' && t('dna.aiUnavailable')}
          </p>
        )}

        {data.earliestWatchedOn && data.latestWatchedOn && (
          <p className="dna-evidence-span">
            {t('dna.evidenceSpan', { from: data.earliestWatchedOn, to: data.latestWatchedOn })}
          </p>
        )}
      </section>

      <section className="dna-stats-grid" aria-label={t('dna.statsAria')}>
        <div className="dna-stat-card">
          <span className="dna-stat-label">{t('dna.statWatched')}</span>
          <strong className="dna-stat-value">{data.watchedCount}</strong>
        </div>
        <div className="dna-stat-card">
          <span className="dna-stat-label">{t('dna.statRated')}</span>
          <strong className="dna-stat-value">{data.ratedCount}</strong>
        </div>
        <div className="dna-stat-card">
          <span className="dna-stat-label">{t('dna.statAvgRating')}</span>
          <strong className="dna-stat-value">
            {data.averageRating != null ? `★ ${data.averageRating.toFixed(2)}` : '—'}
          </strong>
        </div>
        <div className="dna-stat-card">
          <span className="dna-stat-label">{t('dna.statWatchlist')}</span>
          <strong className="dna-stat-value">{data.watchlistCount}</strong>
        </div>
      </section>

      {data.evidenceLevel === 'EMPTY' ? (
        <p className="notice" role="status">{t('dna.emptyHistory')}</p>
      ) : (
        <>
          <section className="catalog-section dna-section" aria-labelledby="dna-dimensions-heading">
            <h2 id="dna-dimensions-heading">{t('dna.dimensionsTitle')}</h2>
            {data.dimensionsSufficient ? (
              <div className="dna-dimensions-layout">
                <RadarChart dimensions={data.dimensions} t={t} />
                <ul className="dna-dimension-bars">
                  {data.dimensions.map(dim => {
                    const labelKey = DIMENSION_LABEL_KEYS[dim.key]
                    return (
                      <li key={dim.key}>
                        <div className="dna-bar-head">
                          <span>{labelKey ? t(labelKey) : dim.key}</span>
                          <span className="dna-bar-meta">
                            {dim.score} · {t('dna.matchedFilms', { count: dim.matchedCount })}
                          </span>
                        </div>
                        <div className="dna-bar-track">
                          <div className="dna-bar-fill" style={{ width: `${dim.score}%` }} />
                        </div>
                      </li>
                    )
                  })}
                </ul>
              </div>
            ) : (
              <p className="notice" role="status">{t('dna.dimensionsInsufficient')}</p>
            )}
            <p className="dna-method-note">{t('dna.dimensionsMethod')}</p>
          </section>

          {data.periodComparison && (
            <section className="catalog-section dna-section" aria-labelledby="dna-period-heading">
              <h2 id="dna-period-heading">{t('dna.periodTitle')}</h2>
              <div className="dna-period-grid">
                <div className="dna-period-card">
                  <h3>{t('dna.periodEarlier')}</h3>
                  <p className="dna-period-dates">
                    {data.periodComparison.earlier.from} – {data.periodComparison.earlier.to}
                  </p>
                  <p>
                    {t('dna.periodSummaryLine', {
                      count: data.periodComparison.earlier.count,
                      year: data.periodComparison.earlier.avgReleaseYear ?? '—',
                    })}
                  </p>
                  {data.periodComparison.earlier.avgRating != null && (
                    <p>{t('dna.statAvgRating')}: ★ {data.periodComparison.earlier.avgRating.toFixed(2)}</p>
                  )}
                  {data.periodComparison.earlier.topGenre && (
                    <p>{t('dna.periodTopGenre', { genre: data.periodComparison.earlier.topGenre })}</p>
                  )}
                </div>
                <div className="dna-period-card">
                  <h3>{t('dna.periodRecent')}</h3>
                  <p className="dna-period-dates">
                    {data.periodComparison.recent.from} – {data.periodComparison.recent.to}
                  </p>
                  <p>
                    {t('dna.periodSummaryLine', {
                      count: data.periodComparison.recent.count,
                      year: data.periodComparison.recent.avgReleaseYear ?? '—',
                    })}
                  </p>
                  {data.periodComparison.recent.avgRating != null && (
                    <p>{t('dna.statAvgRating')}: ★ {data.periodComparison.recent.avgRating.toFixed(2)}</p>
                  )}
                  {data.periodComparison.recent.topGenre && (
                    <p>{t('dna.periodTopGenre', { genre: data.periodComparison.recent.topGenre })}</p>
                  )}
                </div>
              </div>
            </section>
          )}

          <div className="dna-two-col">
            {data.decades.length > 0 && (
              <section className="catalog-section dna-section" aria-labelledby="dna-decades-heading">
                <h2 id="dna-decades-heading">{t('dna.decadesTitle')}</h2>
                <ul className="dna-bar-list">
                  {data.decades.map(dec => (
                    <li key={dec.decade}>
                      <div className="dna-bar-head">
                        <span>{dec.decade}s</span>
                        <span className="dna-bar-meta">
                          {dec.count}{dec.avgRating != null ? ` · ★ ${dec.avgRating.toFixed(1)}` : ''}
                        </span>
                      </div>
                      <div className="dna-bar-track">
                        <div className="dna-bar-fill" style={{ width: `${(dec.count / maxDecadeCount) * 100}%` }} />
                      </div>
                    </li>
                  ))}
                </ul>
              </section>
            )}

            {data.ratedCount > 0 && (
              <section className="catalog-section dna-section" aria-labelledby="dna-ratings-heading">
                <h2 id="dna-ratings-heading">{t('dna.ratingsTitle')}</h2>
                <ul className="dna-bar-list">
                  {data.ratingDistribution.map(bucket => (
                    <li key={bucket.stars}>
                      <div className="dna-bar-head">
                        <span>★ {bucket.stars.toFixed(1)}</span>
                        <span className="dna-bar-meta">{bucket.count}</span>
                      </div>
                      <div className="dna-bar-track">
                        <div className="dna-bar-fill" style={{ width: `${(bucket.count / maxRatingCount) * 100}%` }} />
                      </div>
                    </li>
                  ))}
                </ul>
              </section>
            )}
          </div>

          <div className="dna-three-col">
            {data.topGenres.length > 0 && (
              <section className="catalog-section dna-section">
                <h2>{t('dna.topGenres')}</h2>
                <ul className="dna-rank-list">
                  {data.topGenres.map(item => (
                    <li key={item.label}>
                      <span>{item.label}</span>
                      <span className="dna-bar-meta">
                        {item.count}{item.avgRating != null ? ` · ★ ${item.avgRating.toFixed(1)}` : ''}
                      </span>
                    </li>
                  ))}
                </ul>
              </section>
            )}

            {data.topCountries.length > 0 && (
              <section className="catalog-section dna-section">
                <h2>{t('dna.topCountries')}</h2>
                <ul className="dna-rank-list">
                  {data.topCountries.map(item => (
                    <li key={item.label}>
                      <span>{item.label}</span>
                      <span className="dna-bar-meta">
                        {item.count}{item.avgRating != null ? ` · ★ ${item.avgRating.toFixed(1)}` : ''}
                      </span>
                    </li>
                  ))}
                </ul>
              </section>
            )}

            {data.topLanguages.length > 0 && (
              <section className="catalog-section dna-section">
                <h2>{t('dna.topLanguages')}</h2>
                <ul className="dna-rank-list">
                  {data.topLanguages.map(item => (
                    <li key={item.label}>
                      <span>{item.label}</span>
                      <span className="dna-bar-meta">
                        {item.count}{item.avgRating != null ? ` · ★ ${item.avgRating.toFixed(1)}` : ''}
                      </span>
                    </li>
                  ))}
                </ul>
              </section>
            )}
          </div>

          <div className="dna-two-col">
            {data.topDirectors.length > 0 && (
              <section className="catalog-section dna-section">
                <h2>{t('dna.topDirectors')}</h2>
                <ul className="dna-rank-list">
                  {data.topDirectors.map(d => (
                    <li key={d.directorId}>
                      <a href={`/directors/${d.directorId}`}>{d.name}</a>
                      <span className="dna-bar-meta">
                        {d.ratedCount}{d.avgRating != null ? ` · ★ ${d.avgRating.toFixed(1)}` : ''}
                      </span>
                    </li>
                  ))}
                </ul>
              </section>
            )}

            {data.topFilms.length > 0 && (
              <section className="catalog-section dna-section">
                <h2>{t('dna.topFilms')}</h2>
                <ul className="dna-rank-list">
                  {data.topFilms.map(f => (
                    <li key={f.movieId}>
                      <a href={`/movies/${f.movieId}`}>
                        {f.title}{f.year ? ` (${f.year})` : ''}
                      </a>
                      {f.rating != null && <span className="user-rating">★ {f.rating.toFixed(1)}</span>}
                    </li>
                  ))}
                </ul>
              </section>
            )}
          </div>
        </>
      )}
    </section>
  )
}
