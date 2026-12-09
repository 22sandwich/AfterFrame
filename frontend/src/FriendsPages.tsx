import { useState } from 'react'
import type { FormEvent } from 'react'
import { field, useIdentityAction, writeWithCsrf } from './identity'
import { usePrivateRecord } from './ViewingRecords'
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
  const { pending, error, run } = useIdentityAction()

  const data = state.status === 'ready' ? state.data : null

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
        </>
      )}
    </section>
  )
}

export function MemberProfilePage({ id }: { id: string }) {
  const { t } = useI18n()
  const [refreshKey, setRefreshKey] = useState(0)
  const state = usePrivateRecord<MemberPublicProfile>(`/api/members/${id}?_r=${refreshKey}`)
  const { pending, error, run } = useIdentityAction()
  const profile = state.status === 'ready' ? state.data : null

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

          <section className="catalog-section" aria-labelledby="member-shared-affinity-heading">
            <h2 id="member-shared-affinity-heading">{t('member.sharedAffinityHeading')}</h2>
            {profile.directorRankingVisible && profile.directorAffinity ? (
              profile.directorAffinity.length === 0 ? (
                <p className="notice" role="status">{t('member.sharedAffinityEmpty')}</p>
              ) : (
                <ol className="affinity-grid">
                  {profile.directorAffinity.map((item, index) => (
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
                            {item.qualified && <span className="affinity-rank">#{index + 1}</span>}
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
