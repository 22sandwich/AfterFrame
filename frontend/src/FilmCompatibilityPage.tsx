import { useEffect, useState } from 'react'
import { writeWithCsrf } from './identity'
import { useI18n } from './i18n'
import type { MessageKey } from './locales/en'

type FriendInfo = {
  id: number
  displayName: string
  hasAvatar: boolean
  ratingsShareVisible: boolean
}

type SharedDirector = {
  directorId: number
  name: string
}

type CommonFilm = {
  movieId: number
  title: string
  year: number | null
  myRating: number | null
  friendRating: number | null
  bothLoved: boolean
}

type CompatibilityReport = {
  evidenceLevel: 'READY' | 'INSUFFICIENT'
  overallScore: number | null
  band: 'HIGH' | 'MODERATE' | 'COMPLEMENTARY' | 'DIVERGENT' | 'INSUFFICIENT'
  myFilmCount: number
  friendFilmCount: number
  commonWatchedCount: number
  commonRatedCount: number
  onlyMeCount: number
  onlyFriendCount: number
  genreSimilarity: number
  directorSimilarity: number
  eraSimilarity: number
  ratingAgreement: number | null
  sharedGenres: string[]
  sharedDirectors: SharedDirector[]
  myDistinctGenres: string[]
  friendDistinctGenres: string[]
  commonFilms: CommonFilm[]
}

type CompatibilityResponse = {
  friend: FriendInfo
  myConsent: boolean
  friendConsent: boolean
  consentActive: boolean
  report: CompatibilityReport | null
}

type LoadState =
  | { status: 'loading' }
  | { status: 'guest' }
  | { status: 'notFound' }
  | { status: 'error' }
  | { status: 'ready'; data: CompatibilityResponse }

const BAND_LABEL_KEYS: Record<CompatibilityReport['band'], MessageKey> = {
  HIGH: 'compat.bandHigh',
  MODERATE: 'compat.bandModerate',
  COMPLEMENTARY: 'compat.bandComplementary',
  DIVERGENT: 'compat.bandDivergent',
  INSUFFICIENT: 'compat.bandInsufficient',
}

export function FilmCompatibilityPage({ friendId }: { friendId: string }) {
  const { t, locale } = useI18n()
  const [mediaType, setMediaType] = useState<'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'>('MOVIE')
  const [state, setState] = useState<LoadState>({ status: 'loading' })
  const [busy, setBusy] = useState(false)
  const [actionError, setActionError] = useState('')
  const [reloadTick, setReloadTick] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    async function load() {
      setState(prev => (prev.status === 'ready' ? prev : { status: 'loading' }))
      setActionError('')
      try {
        const res = await fetch(`/api/me/friends/${friendId}/compatibility?mediaType=${mediaType}`, {
          cache: 'no-store',
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(12000)]),
        })
        if (controller.signal.aborted) return
        if (res.status === 401) {
          setState({ status: 'guest' })
          return
        }
        if (res.status === 404 || res.status === 400) {
          setState({ status: 'notFound' })
          return
        }
        if (!res.ok) {
          setState({ status: 'error' })
          return
        }
        const data: CompatibilityResponse = await res.json()
        if (!controller.signal.aborted) setState({ status: 'ready', data })
      } catch {
        if (!controller.signal.aborted) setState({ status: 'error' })
      }
    }
    void load()
    return () => controller.abort()
  }, [friendId, mediaType, locale, reloadTick])

  async function toggleConsent(enabled: boolean) {
    if (busy) return
    setBusy(true)
    setActionError('')
    try {
      await writeWithCsrf(`/api/me/friends/${friendId}/match/consent`, 'PUT', { enabled })
      setReloadTick(v => v + 1)
    } catch {
      setActionError(t('compat.consentError'))
    } finally {
      setBusy(false)
    }
  }

  if (state.status === 'loading') {
    return (
      <section className="hero">
        <h1>{t('compat.title')}</h1>
        <p className="notice" role="status">{t('compat.loading')}</p>
      </section>
    )
  }

  if (state.status === 'guest') {
    return (
      <section className="hero">
        <h1>{t('compat.title')}</h1>
        <p><a href="/sign-in">{t('nav.signIn')}</a>{t('compat.signInPrompt')}</p>
      </section>
    )
  }

  if (state.status === 'notFound') {
    return (
      <section className="hero">
        <h1>{t('compat.title')}</h1>
        <p className="notice">{t('compat.notFriends')}</p>
        <p><a href="/friends">{t('compat.backFriends')}</a></p>
      </section>
    )
  }

  if (state.status === 'error') {
    return (
      <section className="hero">
        <h1>{t('compat.title')}</h1>
        <p role="alert">{t('compat.loadError')}</p>
      </section>
    )
  }

  const { friend, myConsent, friendConsent, consentActive, report } = state.data

  return (
    <section className="hero compat-page">
      <div className="dna-header">
        <div>
          <h1>{t('compat.titleWithFriend', { name: friend.displayName })}</h1>
          <p className="dna-subtitle">{t('compat.subtitle')}</p>
        </div>
        <div className="dna-header-links">
          <a href={`/match/${friend.id}`}>{t('match.navLink')}</a>
          <a href={`/members/${friend.id}`}>{t('friends.viewProfile')}</a>
          <a href="/friends">{t('compat.backFriends')}</a>
        </div>
      </div>

      <p className="dna-privacy-note">{t('compat.disclaimer')}</p>

      <nav className="collection-chip-row rec-media-tabs" aria-label={t('series.mediaFilterAria')}>
        {([
          { value: 'MOVIE', label: t('media.moviesPlural') },
          { value: 'TV_SERIES', label: t('media.tvSeries') },
          { value: 'ANIME', label: t('media.anime') },
          { value: 'DOCUMENTARY', label: t('media.documentary') },
        ] as const).map(tab => (
          <button
            key={tab.value}
            type="button"
            className={`collection-chip ${mediaType === tab.value ? 'active' : ''}`}
            disabled={busy}
            onClick={() => setMediaType(tab.value)}
          >
            {tab.label}
          </button>
        ))}
      </nav>

      <section className="dna-controls" aria-label={t('compat.consentAria')}>
        <label className="dna-toggle">
          <input
            type="checkbox"
            checked={myConsent}
            disabled={busy}
            onChange={e => void toggleConsent(e.currentTarget.checked)}
          />
          <span>{t('compat.myConsentLabel')}</span>
        </label>
        <span className="dna-bar-meta">
          {friendConsent
            ? t('compat.friendConsentOn', { name: friend.displayName })
            : t('compat.friendConsentOff', { name: friend.displayName })}
        </span>
      </section>
      {actionError && <p role="alert">{actionError}</p>}

      {!consentActive || !report ? (
        <section className="dna-ai-card">
          <h2 className="compat-gate-title">{t('compat.consentRequiredTitle')}</h2>
          <p className="dna-ai-empty">{t('compat.consentRequiredBody', { name: friend.displayName })}</p>
        </section>
      ) : (
        <>
          <section className="dna-ai-card compat-summary-card">
            <div className="dna-ai-card-header">
              <h2>{t('compat.overallHeading')}</h2>
              <span className="dna-status-pill">{t(BAND_LABEL_KEYS[report.band])}</span>
            </div>

            {report.evidenceLevel === 'READY' && report.overallScore != null ? (
              <div className="compat-score-row">
                <strong className="compat-score-number">{report.overallScore}<span>/100</span></strong>
                <p className="compat-score-caption">
                  {t('compat.sampleSummary', {
                    mine: report.myFilmCount,
                    friendName: friend.displayName,
                    theirs: report.friendFilmCount,
                    common: report.commonWatchedCount,
                    rated: report.commonRatedCount,
                  })}
                </p>
              </div>
            ) : (
              <p className="dna-ai-empty" role="status">
                {t('compat.insufficientBody', {
                  mine: report.myFilmCount,
                  friendName: friend.displayName,
                  theirs: report.friendFilmCount,
                })}
              </p>
            )}
          </section>

          <section className="dna-stats-grid" aria-label={t('compat.countsAria')}>
            <div className="dna-stat-card">
              <span className="dna-stat-label">{t('compat.statCommonWatched')}</span>
              <strong className="dna-stat-value">{report.commonWatchedCount}</strong>
            </div>
            <div className="dna-stat-card">
              <span className="dna-stat-label">{t('compat.statCommonRated')}</span>
              <strong className="dna-stat-value">{report.commonRatedCount}</strong>
            </div>
            <div className="dna-stat-card">
              <span className="dna-stat-label">{t('compat.statOnlyYou')}</span>
              <strong className="dna-stat-value">{report.onlyMeCount}</strong>
            </div>
            <div className="dna-stat-card">
              <span className="dna-stat-label">{t('compat.statOnlyFriend', { name: friend.displayName })}</span>
              <strong className="dna-stat-value">{report.onlyFriendCount}</strong>
            </div>
          </section>

          <section className="catalog-section dna-section" aria-labelledby="compat-metrics-heading">
            <h2 id="compat-metrics-heading">{t('compat.metricsHeading')}</h2>
            <ul className="dna-bar-list">
              <li>
                <div className="dna-bar-head">
                  <span>{t('compat.metricGenre')}</span>
                  <span className="dna-bar-meta">{report.genreSimilarity}/100</span>
                </div>
                <div className="dna-bar-track">
                  <div className="dna-bar-fill" style={{ width: `${report.genreSimilarity}%` }} />
                </div>
              </li>
              <li>
                <div className="dna-bar-head">
                  <span>{t('compat.metricDirector')}</span>
                  <span className="dna-bar-meta">{report.directorSimilarity}/100</span>
                </div>
                <div className="dna-bar-track">
                  <div className="dna-bar-fill" style={{ width: `${report.directorSimilarity}%` }} />
                </div>
              </li>
              <li>
                <div className="dna-bar-head">
                  <span>{t('compat.metricEra')}</span>
                  <span className="dna-bar-meta">{report.eraSimilarity}/100</span>
                </div>
                <div className="dna-bar-track">
                  <div className="dna-bar-fill" style={{ width: `${report.eraSimilarity}%` }} />
                </div>
              </li>
              <li>
                <div className="dna-bar-head">
                  <span>{t('compat.metricRating')}</span>
                  <span className="dna-bar-meta">
                    {report.ratingAgreement != null
                      ? `${report.ratingAgreement}/100`
                      : t('compat.noCommonRated')}
                  </span>
                </div>
                <div className="dna-bar-track">
                  <div className="dna-bar-fill" style={{ width: `${report.ratingAgreement ?? 0}%` }} />
                </div>
              </li>
            </ul>
            <p className="dna-method-note">{t('compat.methodNote')}</p>
          </section>

          <div className="dna-two-col">
            <section className="catalog-section dna-section">
              <h2>{t('compat.sharedGenres')}</h2>
              {report.sharedGenres.length > 0 ? (
                <ul className="dna-tag-list">
                  {report.sharedGenres.map(g => (
                    <li key={g} className="dna-tag">{g}</li>
                  ))}
                </ul>
              ) : (
                <p className="notice">{t('compat.noSharedGenres')}</p>
              )}
            </section>

            <section className="catalog-section dna-section">
              <h2>{t('compat.sharedDirectors')}</h2>
              {report.sharedDirectors.length > 0 ? (
                <ul className="dna-rank-list">
                  {report.sharedDirectors.map(d => (
                    <li key={d.directorId}>
                      <a href={`/directors/${d.directorId}`}>{d.name}</a>
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="notice">{t('compat.noSharedDirectors')}</p>
              )}
            </section>
          </div>

          <section className="catalog-section dna-section" aria-labelledby="compat-diff-heading">
            <h2 id="compat-diff-heading">{t('compat.differencesHeading')}</h2>
            <div className="dna-period-grid">
              <div className="dna-period-card">
                <h3>{t('compat.yourLeans')}</h3>
                {report.myDistinctGenres.length > 0 ? (
                  <ul className="dna-tag-list">
                    {report.myDistinctGenres.map(g => (
                      <li key={g} className="dna-tag">{g}</li>
                    ))}
                  </ul>
                ) : (
                  <p className="dna-ai-empty">{t('compat.noDistinctGenres')}</p>
                )}
              </div>
              <div className="dna-period-card">
                <h3>{t('compat.friendLeans', { name: friend.displayName })}</h3>
                {report.friendDistinctGenres.length > 0 ? (
                  <ul className="dna-tag-list">
                    {report.friendDistinctGenres.map(g => (
                      <li key={g} className="dna-tag">{g}</li>
                    ))}
                  </ul>
                ) : (
                  <p className="dna-ai-empty">{t('compat.noDistinctGenres')}</p>
                )}
              </div>
            </div>
          </section>

          <section className="catalog-section dna-section" aria-labelledby="compat-common-heading">
            <h2 id="compat-common-heading">{t('compat.commonFilmsHeading')}</h2>
            {report.commonFilms.length > 0 ? (
              <ul className="dna-rank-list">
                {report.commonFilms.map(film => (
                  <li key={film.movieId}>
                    <div>
                      <a href={`/movies/${film.movieId}`}>
                        {film.title}{film.year ? ` (${film.year})` : ''}
                      </a>
                      {film.bothLoved && (
                        <span className="compat-loved-badge">{t('compat.bothLoved')}</span>
                      )}
                    </div>
                    <span className="dna-bar-meta">
                      {film.myRating != null ? `${t('compat.youShort')} ★ ${film.myRating.toFixed(1)}` : ''}
                      {film.myRating != null && film.friendRating != null ? ' · ' : ''}
                      {film.friendRating != null ? `${friend.displayName} ★ ${film.friendRating.toFixed(1)}` : ''}
                    </span>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="notice">{t('compat.noCommonFilms')}</p>
            )}
          </section>
        </>
      )}
    </section>
  )
}
