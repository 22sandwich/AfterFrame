import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { field, useIdentityAction, writeWithCsrf } from './identity'
import { usePrivateRecord } from './ViewingRecords'
import { useI18n } from './i18n'
import type { AskFilters } from './RecommendationPromptForm'

type DirectorLink = { id: number; name: string }
type Film = {
  id: number
  title: string
  year: number | null
  runtimeMinutes: number | null
  directors: DirectorLink[]
  imdbRating?: number | null
  posterUrl?: string | null
  mediaType?: string
  totalSeasons?: number | null
}

type ConsentStatus = {
  friendId: number
  friendName: string
  friendHasAvatar: boolean
  myConsent: boolean
  friendConsent: boolean
  active: boolean
  aiEnabled: boolean
}

type MatchResponse = {
  mode: 'openai' | 'deterministic' | 'empty'
  sparseEvidence: boolean
  filters: AskFilters | null
  items: Film[]
  reasons: Readonly<Partial<Record<number, string>>>
  notice: string | null
}

export function MovieMatchPage({ friendId }: { friendId: string }) {
  const { t, locale } = useI18n()
  const state = usePrivateRecord<ConsentStatus>(`/api/me/friends/${friendId}/match`)
  const [consentOverride, setConsentOverride] = useState<ConsentStatus | null>(null)
  const [consentNotice, setConsentNotice] = useState('')
  const [mediaScope, setMediaScope] = useState<'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'>('MOVIE')
  const [matchResult, setMatchResult] = useState<MatchResponse | null>(null)
  const [previewLoading, setPreviewLoading] = useState(false)
  const { pending, error, run } = useIdentityAction()

  const status = consentOverride ?? (state.status === 'ready' ? state.data : null)

  useEffect(() => {
    if (!status?.active) return
    const controller = new AbortController()
    setPreviewLoading(true)
    fetch(`/api/me/friends/${friendId}/match/preview?mediaScope=${mediaScope}&locale=${encodeURIComponent(locale)}`, {
      cache: 'no-store',
      signal: AbortSignal.any([controller.signal, AbortSignal.timeout(15000)]),
    })
      .then(res => (res.ok ? res.json() : null))
      .then((data: MatchResponse | null) => {
        if (!controller.signal.aborted && data) setMatchResult(data)
      })
      .catch(() => {})
      .finally(() => {
        if (!controller.signal.aborted) setPreviewLoading(false)
      })
    return () => controller.abort()
  }, [friendId, status?.active, mediaScope, locale])

  function toggleConsent(enabled: boolean) {
    setConsentNotice('')
    void run(async () => {
      const response = await writeWithCsrf(`/api/me/friends/${friendId}/match/consent`, 'PUT', { enabled })
      const updated: ConsentStatus = await response.json()
      setConsentOverride(updated)
      setConsentNotice(t('match.consentSaved'))
      if (!updated.active) {
        setMatchResult(null)
      }
    })
  }

  function submitMatch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const prompt = field(form, 'prompt').trim()
    const rawRuntime = mediaScope === 'MOVIE' ? field(form, 'maxRuntimeMinutes').trim() : ''
    const maxRuntimeMinutes = rawRuntime ? Number(rawRuntime) : null
    void run(async () => {
      const response = await writeWithCsrf(
        `/api/me/friends/${friendId}/match`,
        'POST',
        {
          prompt: prompt || null,
          maxRuntimeMinutes: maxRuntimeMinutes && Number.isInteger(maxRuntimeMinutes) ? maxRuntimeMinutes : null,
          locale,
          mediaScope,
        },
        30000,
      )
      setMatchResult(await response.json())
    })
  }

  const scopeTabs: readonly { value: 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'; label: string }[] = [
    { value: 'MOVIE', label: t('media.moviesPlural') },
    { value: 'TV_SERIES', label: t('media.tvSeries') },
    { value: 'ANIME', label: t('media.anime') },
    { value: 'DOCUMENTARY', label: t('media.documentary') },
  ]

  return (
    <section className="hero">
      <p><a href="/friends">{t('member.backToFriends')}</a></p>
      {state.status === 'guest' && <p className="notice"><a href="/sign-in">{t('nav.signIn')}</a>{t('match.signInPrompt')}</p>}
      {state.status === 'loading' && !status && <p className="notice" role="status">{t('match.loading')}</p>}
      {state.status === 'error' && <p className="notice" role="alert">{t('match.loadError')}</p>}

      {status && (
        <>
          <h1>{t('match.title', { name: status.friendName })}</h1>
          <p className="catalog-page-summary">{t('match.subtitle')}</p>

          <section className="catalog-section" aria-labelledby="match-consent-heading">
            <h2 id="match-consent-heading">{t('match.consentHeading')}</h2>
            <div className="affinity-prefs">
              <label className="affinity-toggle">
                <input
                  type="checkbox"
                  checked={status.myConsent}
                  disabled={pending}
                  onChange={event => toggleConsent(event.currentTarget.checked)}
                />
                <span>
                  <strong>{t('match.consentYourLabel', { name: status.friendName })}</strong>
                  <small>{t('match.consentYourHint')}</small>
                </span>
              </label>
              <p className="catalog-page-summary" role="status">
                {status.friendConsent
                  ? t('match.consentFriendReady', { name: status.friendName })
                  : t('match.consentFriendWaiting', { name: status.friendName })}
              </p>
              {consentNotice && <p role="status">{consentNotice}</p>}
            </div>
          </section>

          {status.active && (
            <section className="catalog-section" aria-labelledby="match-form-heading">
              <nav className="collection-chip-row rec-media-tabs" aria-label={t('series.mediaFilterAria')}>
                {scopeTabs.map(tab => (
                  <button
                    key={tab.value}
                    type="button"
                    className={`collection-chip ${mediaScope === tab.value ? 'active' : ''}`}
                    disabled={pending}
                    onClick={() => setMediaScope(tab.value)}
                  >
                    {tab.label}
                  </button>
                ))}
              </nav>
              <h2 id="match-form-heading">{t('match.submit')}</h2>
              <form className="recommendation-prompt" onSubmit={submitMatch}>
                {status.aiEnabled && (
                  <label>
                    <span>{t('match.promptLabel')} <small>(GPT-6 Luna)</small></span>
                    <input
                      name="prompt"
                      type="text"
                      maxLength={300}
                      disabled={pending}
                      placeholder={t('match.promptPlaceholder')}
                      aria-describedby="match-prompt-hint"
                    />
                  </label>
                )}
                {status.aiEnabled && (
                  <p className="recommendation-prompt-example" id="match-prompt-hint">{t('match.promptHint')}</p>
                )}
                <div className="recommendation-filter">
                  {mediaScope === 'MOVIE' && (
                    <label>
                      <span>{t('match.maxRuntimeLabel')}</span>
                      <input name="maxRuntimeMinutes" type="number" min={1} max={1000} step={1} disabled={pending} placeholder={t('rec.noLimit')} />
                    </label>
                  )}
                  <button disabled={pending}>{pending ? t('match.finding') : t('match.submit')}</button>
                </div>
              </form>
              {error && <p className="notice" role="alert">{error}</p>}
            </section>
          )}

          {previewLoading && !matchResult && <p className="notice" role="status">{t('match.finding')}</p>}
          {matchResult && (
            <section className="catalog-section" aria-labelledby="match-results-heading">
              <h2 id="match-results-heading">{t('match.resultsHeading')}</h2>
              {matchResult.sparseEvidence && (
                <p className="catalog-page-summary" role="status">{t('match.sparseNotice')}</p>
              )}
              {matchResult.notice && <p className="notice" role="status">{matchResult.notice}</p>}
              {matchResult.items.length > 0 && (
                <ul className="recommendation-grid">
                  {matchResult.items.map(film => (
                    <li key={film.id} className={film.posterUrl ? 'recommendation-card has-poster' : 'recommendation-card'}>
                      {film.posterUrl && (
                        <a className="film-poster-cover" href={`/movies/${film.id}`} tabIndex={-1} aria-hidden="true">
                          <img src={film.posterUrl} alt="" loading="lazy" decoding="async" />
                        </a>
                      )}
                      <div className="recommendation-body">
                        <h3><a href={`/movies/${film.id}`}>{film.title}</a></h3>
                        <div className="recommendation-details">
                          <p>
                            {film.year ?? t('common.yearUnknown')}
                            {mediaScope !== 'MOVIE' ? (
                              film.totalSeasons != null && film.totalSeasons > 0 ? (
                                <> · {t(film.totalSeasons === 1 ? 'common.seasonSingular' : 'common.seasonPlural', { count: film.totalSeasons })}</>
                              ) : null
                            ) : (
                              <> · {film.runtimeMinutes === null ? t('common.runtimeUnknown') : t('common.minutes', { minutes: film.runtimeMinutes })}</>
                            )}
                            {film.imdbRating != null && <> · <span className="imdb-rating">IMDb {film.imdbRating.toFixed(1)}</span></>}
                          </p>
                          <p>
                            {film.directors.length > 0
                              ? film.directors.map((d, i) => (
                                <span key={d.id}>
                                  {i > 0 && ', '}
                                  <a href={`/directors/${d.id}`}>{d.name}</a>
                                </span>
                              ))
                              : t('common.directorUnknown')}
                          </p>
                          {matchResult.reasons[film.id] && (
                            <div className="recommendation-reason">
                              <p>{matchResult.reasons[film.id]}</p>
                            </div>
                          )}
                        </div>
                      </div>
                    </li>
                  ))}
                </ul>
              )}
            </section>
          )}
        </>
      )}
    </section>
  )
}
