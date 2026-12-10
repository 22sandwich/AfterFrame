import { useState } from 'react'
import { profileChangedEvent, useIdentityAction, writeWithCsrf } from './identity'
import { usePrivateRecord } from './ViewingRecords'
import { ClientPagination, FilmPageSummary } from './FilmPagination'
import { useI18n } from './i18n'

type DirectorEntry = {
  directorId: number
  name: string
  portraitUrl: string | null
  averageRating: number
  ratedFilmCount: number
  qualified: boolean
}

type Preferences = {
  navVisible: boolean
  shareVisible: boolean
}

type AffinityView = {
  items: DirectorEntry[]
  preferences: Preferences
  qualifiedThreshold: number
}

function AffinityAvatar({ name, portraitUrl }: { name: string; portraitUrl: string | null }) {
  const { t } = useI18n()
  const [failed, setFailed] = useState(false)
  if (portraitUrl && !failed) {
    return (
      <img
        className="affinity-portrait"
        src={portraitUrl}
        alt={t('director.portraitAlt', { name })}
        loading="lazy"
        decoding="async"
        onError={() => setFailed(true)}
      />
    )
  }
  const initials = name.trim().split(/\s+/).slice(0, 2).map(part => Array.from(part)[0]).join('')
  return <span className="affinity-initials" aria-hidden="true">{initials}</span>
}

const DIRECTOR_PAGE_SIZE = 12

function DirectorAffinityList({
  items, showRank, sectionId,
}: {
  items: DirectorEntry[]
  showRank: boolean
  sectionId: string
}) {
  const { t } = useI18n()
  const [page, setPage] = useState(0)
  const totalPages = Math.max(1, Math.ceil(items.length / DIRECTOR_PAGE_SIZE))
  const safePage = Math.min(page, totalPages - 1)
  const start = safePage * DIRECTOR_PAGE_SIZE
  const pageItems = items.slice(start, start + DIRECTOR_PAGE_SIZE)
  const totals = {
    items: pageItems,
    page: safePage,
    hasMore: safePage + 1 < totalPages,
    totalItems: items.length,
    totalPages: items.length ? totalPages : 0,
  }
  return (
    <>
      {totalPages > 1 && (
        <FilmPageSummary
          data={totals}
          singular={t('member.directorSingular')}
          plural={t('member.directorPlural')}
        />
      )}
      <ol className="affinity-grid">
        {pageItems.map((item, index) => (
          <li key={item.directorId} className="affinity-card">
            <a href={`/directors/${item.directorId}`} className="affinity-card-link">
              <AffinityAvatar name={item.name} portraitUrl={item.portraitUrl} />
              <div className="affinity-meta">
                <div className="affinity-name-row">
                  {showRank && <span className="affinity-rank">#{start + index + 1}</span>}
                  <h3>{item.name}</h3>
                </div>
                <p className="affinity-score">
                  <span className="imdb-rating">{t('affinity.averageOutOfFive', { avg: item.averageRating.toFixed(2) })}</span>
                  {' · '}
                  <span>
                    {item.ratedFilmCount === 1
                      ? t('affinity.ratedCountSingular', { count: item.ratedFilmCount })
                      : t('affinity.ratedCountPlural', { count: item.ratedFilmCount })}
                  </span>
                </p>
              </div>
            </a>
          </li>
        ))}
      </ol>
      <ClientPagination
        page={safePage}
        totalPages={totalPages}
        label={t('member.directorPagesAria')}
        sectionId={sectionId}
        onChange={setPage}
      />
    </>
  )
}

export function DirectorAffinityPage() {
  const { t } = useI18n()
  const state = usePrivateRecord<AffinityView>('/api/me/director-affinity')
  const [prefsOverride, setPrefsOverride] = useState<Preferences | null>(null)
  const [savedNotice, setSavedNotice] = useState('')
  const { pending, error, run } = useIdentityAction()

  const data = state.status === 'ready' ? state.data : null
  const prefs = prefsOverride ?? data?.preferences ?? null
  const qualified = data?.items.filter(item => item.qualified) ?? []
  const smallSample = data?.items.filter(item => !item.qualified) ?? []

  function updatePreference(patch: Partial<Preferences>) {
    setSavedNotice('')
    void run(async () => {
      const response = await writeWithCsrf('/api/me/director-affinity/preferences', 'PUT', patch)
      const updated: Preferences = await response.json()
      setPrefsOverride(updated)
      setSavedNotice(t('affinity.prefsSaved'))
      window.dispatchEvent(new Event(profileChangedEvent))
    })
  }

  return (
    <section className="hero">
      <h1>{t('affinity.title')}</h1>
      <p className="catalog-page-summary">{t('affinity.subtitle')}</p>
      {state.status === 'guest' && <p className="notice"><a href="/sign-in">{t('nav.signIn')}</a>{t('affinity.signInPrompt')}</p>}
      {state.status === 'loading' && <p className="notice" role="status">{t('affinity.loading')}</p>}
      {state.status === 'error' && <p className="notice" role="alert">{t('affinity.loadError')}</p>}

      {data && (
        <>
          {data.items.length === 0 ? (
            <p className="notice" role="status">{t('affinity.empty')}</p>
          ) : (
            <>
              {qualified.length > 0 && (
                <section id="qualified-directors-section" className="catalog-section" aria-labelledby="qualified-directors-heading">
                  <h2 id="qualified-directors-heading">
                    {t('affinity.qualifiedHeading', { threshold: data.qualifiedThreshold })}
                  </h2>
                  <DirectorAffinityList items={qualified} showRank sectionId="qualified-directors-section" />
                </section>
              )}
              {smallSample.length > 0 && (
                <section id="small-sample-directors-section" className="catalog-section" aria-labelledby="small-sample-directors-heading">
                  <h2 id="small-sample-directors-heading">
                    {t('affinity.smallSampleHeading', { threshold: data.qualifiedThreshold })}
                  </h2>
                  <p className="catalog-page-summary">{t('affinity.smallSampleNote')}</p>
                  <DirectorAffinityList items={smallSample} showRank={false} sectionId="small-sample-directors-section" />
                </section>
              )}
            </>
          )}

          {prefs && (
            <section className="catalog-section" aria-labelledby="affinity-prefs-heading">
              <h2 id="affinity-prefs-heading">{t('affinity.prefsHeading')}</h2>
              <div className="affinity-prefs">
                <label className="affinity-toggle">
                  <input
                    type="checkbox"
                    checked={prefs.navVisible}
                    disabled={pending}
                    onChange={event => updatePreference({ navVisible: event.currentTarget.checked })}
                  />
                  <span>
                    <strong>{t('affinity.navVisibleLabel')}</strong>
                    <small>{t('affinity.navVisibleHint')}</small>
                  </span>
                </label>
                <label className="affinity-toggle">
                  <input
                    type="checkbox"
                    checked={prefs.shareVisible}
                    disabled={pending}
                    onChange={event => updatePreference({ shareVisible: event.currentTarget.checked })}
                  />
                  <span>
                    <strong>{t('affinity.shareVisibleLabel')}</strong>
                    <small>{t('affinity.shareVisibleHint')}</small>
                  </span>
                </label>
                {savedNotice && <p role="status">{savedNotice}</p>}
                {error && <p role="alert">{error}</p>}
              </div>
            </section>
          )}
        </>
      )}
    </section>
  )
}
