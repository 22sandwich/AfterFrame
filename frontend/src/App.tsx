import { useEffect, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { AccountNav, Register, SignIn } from './AccountPages'
import { AccountProfile } from './AccountProfile'
import { AdminInvitations } from './AdminInvitations'
import { FilmViewingRecord, MyFilms, RecentWatchedFilms, statusLabels, usePrivateRecord, viewingStatus, ViewingStatusFilters } from './ViewingRecords'
import { FilmJournal, ratings } from './FilmJournal'
import type { ViewingStatus } from './ViewingRecords'
import { PasswordReset } from './PasswordReset'
import { RecommendationPromptForm } from './RecommendationPromptForm'
import { DirectorPortrait } from './CatalogArtwork'
import { field, useIdentityAction, writeWithCsrf } from './identity'
import type { Member } from './identity'

type Director = { id: number; name: string; wikidataQid?: string | null }
type Film = {
  id: number
  title: string
  originalTitle: string | null
  year: number | null
  runtimeMinutes: number | null
  directors: Director[]
}
type FilmPage = { items: Film[]; page: number; size: number; hasMore: boolean }
type CountedFilmPage = FilmPage & { totalItems: number; totalPages: number }
type DirectorEvidence = { directorId: number; ratedFilmCount: number }
type RecommendationPage = CountedFilmPage & {
  maxRuntimeMinutes?: number | null
  directorEvidence?: Readonly<Partial<Record<number, DirectorEvidence>>>
  watchlistEvidence?: Readonly<Partial<Record<number, number>>>
}
type Source = { provider: string; itemId: string; url: string; license: string; licenseUrl: string }
type FilmDetails = { movie: Film; sources: Source[] }
type DirectorDetails = { director: Director; sources: Source[]; collectedFilms: FilmPage }
type FilmStatuses = Readonly<Partial<Record<number, ViewingStatus>>>
type MemberDirectorDetails = DirectorDetails & { viewingStatuses: FilmStatuses }

type CatalogState<T> =
  | { status: 'loading' }
  | { status: 'ready'; data: T }
  | { status: 'error'; message: string; retryable: boolean }

const unavailable = 'The catalog is temporarily unavailable. Please try again.'

function CatalogRequest<T>({ endpoint, children }: { endpoint: string; children: (data: T) => ReactNode }) {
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
            message: response.status >= 500 ? unavailable : detail ?? 'The catalog request could not be completed.',
            retryable: response.status >= 500,
          })
          return
        }
        const data: T = await response.json()
        if (!controller.signal.aborted) setState({ status: 'ready', data })
      } catch {
        if (!controller.signal.aborted) setState({ status: 'error', message: unavailable, retryable: true })
      }
    }
    void load()
    return () => controller.abort()
  }, [endpoint, attempt])

  if (state.status === 'loading') return <p className="notice" role="status">Loading catalog…</p>
  if (state.status === 'error') {
    return (
      <div className="notice">
        <p role="alert">{state.message}</p>
        {state.retryable && (
          <button type="button" onClick={() => {
            setState({ status: 'loading' })
            retry(value => value + 1)
          }}>
            Try again
          </button>
        )}
      </div>
    )
  }
  return children(state.data)
}

function pageHref(params: URLSearchParams, page: number) {
  const next = new URLSearchParams(params)
  if (page === 0) next.delete('page')
  else next.set('page', String(page))
  const query = next.toString()
  return query ? `?${query}` : window.location.pathname
}

function Pagination({ data, params }: { data: FilmPage; params: URLSearchParams }) {
  if (!data.hasMore && data.page === 0) return null
  return (
    <nav className="pagination" aria-label="Film pages">
      {data.page > 0 && <a href={pageHref(params, data.page - 1)}>Previous</a>}
      <span>Page {data.page + 1}</span>
      {data.hasMore && <a href={pageHref(params, data.page + 1)}>Next</a>}
    </nav>
  )
}

function NumberedPagination({ data, params, label, resultsId }: {
  data: CountedFilmPage; params: URLSearchParams; label: string; resultsId: string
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

function FilmPageSummary({ data }: { data: CountedFilmPage }) {
  if (!data.totalItems) return null
  return (
    <p className="catalog-page-summary">
      {data.totalItems.toLocaleString('en')}{data.totalItems === 1 ? ' film' : ' films'}
      {data.items.length > 0 && ` · Page ${data.page + 1} of ${data.totalPages}`}
    </p>
  )
}

function DirectorLinks({ directors }: { directors: Director[] }) {
  if (!directors.length) return <span>Director unknown</span>
  return directors.map((director, index) => (
    <span key={director.id}>
      {index > 0 && ', '}
      <a href={`/directors/${director.id}`}>{director.name}</a>
    </span>
  ))
}

function FilmList({ films, statuses }: { films: Film[]; statuses?: FilmStatuses }) {
  return (
    <ul className="film-list">
      {films.map(film => {
        const status = statuses?.[film.id]
        return (
          <li key={film.id}>
            <div>
              <h3><a href={`/movies/${film.id}`}>{film.title}</a></h3>
              {film.originalTitle && film.originalTitle !== film.title && <p>{film.originalTitle}</p>}
            </div>
            <p className="film-meta">
              <span>{film.year ?? 'Year unknown'}</span>
              <span><DirectorLinks directors={film.directors} /></span>
              {status && <span className="film-status">{statusLabels[status]}</span>}
            </p>
          </li>
        )
      })}
    </ul>
  )
}

function FilmCard({ film, heading: Heading = 'h2', children }: {
  film: Film; heading?: 'h2' | 'h3'; children?: ReactNode
}) {
  return (
    <li className="recommendation-card">
      <Heading><a href={`/movies/${film.id}`}>{film.title}</a></Heading>
      <div className="recommendation-details">
        <p>{film.year ?? 'Year unknown'} · {film.runtimeMinutes === null ? 'Runtime unknown' : `${film.runtimeMinutes} min`}</p>
        <p><DirectorLinks directors={film.directors} /></p>
        {children}
      </div>
    </li>
  )
}

function RecommendationCard({ film, evidence, watchlistDirectorId, runtimeLimit }: {
  film: Film; evidence?: DirectorEvidence; watchlistDirectorId?: number; runtimeLimit: number | null
}) {
  const director = film.directors.find(item => item.id === evidence?.directorId)
  const watchlistDirector = film.directors.find(item => item.id === watchlistDirectorId)
  const fitsRuntime = runtimeLimit !== null && film.runtimeMinutes !== null && film.runtimeMinutes <= runtimeLimit
  return (
    <FilmCard film={film}>
      <div className="recommendation-reason">
        {fitsRuntime && <p>Fits your {runtimeLimit}-minute limit.</p>}
        {director && evidence && (
          <p>Your ratings of {evidence.ratedFilmCount} other {evidence.ratedFilmCount === 1 ? 'film' : 'films'} by{' '}
            <a href={`/directors/${director.id}`}>{director.name}</a> helped rank this film.</p>
        )}
        {watchlistDirector && (
          <p>Moved up because another film by <a href={`/directors/${watchlistDirector.id}`}>{watchlistDirector.name}</a>{' '}
            is on your watchlist.</p>
        )}
        {!fitsRuntime && !director && !watchlistDirector && <p>Unwatched in your records.</p>}
      </div>
    </FilmCard>
  )
}

function RecommendationsPage({ params }: { params: URLSearchParams }) {
  const maxRuntime = params.get('maxRuntimeMinutes') ?? ''
  const page = params.get('page')
  const filters = new URLSearchParams()
  if (maxRuntime) filters.set('maxRuntimeMinutes', maxRuntime)
  const query = new URLSearchParams(filters)
  if (page !== null) query.set('page', page)
  query.set('size', '6')
  const state = usePrivateRecord<RecommendationPage>(`/api/me/recommendations/candidates?${query}`)
  const result = state.status === 'ready' ? state.data : null
  const requestedLimit = Number(maxRuntime)
  const fallbackLimit = Number.isInteger(requestedLimit) && requestedLimit > 0 && requestedLimit <= 2147483647
    ? requestedLimit : null
  const appliedLimit = result?.maxRuntimeMinutes === undefined ? fallbackLimit : result.maxRuntimeMinutes

  return (
    <>
      <section className="hero">
        <h1>Recommendations</h1>
        {state.status === 'ready' && <RecommendationPromptForm />}
        {(state.status === 'ready' || state.status === 'error') && (
          <form className="recommendation-filter" action="/recommendations" method="get">
            <label>
              <span>Maximum runtime (minutes)</span>
              <input name="maxRuntimeMinutes" type="number" min="1" max="2147483647" step="1"
                defaultValue={maxRuntime} placeholder="No limit" />
            </label>
            <button>Apply filter</button>
            {maxRuntime && <a href="/recommendations">Clear filter</a>}
          </form>
        )}
        {state.status === 'guest' && <p className="notice"><a href="/sign-in">Sign in</a> to see your recommendations.</p>}
        {state.status === 'loading' && <p className="notice" role="status">Loading recommendations…</p>}
        {state.status === 'error' && (
          <div className="notice">
            <p role="alert">Recommendations could not be loaded.</p>
            <button type="button" onClick={() => window.location.reload()}>Try again</button>
          </div>
        )}
      </section>
      {result && (
        <section id="recommendation-results" className="catalog-section" aria-label="Recommended films">
          <FilmPageSummary data={result} />
          {result.items.length ? (
            <ul className="recommendation-grid">
              {result.items.map(film => (
                <RecommendationCard key={film.id} film={film} evidence={result.directorEvidence?.[film.id]}
                  watchlistDirectorId={result.watchlistEvidence?.[film.id]}
                  runtimeLimit={appliedLimit} />
              ))}
            </ul>
          ) : (
            <p className="notice" role="status">{result.totalItems > 0
              ? 'No recommendations on this page.'
              : maxRuntime ? 'No unwatched films fit this runtime limit.' : 'No unwatched films are available in the catalog.'}</p>
          )}
          <NumberedPagination data={result} params={filters} label="Recommendation pages" resultsId="recommendation-results" />
        </section>
      )}
    </>
  )
}

function Sources({ sources }: { sources: Source[] }) {
  if (!sources.length) return null
  return (
    <section className="sources" aria-label="Sources">
      <h2>Sources</h2>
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
  const query = params.get('query')?.trim() ?? ''
  const year = params.get('year') ?? ''
  const page = params.get('page')
  const endpoint = new URLSearchParams({ query, size: '18' })
  const browseEndpoint = new URLSearchParams({ size: '18' })
  if (year) endpoint.set('year', year)
  if (page !== null) {
    endpoint.set('page', page)
    browseEndpoint.set('page', page)
  }

  return (
    <>
      <section className="hero">
        <h1>Find a film</h1>
        <form className="search-form" action="/" method="get" role="search" aria-label="Film catalog">
          <label>
            <span>Film title</span>
            <input name="query" type="search" defaultValue={query} required placeholder="e.g. Inception" />
          </label>
          <label>
            <span>Year <small>(optional)</small></span>
            <input name="year" type="number" min="1" max="2147483647" defaultValue={year} placeholder="2010" />
          </label>
          <button>Search</button>
        </form>
      </section>
      {query ? (
        <section id="catalog-results" className="catalog-section" aria-label="Search results">
          <h2>Search results</h2>
          <CatalogRequest<CountedFilmPage> endpoint={`/api/movies?${endpoint}`}>
            {data => (
              <>
                <FilmPageSummary data={data} />
                {data.items.length ? <FilmList films={data.items} /> : (
                  <p className="notice" role="status">{data.page > 0 ? 'No films on this page.' : 'No films match your search.'}</p>
                )}
                <NumberedPagination data={data} params={params} label="Catalog pages" resultsId="catalog-results" />
              </>
            )}
          </CatalogRequest>
        </section>
      ) : params.has('query') ? (
        <p className="notice" role="alert">Enter a film title to search.</p>
      ) : (
        <>
          <section id="catalog-results" className="catalog-section" aria-labelledby="browse-films">
            <h2 id="browse-films">Browse all films</h2>
            <CatalogRequest<CountedFilmPage> endpoint={`/api/movies/browse?${browseEndpoint}`}>
              {data => (
                <>
                  <FilmPageSummary data={data} />
                  {data.items.length ? (
                    <ul className="recommendation-grid">
                      {data.items.map(film => <FilmCard key={film.id} film={film} heading="h3" />)}
                    </ul>
                  ) : <p className="notice" role="status">{data.totalItems ? 'No films on this page.' : 'The catalog has no films yet.'}</p>}
                  <NumberedPagination data={data} params={params} label="Catalog pages" resultsId="catalog-results" />
                </>
              )}
            </CatalogRequest>
          </section>
          <RecentWatchedFilms />
        </>
      )}
    </>
  )
}

type OnboardingSelection = { movieId: number; title: string; status: ViewingStatus; rating: number | null }

function OnboardingPage() {
  const member = usePrivateRecord<Member>('/api/auth/session')
  const [query, setQuery] = useState('')
  const [selected, setSelected] = useState<OnboardingSelection[]>([])
  const { pending, error, run } = useIdentityAction()

  if (member.status === 'loading') return <p className="notice" role="status">Loading your account…</p>
  if (member.status === 'guest') return <p className="notice"><a href="/sign-in">Sign in</a> to choose films.</p>
  if (member.status === 'error') return <p className="notice" role="alert">Your account could not be loaded.</p>
  if (member.status !== 'ready' || !member.data?.onboardingPending) {
    return <p className="notice"><a href="/">Go to the film catalog</a></p>
  }

  function search(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setQuery(field(new FormData(event.currentTarget), 'query').trim())
  }

  function select(film: Film, status: ViewingStatus | null) {
    setSelected(previous => {
      const retained = previous.filter(item => item.movieId !== film.id)
      return status ? [...retained, { movieId: film.id, title: film.title, status, rating: null }] : retained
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

  const endpoint = query ? `/api/movies?${new URLSearchParams({ query, size: '12' })}` : '/api/movies/browse'
  return (
    <section className="hero">
      <h1>Start with a few films</h1>
      <p>Choose three to five films you’ve watched or want to watch. You can skip this step.</p>
      <form className="account-form" onSubmit={search}>
        <label>Film title<input name="query" type="search" required maxLength={120} disabled={pending} /></label>
        <button disabled={pending}>Search</button>
      </form>
      <section className="catalog-section" aria-label={query ? 'Search results' : 'Films to choose from'}>
        <h2>{query ? 'Search results' : 'Browse films'}</h2>
        <CatalogRequest<FilmPage> key={endpoint} endpoint={endpoint}>
          {data => data.items.length ? (
            <ul className="film-list">
              {data.items.map(film => {
                const choice = selected.find(item => item.movieId === film.id)
                return (
                  <li key={film.id}>
                    <div><h3>{film.title}</h3><p>{film.year ?? 'Year unknown'}</p></div>
                    <div className="onboarding-controls">
                      <label>Status
                        <select aria-label={`Status for ${film.title}`} value={choice?.status ?? ''} disabled={pending}
                          onChange={event => select(film, viewingStatus(event.currentTarget.value))}>
                          <option value="">Select status</option>
                          <option value="WATCHED">Watched</option>
                          <option value="WATCHLIST">Want to watch</option>
                        </select>
                      </label>
                      {choice?.status === 'WATCHED' && (
                        <label>Rating (optional)
                          <select aria-label={`Rating for ${film.title}`} value={choice.rating ?? ''} disabled={pending}
                            onChange={event => {
                              const rating = event.currentTarget.value
                              setSelected(previous => previous.map(item => item.movieId === film.id
                                ? { ...item, rating: rating ? Number(rating) : null } : item))
                            }}>
                            <option value="">No rating</option>
                            {ratings.map(rating => <option key={rating} value={rating}>{rating} / 5 stars</option>)}
                          </select>
                        </label>
                      )}
                    </div>
                  </li>
                )
              })}
            </ul>
          ) : <p className="notice" role="status">{query ? 'No films match your search.' : 'The catalog has no films yet.'}</p>}
        </CatalogRequest>
      </section>
      {selected.length > 0 && (
        <section className="catalog-section" aria-labelledby="onboarding-selections">
          <h2 id="onboarding-selections">Your selections ({selected.length})</h2>
          <ul className="film-list">
            {selected.map(item => (
              <li key={item.movieId}>
                <div><h3>{item.title}</h3><p>{statusLabels[item.status]}{item.rating !== null && ` · ${item.rating} / 5`}</p></div>
                <button type="button" className="text-button" disabled={pending} aria-label={`Remove ${item.title}`}
                  onClick={() => setSelected(previous => previous.filter(selection => selection.movieId !== item.movieId))}>
                  Remove
                </button>
              </li>
            ))}
          </ul>
        </section>
      )}
      <div className="account-links">
        <button type="button" disabled={pending || !selected.length} onClick={() => finish(selected)}>Save and continue</button>
        <button type="button" className="text-button" disabled={pending} onClick={() => finish([])}>Skip for now</button>
      </div>
      {error && <p className="notice" role="alert">{error}</p>}
    </section>
  )
}

function FilmPageView({ id }: { id: string }) {
  return (
    <CatalogRequest<FilmDetails> endpoint={`/api/movies/${id}`}>
      {({ movie, sources }) => (
        <>
          <header className="hero">
            <h1>{movie.title}</h1>
            {movie.originalTitle && movie.originalTitle !== movie.title && (
              <p className="original-title">{movie.originalTitle}</p>
            )}
          </header>
          <dl className="facts">
            <div><dt>Release year</dt><dd>{movie.year ?? 'Unknown'}</dd></div>
            <div><dt>Runtime</dt><dd>{movie.runtimeMinutes === null ? 'Unknown' : `${movie.runtimeMinutes} min`}</dd></div>
            <div><dt>{movie.directors.length > 1 ? 'Directors' : 'Director'}</dt><dd><DirectorLinks directors={movie.directors} /></dd></div>
          </dl>
          <Sources sources={sources} />
          <FilmViewingRecord movieId={id} />
          <FilmJournal key={id} movieId={id} />
        </>
      )}
    </CatalogRequest>
  )
}

function DirectorPageView({ id, params }: { id: string; params: URLSearchParams }) {
  const page = params.get('page') ?? '0'
  const status = viewingStatus(params.get('status'))
  const memberQuery = new URLSearchParams({ page })
  if (status) memberQuery.set('status', status)
  const member = usePrivateRecord<MemberDirectorDetails>(`/api/me/directors/${id}/movies?${memberQuery}`)
  if (member.status === 'loading') return <p className="notice" role="status">Loading catalog…</p>
  if (member.status === 'ready' && member.data) {
    return <DirectorContent data={member.data} params={params} statuses={member.data.viewingStatuses}
      controls={<ViewingStatusFilters path={`/directors/${id}`} status={status} />} filtered={status !== null} />
  }

  const publicParams = new URLSearchParams({ page })
  return (
    <CatalogRequest<DirectorDetails> endpoint={`/api/directors/${id}/movies?${publicParams}`}>
      {data => <DirectorContent data={data} params={publicParams} controls={member.status === 'error' &&
        <p role="status">Your viewing status could not be loaded.</p>} />}
    </CatalogRequest>
  )
}

function DirectorContent({ data, params, statuses, controls, filtered = false }: {
  data: DirectorDetails; params: URLSearchParams; statuses?: FilmStatuses; controls?: ReactNode; filtered?: boolean
}) {
  const { director, sources, collectedFilms } = data
  const empty = collectedFilms.page > 0 ? 'No films on this page.'
    : filtered ? 'None of your saved films match this filter.' : 'AfterFrame has no collected films for this director.'
  return (
    <>
      <header className="hero artwork-hero">
        <h1>{director.name}</h1>
        <DirectorPortrait qid={director.wikidataQid} name={director.name} />
      </header>
      <section className="catalog-section" aria-label="Films collected by AfterFrame">
        <h2>Films collected by AfterFrame</h2>
        {controls}
        {collectedFilms.items.length ? <FilmList films={collectedFilms.items} statuses={statuses} />
          : <p className="notice" role="status">{empty}</p>}
        <Pagination data={collectedFilms} params={params} />
      </section>
      <Sources sources={sources} />
    </>
  )
}

export function App() {
  const { pathname, search } = window.location
  const params = new URLSearchParams(search)
  const detail = /^\/(movies|directors)\/([1-9]\d*)\/?$/.exec(pathname)
  let page: ReactNode
  if (pathname === '/') page = <SearchPage params={params} />
  else if (pathname === '/sign-in') page = <SignIn accountCreated={params.get('registered') === '1'} />
  else if (pathname === '/register') page = <Register />
  else if (pathname === '/onboarding') page = <OnboardingPage />
  else if (pathname === '/reset-password') page = <PasswordReset />
  else if (pathname === '/account') page = <AccountProfile />
  else if (pathname === '/admin/invitations') page = <AdminInvitations beforeId={params.get('beforeId')} />
  else if (pathname === '/recommendations') page = <RecommendationsPage params={params} />
  else if (pathname === '/my-films') page = <MyFilms params={params} />
  else if (detail?.[1] === 'movies') page = <FilmPageView id={detail[2]} />
  else if (detail?.[1] === 'directors') page = <DirectorPageView id={detail[2]} params={params} />
  else page = <section className="hero"><h1>Page not found</h1><a href="/">Return to the film catalog</a></section>

  return (
    <div className="site">
      <header className="site-header">
        <a href="/" className="wordmark">AfterFrame<span aria-hidden="true">.</span></a>
        <AccountNav showCatalog={pathname !== '/'} />
      </header>
      <main>{page}</main>
    </div>
  )
}
