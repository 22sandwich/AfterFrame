import { useState } from 'react'
import type { FormEvent } from 'react'
import { field, useIdentityAction, writeWithCsrf } from './identity'
import { usePrivateRecord } from './ViewingRecords'
import { FilmPageSummary } from './FilmPagination'
import { mediaTypeLabelKey } from './SeriesPages'
import { useI18n } from './i18n'

type RelationshipStatus = 'NONE' | 'FRIENDS' | 'INCOMING_PENDING' | 'OUTGOING_PENDING' | 'SELF'

type FriendCard = {
  id: number
  displayName: string
  hasAvatar: boolean
  relationshipStatus: RelationshipStatus
  since: string | null
}

type FriendsOverview = {
  friends: FriendCard[]
  incomingRequests: FriendCard[]
  outgoingRequests: FriendCard[]
  ratingsShareVisible: boolean
}

type RatedFilmCard = {
  movieId: number
  title: string
  year: number | null
  posterUrl: string | null
  rating: number
  mediaType?: string
}

type FriendMovieRating = {
  userId: number
  displayName: string
  hasAvatar: boolean
  rating: number
}

type DirectorEntry = {
  directorId: number
  name: string
  portraitUrl: string | null
  averageRating: number
  ratedFilmCount: number
  qualified: boolean
}

type MemberPublicProfile = {
  id: number
  displayName: string
  hasAvatar: boolean
  relationshipStatus: RelationshipStatus
  isSelf: boolean
  directorRankingVisible: boolean
  qualifiedThreshold: number
  directorAffinity: DirectorEntry[] | null
  ratingsVisible: boolean
  ratedFilms: RatedFilmCard[] | null
}

function MemberAvatarBadge({ id, displayName, hasAvatar }: { id: number; displayName: string; hasAvatar: boolean }) {
  const [failed, setFailed] = useState(false)
  if (hasAvatar && !failed) {
    return (
      <img
        className="affinity-portrait"
        src={`/api/members/${id}/avatar`}
        alt=""
        loading="lazy"
        decoding="async"
        onError={() => setFailed(true)}
      />
    )
  }
  const initials = displayName.trim().split(/\s+/).slice(0, 2).map(part => Array.from(part)[0]).join('')
  return <span className="affinity-initials" aria-hidden="true">{initials}</span>
}

export function FriendsPage() {
  const { t } = useI18n()
  const [refreshKey, setRefreshKey] = useState(0)
  const state = usePrivateRecord<FriendsOverview>(`/api/me/friends?_r=${refreshKey}`)
  const [searchResults, setSearchResults] = useState<FriendCard[] | null>(null)
  const [lastQuery, setLastQuery] = useState('')
  const [shareOverride, setShareOverride] = useState<boolean | null>(null)
  const [sharingSaved, setSharingSaved] = useState('')
  const { pending, error, run } = useIdentityAction()

  const data = state.status === 'ready' ? state.data : null
  const ratingsShareVisible = shareOverride ?? data?.ratingsShareVisible ?? false

  function toggleRatingsShare(visible: boolean) {
    setSharingSaved('')
    void run(async () => {
      const response = await writeWithCsrf('/api/me/friends/sharing', 'PUT', { ratingsShareVisible: visible })
      const updated: { ratingsShareVisible: boolean } = await response.json()
      setShareOverride(updated.ratingsShareVisible)
      setSharingSaved(t('friends.sharingSaved'))
    })
  }

  function reloadAll() {
    setRefreshKey(v => v + 1)
    if (lastQuery.length >= 2) {
      void runSearch(lastQuery)
    }
  }

  async function runSearch(query: string) {
    const response = await fetch(`/api/me/friends/search?${new URLSearchParams({ query })}`, { cache: 'no-store' })
    if (response.ok) {
      setSearchResults(await response.json())
    }
  }

  function handleSearch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const q = field(new FormData(event.currentTarget), 'query').trim()
    if (q.length < 2) return
    setLastQuery(q)
    void run(async () => {
      await runSearch(q)
    })
  }

  function sendRequest(targetUserId: number) {
    void run(async () => {
      await writeWithCsrf('/api/me/friends/requests', 'POST', { targetUserId })
      reloadAll()
    })
  }

  function acceptRequest(otherUserId: number) {
    void run(async () => {
      await writeWithCsrf(`/api/me/friends/requests/${otherUserId}/accept`, 'POST')
      reloadAll()
    })
  }

  function declineRequest(otherUserId: number) {
    void run(async () => {
      await writeWithCsrf(`/api/me/friends/requests/${otherUserId}/decline`, 'POST')
      reloadAll()
    })
  }

  function cancelRequest(otherUserId: number) {
    void run(async () => {
      await writeWithCsrf(`/api/me/friends/requests/${otherUserId}`, 'DELETE')
      reloadAll()
    })
  }

  function removeFriend(otherUserId: number) {
    void run(async () => {
      await writeWithCsrf(`/api/me/friends/${otherUserId}`, 'DELETE')
      reloadAll()
    })
  }

  return (
    <section className="hero">
      <h1>{t('friends.title')}</h1>
      <p className="catalog-page-summary">{t('friends.subtitle')}</p>
      {state.status === 'guest' && <p className="notice"><a href="/sign-in">{t('nav.signIn')}</a>{t('friends.signInPrompt')}</p>}
      {state.status === 'loading' && !data && <p className="notice" role="status">{t('friends.loading')}</p>}
      {state.status === 'error' && <p className="notice" role="alert">{t('friends.loadError')}</p>}
      {error && <p className="notice" role="alert">{error}</p>}

      {data && (
        <>
          <section className="catalog-section" aria-labelledby="friend-search-heading">
            <h2 id="friend-search-heading">{t('friends.searchHeading')}</h2>
            <form className="search-form" onSubmit={handleSearch}>
              <label>
                <span>{t('friends.searchLabel')}</span>
                <input
                  name="query"
                  type="search"
                  minLength={2}
                  maxLength={40}
                  required
                  disabled={pending}
                  placeholder={t('friends.searchPlaceholder')}
                />
              </label>
              <button disabled={pending}>{t('common.search')}</button>
            </form>
            {searchResults !== null && (
              searchResults.length === 0 ? (
                <p className="notice" role="status">{t('friends.searchEmpty')}</p>
              ) : (
                <ul className="friend-list">
                  {searchResults.map(person => (
                    <li key={person.id} className="friend-row">
                      <a href={`/members/${person.id}`} className="friend-identity">
                        <MemberAvatarBadge id={person.id} displayName={person.displayName} hasAvatar={person.hasAvatar} />
                        <span>{person.displayName}</span>
                      </a>
                      <div className="friend-actions">
                        {person.relationshipStatus === 'NONE' && (
                          <button type="button" disabled={pending} onClick={() => sendRequest(person.id)}>
                            {t('friends.add')}
                          </button>
                        )}
                        {person.relationshipStatus === 'FRIENDS' && (
                          <span className="film-status">{t('friends.statusFriends')}</span>
                        )}
                        {person.relationshipStatus === 'OUTGOING_PENDING' && (
                          <button type="button" className="text-button" disabled={pending} onClick={() => cancelRequest(person.id)}>
                            {t('friends.cancel')}
                          </button>
                        )}
                        {person.relationshipStatus === 'INCOMING_PENDING' && (
                          <button type="button" disabled={pending} onClick={() => acceptRequest(person.id)}>
                            {t('friends.accept')}
                          </button>
                        )}
                      </div>
                    </li>
                  ))}
                </ul>
              )
            )}
          </section>

          {data.incomingRequests.length > 0 && (
            <section className="catalog-section" aria-labelledby="incoming-friends-heading">
              <h2 id="incoming-friends-heading">{t('friends.incomingHeading', { count: data.incomingRequests.length })}</h2>
              <ul className="friend-list">
                {data.incomingRequests.map(person => (
                  <li key={person.id} className="friend-row">
                    <a href={`/members/${person.id}`} className="friend-identity">
                      <MemberAvatarBadge id={person.id} displayName={person.displayName} hasAvatar={person.hasAvatar} />
                      <span>{person.displayName}</span>
                    </a>
                    <div className="friend-actions">
                      <button type="button" disabled={pending} onClick={() => acceptRequest(person.id)}>
                        {t('friends.accept')}
                      </button>
                      <button type="button" className="text-button" disabled={pending} onClick={() => declineRequest(person.id)}>
                        {t('friends.decline')}
                      </button>
                    </div>
                  </li>
                ))}
              </ul>
            </section>
          )}

          {data.outgoingRequests.length > 0 && (
            <section className="catalog-section" aria-labelledby="outgoing-friends-heading">
              <h2 id="outgoing-friends-heading">{t('friends.outgoingHeading', { count: data.outgoingRequests.length })}</h2>
              <ul className="friend-list">
                {data.outgoingRequests.map(person => (
                  <li key={person.id} className="friend-row">
                    <a href={`/members/${person.id}`} className="friend-identity">
                      <MemberAvatarBadge id={person.id} displayName={person.displayName} hasAvatar={person.hasAvatar} />
                      <span>{person.displayName}</span>
                    </a>
                    <div className="friend-actions">
                      <span className="film-status">{t('friends.statusPending')}</span>
                      <button type="button" className="text-button" disabled={pending} onClick={() => cancelRequest(person.id)}>
                        {t('friends.cancel')}
                      </button>
                    </div>
                  </li>
                ))}
              </ul>
            </section>
          )}

          <section className="catalog-section" aria-labelledby="friends-list-heading">
            <h2 id="friends-list-heading">{t('friends.listHeading', { count: data.friends.length })}</h2>
            {data.friends.length === 0 ? (
              <p className="notice" role="status">{t('friends.listEmpty')}</p>
            ) : (
              <ul className="friend-list">
                {data.friends.map(person => (
                  <li key={person.id} className="friend-row">
                    <a href={`/members/${person.id}`} className="friend-identity">
                      <MemberAvatarBadge id={person.id} displayName={person.displayName} hasAvatar={person.hasAvatar} />
                      <span>{person.displayName}</span>
                    </a>
                    <div className="friend-actions">
                      <a href={`/match/${person.id}`}>{t('match.navLink')}</a>
                      <a href={`/compatibility/${person.id}`}>{t('compat.navLink')}</a>
                      <a href={`/members/${person.id}`}>{t('friends.viewProfile')}</a>
                      <button type="button" className="text-button" disabled={pending} onClick={() => removeFriend(person.id)}>
                        {t('friends.remove')}
                      </button>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </section>

          <MemberInvitationsSection />

          <section className="catalog-section" aria-labelledby="friends-sharing-heading">
            <h2 id="friends-sharing-heading">{t('friends.sharingHeading')}</h2>
            <div className="affinity-prefs">
              <label className="affinity-toggle">
                <input
                  type="checkbox"
                  checked={ratingsShareVisible}
                  disabled={pending}
                  onChange={event => toggleRatingsShare(event.currentTarget.checked)}
                />
                <span>
                  <strong>{t('friends.shareRatingsLabel')}</strong>
                  <small>{t('friends.shareRatingsHint')}</small>
                </span>
              </label>
              {sharingSaved && <p role="status">{sharingSaved}</p>}
            </div>
          </section>
        </>
      )}
    </section>
  )
}

type MemberInvitationItem = {
  id: number
  createdAt: string
  expiresAt: string
  status: 'ACTIVE' | 'REDEEMED' | 'REVOKED' | 'EXPIRED'
}

type MemberInvitationOverview = {
  canIssue: boolean
  invitationLimit: number
  usedQuota: number
  items: MemberInvitationItem[]
}

type IssuedCode = { id: number; code: string; expiresAt: string }

function MemberInvitationsSection() {
  const { t } = useI18n()
  const [refreshKey, setRefreshKey] = useState(0)
  const [issued, setIssued] = useState<IssuedCode | null>(null)
  const [copied, setCopied] = useState(false)
  const state = usePrivateRecord<MemberInvitationOverview>(`/api/me/invitations?_r=${refreshKey}`)
  const { pending, error, run } = useIdentityAction()

  if (state.status !== 'ready' || !state.data) return null
  const { canIssue, invitationLimit, usedQuota, items } = state.data
  if (!canIssue && items.length === 0) return null

  const atLimit = invitationLimit > 0 && usedQuota >= invitationLimit
  const statusLabels: Record<MemberInvitationItem['status'], string> = {
    ACTIVE: t('friends.inviteStatusActive'),
    REDEEMED: t('friends.inviteStatusRedeemed'),
    REVOKED: t('friends.inviteStatusRevoked'),
    EXPIRED: t('friends.inviteStatusExpired'),
  }

  function generateCode() {
    setCopied(false)
    void run(async () => {
      const response = await writeWithCsrf('/api/me/invitations', 'POST')
      setIssued(await response.json())
      setRefreshKey(v => v + 1)
    })
  }

  function revokeCode(id: number) {
    void run(async () => {
      await writeWithCsrf(`/api/me/invitations/${id}/revoke`, 'POST')
      if (issued?.id === id) setIssued(null)
      setRefreshKey(v => v + 1)
    })
  }

  function copyCode() {
    if (!issued) return
    void navigator.clipboard?.writeText(issued.code).then(() => setCopied(true)).catch(() => {})
  }

  return (
    <section className="catalog-section" aria-labelledby="member-invitations-heading">
      <h2 id="member-invitations-heading">{t('friends.inviteHeading')}</h2>
      <p className="catalog-page-summary">
        {canIssue
          ? (invitationLimit === 0
              ? t('friends.inviteUnlimitedHint')
              : t('friends.inviteQuotaHint', { used: usedQuota, limit: invitationLimit }))
          : t('friends.inviteRevokedHint')}
      </p>
      {canIssue && (
        <div className="account-links">
          <button type="button" disabled={pending || atLimit} onClick={generateCode}>
            {pending ? t('common.pleaseWait') : t('friends.inviteGenerate')}
          </button>
          {atLimit && <span className="notice">{t('friends.inviteLimitReached')}</span>}
        </div>
      )}
      {error && <p className="notice" role="alert">{error}</p>}
      {issued && (
        <div className="account-form" aria-label={t('friends.inviteNewCodeLabel')}>
          <p role="status">{t('friends.inviteCopyOnce')}</p>
          <label>
            {t('auth.invitationCode')}
            <input readOnly value={issued.code} onFocus={event => event.currentTarget.select()} />
          </label>
          <div className="account-links">
            <button type="button" onClick={copyCode}>
              {copied ? t('friends.inviteCopied') : t('friends.inviteCopyButton')}
            </button>
            <button type="button" className="text-button" onClick={() => setIssued(null)}>
              {t('friends.inviteHideCode')}
            </button>
          </div>
        </div>
      )}
      {items.length > 0 && (
        <ul className="friend-list">
          {items.map(item => (
            <li key={item.id} className="friend-row">
              <div>
                <strong>{t('friends.inviteItemTitle', { id: item.id })}</strong>
                <p className="catalog-page-summary">
                  {t('friends.inviteExpires', { date: new Date(item.expiresAt).toLocaleDateString() })}
                </p>
              </div>
              <div className="friend-actions">
                <span>{statusLabels[item.status]}</span>
                {item.status === 'ACTIVE' && (
                  <button type="button" className="text-button" disabled={pending} onClick={() => revokeCode(item.id)}>
                    {t('friends.inviteRevoke')}
                  </button>
                )}
              </div>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

type MemberMediaFilter = 'ALL' | 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'

function ClientPagination({
  page, totalPages, label, sectionId, onChange,
}: {
  page: number
  totalPages: number
  label: string
  sectionId: string
  onChange: (nextPage: number) => void
}) {
  const { t } = useI18n()
  const current = page + 1
  if (totalPages <= 1) return null

  const focus = Math.min(current, totalPages)
  const start = Math.max(1, Math.min(focus - 1, totalPages - 3))
  const end = Math.min(totalPages, Math.max(focus + 1, 4))
  const pages = [...new Set([1, ...Array.from({ length: end - start + 1 }, (_, i) => start + i), totalPages])]

  function go(nextOneBased: number) {
    onChange(nextOneBased - 1)
    document.getElementById(sectionId)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }

  return (
    <nav className="catalog-pagination" aria-label={label}>
      <div className="catalog-page-links">
        {current > 1 && (
          <button type="button" className="text-button" onClick={() => go(current - 1)}>
            {t('common.previous')}
          </button>
        )}
        {pages.map((p, index) => (
          <span key={p} className={p === 1 || p === totalPages || p === current ? undefined : 'nearby-page'}>
            {index > 0 && p - pages[index - 1] > 1 && <span className="page-gap" aria-hidden="true">…</span>}
            <button
              type="button"
              className="text-button"
              aria-label={t('common.pageAria', { page: p })}
              aria-current={p === current ? 'page' : undefined}
              onClick={() => go(p)}
            >
              {p}
            </button>
          </span>
        ))}
        {current < totalPages && (
          <button type="button" className="text-button" onClick={() => go(current + 1)}>
            {t('common.next')}
          </button>
        )}
      </div>
    </nav>
  )
}

export function MemberProfilePage({ id }: { id: string }) {
  const { t } = useI18n()
  const [refreshKey, setRefreshKey] = useState(0)
  const [ratedMediaType, setRatedMediaType] = useState<MemberMediaFilter>('ALL')
  const [ratedPage, setRatedPage] = useState(0)
  const [directorPage, setDirectorPage] = useState(0)
  const state = usePrivateRecord<MemberPublicProfile>(`/api/members/${id}?_r=${refreshKey}`)
  const { pending, error, run } = useIdentityAction()
  const profile = state.status === 'ready' ? state.data : null

  const RATED_PAGE_SIZE = 18
  const DIRECTOR_PAGE_SIZE = 12

  const allRated = profile?.ratedFilms ?? []
  const mediaTabs: readonly { value: MemberMediaFilter; label: string; count: number }[] = [
    { value: 'ALL', label: t('common.all'), count: allRated.length },
    { value: 'MOVIE', label: t('media.moviesPlural'), count: allRated.filter(f => (f.mediaType ?? 'MOVIE') === 'MOVIE').length },
    { value: 'TV_SERIES', label: t('media.tvSeries'), count: allRated.filter(f => f.mediaType === 'TV_SERIES').length },
    { value: 'ANIME', label: t('media.anime'), count: allRated.filter(f => f.mediaType === 'ANIME').length },
    { value: 'DOCUMENTARY', label: t('media.documentary'), count: allRated.filter(f => f.mediaType === 'DOCUMENTARY').length },
  ]
  const filteredRated = ratedMediaType === 'ALL'
    ? allRated
    : allRated.filter(f => (f.mediaType ?? 'MOVIE') === ratedMediaType)
  const ratedTotalPages = Math.max(1, Math.ceil(filteredRated.length / RATED_PAGE_SIZE))
  const safeRatedPage = Math.min(ratedPage, ratedTotalPages - 1)
  const pagedRated = filteredRated.slice(safeRatedPage * RATED_PAGE_SIZE, (safeRatedPage + 1) * RATED_PAGE_SIZE)
  const ratedPageTotals = {
    items: pagedRated,
    page: safeRatedPage,
    hasMore: safeRatedPage + 1 < ratedTotalPages,
    totalItems: filteredRated.length,
    totalPages: filteredRated.length ? ratedTotalPages : 0,
  }

  const allDirectors = profile?.directorAffinity ?? []
  const directorTotalPages = Math.max(1, Math.ceil(allDirectors.length / DIRECTOR_PAGE_SIZE))
  const safeDirectorPage = Math.min(directorPage, directorTotalPages - 1)
  const directorStart = safeDirectorPage * DIRECTOR_PAGE_SIZE
  const pagedDirectors = allDirectors.slice(directorStart, directorStart + DIRECTOR_PAGE_SIZE)
  const directorPageTotals = {
    items: pagedDirectors,
    page: safeDirectorPage,
    hasMore: safeDirectorPage + 1 < directorTotalPages,
    totalItems: allDirectors.length,
    totalPages: allDirectors.length ? directorTotalPages : 0,
  }

  function act(fn: () => Promise<unknown>) {
    void run(async () => {
      await fn()
      setRefreshKey(v => v + 1)
    })
  }

  return (
    <section className="hero">
      <p><a href="/friends">{t('member.backToFriends')}</a></p>
      {state.status === 'guest' && <p className="notice"><a href="/sign-in">{t('nav.signIn')}</a>{t('member.signInPrompt')}</p>}
      {state.status === 'loading' && !profile && <p className="notice" role="status">{t('member.loading')}</p>}
      {state.status === 'error' && <p className="notice" role="alert">{t('member.loadError')}</p>}
      {error && <p className="notice" role="alert">{error}</p>}

      {profile && (
        <>
          <div className="member-profile-header">
            <MemberAvatarBadge id={profile.id} displayName={profile.displayName} hasAvatar={profile.hasAvatar} />
            <div>
              <h1>{profile.displayName}</h1>
              {profile.isSelf && (
                <p className="catalog-page-summary">
                  {t('member.thisIsYou')}{' '}
                  <a href="/my-directors">{t('member.manageSettings')}</a>
                </p>
              )}
              {!profile.isSelf && (
                <div className="friend-actions">
                  {profile.relationshipStatus === 'NONE' && (
                    <button type="button" disabled={pending} onClick={() => act(() =>
                      writeWithCsrf('/api/me/friends/requests', 'POST', { targetUserId: profile.id }))}>
                      {t('friends.add')}
                    </button>
                  )}
                  {profile.relationshipStatus === 'INCOMING_PENDING' && (
                    <>
                      <button type="button" disabled={pending} onClick={() => act(() =>
                        writeWithCsrf(`/api/me/friends/requests/${profile.id}/accept`, 'POST'))}>
                        {t('friends.accept')}
                      </button>
                      <button type="button" className="text-button" disabled={pending} onClick={() => act(() =>
                        writeWithCsrf(`/api/me/friends/requests/${profile.id}/decline`, 'POST'))}>
                        {t('friends.decline')}
                      </button>
                    </>
                  )}
                  {profile.relationshipStatus === 'OUTGOING_PENDING' && (
                    <button type="button" className="text-button" disabled={pending} onClick={() => act(() =>
                      writeWithCsrf(`/api/me/friends/requests/${profile.id}`, 'DELETE'))}>
                      {t('friends.cancel')}
                    </button>
                  )}
                  {profile.relationshipStatus === 'FRIENDS' && (
                    <>
                      <span className="film-status">{t('friends.statusFriends')}</span>
                      <a href={`/match/${profile.id}`}>{t('match.navLink')}</a>
                      <button type="button" className="text-button" disabled={pending} onClick={() => act(() =>
                        writeWithCsrf(`/api/me/friends/${profile.id}`, 'DELETE'))}>
                        {t('friends.remove')}
                      </button>
                    </>
                  )}
                </div>
              )}
            </div>
          </div>

          <section id="member-rated-films-section" className="catalog-section" aria-labelledby="member-rated-films-heading">
            <h2 id="member-rated-films-heading">{t('member.ratedFilmsHeading')}</h2>
            {profile.ratingsVisible && profile.ratedFilms ? (
              allRated.length === 0 ? (
                <p className="notice" role="status">{t('member.ratedFilmsEmpty')}</p>
              ) : (
                <>
                  <nav className="collection-chip-row my-films-media-tabs" aria-label={t('series.mediaFilterAria')}>
                    {mediaTabs.map(tab => (
                      <button
                        key={tab.value}
                        type="button"
                        className={`collection-chip ${ratedMediaType === tab.value ? 'active' : ''}`}
                        aria-pressed={ratedMediaType === tab.value}
                        onClick={() => { setRatedMediaType(tab.value); setRatedPage(0) }}
                      >
                        {tab.label}{tab.count > 0 ? ` (${tab.count})` : ''}
                      </button>
                    ))}
                  </nav>
                  <FilmPageSummary data={ratedPageTotals} mediaType={ratedMediaType} />
                  {filteredRated.length === 0 ? (
                    <p className="notice" role="status">{t('member.ratedFilmsEmpty')}</p>
                  ) : (
                    <>
                      <ul className="catalog-grid">
                        {pagedRated.map(film => {
                          const badgeLabel = t(mediaTypeLabelKey(film.mediaType ?? 'MOVIE'))
                          return (
                            <li key={film.movieId} className={film.posterUrl ? 'recommendation-card has-poster' : 'recommendation-card'}>
                              {film.posterUrl && (
                                <a className="film-poster-cover" href={`/movies/${film.movieId}`} tabIndex={-1} aria-hidden="true">
                                  <img src={film.posterUrl} alt="" loading="lazy" decoding="async" />
                                  <span className="poster-type-badge">{badgeLabel}</span>
                                </a>
                              )}
                              <div className="recommendation-body">
                                <h3>
                                  <a href={`/movies/${film.movieId}`}>{film.title}</a>
                                  {!film.posterUrl && <> <span className="media-type-badge">{badgeLabel}</span></>}
                                </h3>
                                <div className="recommendation-details">
                                  <p>
                                    {film.year ?? t('common.yearUnknown')} ·{' '}
                                    <span className="imdb-rating">{film.rating.toFixed(1)} / 5 ★</span>
                                  </p>
                                </div>
                              </div>
                            </li>
                          )
                        })}
                      </ul>
                      <ClientPagination
                        page={safeRatedPage}
                        totalPages={ratedTotalPages}
                        label={t('member.ratedPagesAria')}
                        sectionId="member-rated-films-section"
                        onChange={setRatedPage}
                      />
                    </>
                  )}
                </>
              )
            ) : (
              <p className="notice" role="status">
                {profile.relationshipStatus === 'FRIENDS'
                  ? t('member.privateRatingsFriend')
                  : t('member.privateAffinityNonFriend')}
              </p>
            )}
          </section>

          <section id="member-shared-affinity-section" className="catalog-section" aria-labelledby="member-shared-affinity-heading">
            <h2 id="member-shared-affinity-heading">{t('member.sharedAffinityHeading')}</h2>
            {profile.directorRankingVisible && profile.directorAffinity ? (
              allDirectors.length === 0 ? (
                <p className="notice" role="status">{t('member.sharedAffinityEmpty')}</p>
              ) : (
                <>
                  <FilmPageSummary
                    data={directorPageTotals}
                    singular={t('member.directorSingular')}
                    plural={t('member.directorPlural')}
                  />
                  <ol className="affinity-grid">
                    {pagedDirectors.map((item, idx) => {
                      const globalIndex = directorStart + idx
                      return (
                        <li key={item.directorId} className="affinity-card">
                          <a href={`/directors/${item.directorId}`} className="affinity-card-link">
                            {item.portraitUrl ? (
                              <img className="affinity-portrait" src={item.portraitUrl} alt={t('director.portraitAlt', { name: item.name })} loading="lazy" decoding="async" />
                            ) : (
                              <span className="affinity-initials" aria-hidden="true">
                                {item.name.trim().split(/\s+/).slice(0, 2).map(p => Array.from(p)[0]).join('')}
                              </span>
                            )}
                            <div className="affinity-meta">
                              <div className="affinity-name-row">
                                {item.qualified && <span className="affinity-rank">#{globalIndex + 1}</span>}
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
                      )
                    })}
                  </ol>
                  <ClientPagination
                    page={safeDirectorPage}
                    totalPages={directorTotalPages}
                    label={t('member.directorPagesAria')}
                    sectionId="member-shared-affinity-section"
                    onChange={setDirectorPage}
                  />
                </>
              )
            ) : (
              <p className="notice" role="status">
                {profile.relationshipStatus === 'FRIENDS'
                  ? t('member.privateAffinityFriend')
                  : t('member.privateAffinityNonFriend')}
              </p>
            )}
          </section>
        </>
      )}
    </section>
  )
}

export function FriendMovieRatings({ movieId }: { movieId: string }) {
  const { t } = useI18n()
  const state = usePrivateRecord<FriendMovieRating[]>(`/api/me/movies/${movieId}/friend-ratings`)
  if (state.status !== 'ready' || !state.data || state.data.length === 0) return null

  return (
    <section className="catalog-section" aria-labelledby="friend-movie-ratings-heading">
      <h2 id="friend-movie-ratings-heading">{t('film.friendRatingsHeading')}</h2>
      <ul className="friend-ratings-strip">
        {state.data.map(entry => (
          <li key={entry.userId}>
            <a href={`/members/${entry.userId}`} className="friend-rating-pill">
              <MemberAvatarBadge id={entry.userId} displayName={entry.displayName} hasAvatar={entry.hasAvatar} />
              <span className="friend-rating-name">{entry.displayName}</span>
              <span className="imdb-rating">{entry.rating.toFixed(1)} / 5 ★</span>
            </a>
          </li>
        ))}
      </ul>
    </section>
  )
}
