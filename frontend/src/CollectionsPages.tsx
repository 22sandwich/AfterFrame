import { useState } from 'react'
import type { DragEvent, FormEvent } from 'react'
import { field, useIdentityAction, writeWithCsrf } from './identity'
import { usePrivateRecord } from './ViewingRecords'
import { FilmPageSummary, NumberedPagination } from './FilmPagination'
import type { PageTotals } from './FilmPagination'
import { useI18n } from './i18n'
import { mediaTypeLabelKey } from './SeriesPages'

type CollectionMediaTab = 'ALL' | 'MOVIE' | 'TV_SERIES' | 'ANIME' | 'DOCUMENTARY'
const COLLECTION_PAGE_SIZE = 18

function readStoredCollectionView(): 'grid' | 'list' {
  try {
    return window.localStorage.getItem('afterframe.collectionView') === 'list' ? 'list' : 'grid'
  } catch {
    return 'grid'
  }
}

function CollectionPosterCard({
  film, rank, totalCount, canEdit, pending, isDragging, isDragOver,
  onDragStart, onDragOver, onDragLeave, onDrop, onDragEnd, onMove, onRemove,
}: {
  film: CollectionFilm
  rank: number
  totalCount: number
  canEdit: boolean
  pending: boolean
  isDragging: boolean
  isDragOver: boolean
  onDragStart: () => void
  onDragOver: (event: DragEvent) => void
  onDragLeave: () => void
  onDrop: (event: DragEvent) => void
  onDragEnd: () => void
  onMove: (delta: number) => void
  onRemove: () => void
}) {
  const { t } = useI18n()
  const [posterFailed, setPosterFailed] = useState(false)
  const showPoster = Boolean(film.posterUrl) && !posterFailed
  const typeLabel = t(mediaTypeLabelKey(film.mediaType ?? 'MOVIE'))
  const classes = [
    'recommendation-card',
    showPoster ? 'has-poster' : '',
    canEdit ? 'collection-card-draggable' : '',
    isDragging ? 'is-dragging' : '',
    isDragOver ? 'is-drag-over' : '',
  ].filter(Boolean).join(' ')
  return (
    <li
      className={classes}
      draggable={canEdit && !pending}
      onDragStart={canEdit ? onDragStart : undefined}
      onDragOver={canEdit ? onDragOver : undefined}
      onDragLeave={canEdit ? onDragLeave : undefined}
      onDrop={canEdit ? onDrop : undefined}
      onDragEnd={canEdit ? onDragEnd : undefined}
    >
      {showPoster && (
        <a className="film-poster-cover" href={`/movies/${film.movieId}`} tabIndex={-1} aria-hidden="true" draggable={false}>
          <img src={film.posterUrl!} alt="" loading="lazy" decoding="async" draggable={false} onError={() => setPosterFailed(true)} />
          <span className="poster-rank-badge">#{rank}</span>
          <span className="poster-type-badge">{typeLabel}</span>
        </a>
      )}
      <div className="recommendation-body">
        <h3>
          <a href={`/movies/${film.movieId}`} draggable={false}>{!showPoster ? `${rank}. ` : ''}{film.title}</a>
          {!showPoster && <> <span className="media-type-badge">{typeLabel}</span></>}
        </h3>
        <div className="recommendation-details">
          <p>
            {[
              film.year ?? t('common.yearUnknown'),
              film.mediaType && film.mediaType !== 'MOVIE'
                ? (film.totalSeasons != null && film.totalSeasons > 0
                  ? t(film.totalSeasons === 1 ? 'common.seasonSingular' : 'common.seasonPlural', { count: film.totalSeasons })
                  : null)
                : (film.runtimeMinutes ? t('common.minutes', { minutes: film.runtimeMinutes }) : null),
            ].filter(Boolean).join(' · ')}
            {film.imdbRating != null && <> · <span className="imdb-rating">IMDb {film.imdbRating.toFixed(1)}</span></>}
          </p>
          {canEdit && (
            <div className="collection-card-actions">
              <button type="button" className="text-button" disabled={pending || rank === 1}
                onClick={() => onMove(-1)} aria-label={t('collections.moveUp')}>←</button>
              <button type="button" className="text-button" disabled={pending || rank === totalCount}
                onClick={() => onMove(1)} aria-label={t('collections.moveDown')}>→</button>
              <button type="button" className="text-button" disabled={pending}
                onClick={onRemove}>{t('common.remove')}</button>
            </div>
          )}
        </div>
      </div>
    </li>
  )
}

function parseCollectionMediaTab(raw: string | null): CollectionMediaTab {
  if (raw === 'MOVIE' || raw === 'TV_SERIES' || raw === 'ANIME' || raw === 'DOCUMENTARY') return raw
  return 'ALL'
}

function parseCollectionPage(raw: string | null): number {
  if (!raw || !/^\d+$/.test(raw)) return 0
  const parsed = Number(raw)
  return Number.isSafeInteger(parsed) && parsed >= 0 ? parsed : 0
}

type CollectionSummary = {
  id: number
  title: string
  description: string | null
  visibility: 'PRIVATE' | 'FRIENDS'
  ownerId: number
  ownerName: string
  updatedAt: string
  itemCount: number
  movieCount?: number
  tvSeriesCount?: number
  animeCount?: number
  documentaryCount?: number
  myRole: 'OWNER' | 'EDITOR' | 'VIEWER'
}

function formatCollectionCounts(
  col: { itemCount: number; movieCount?: number; tvSeriesCount?: number; animeCount?: number; documentaryCount?: number },
  t: ReturnType<typeof useI18n>['t'],
): string {
  const total = t('collections.filmCount', { count: col.itemCount })
  if (col.itemCount === 0) return total
  const parts: string[] = []
  if ((col.movieCount ?? 0) > 0) parts.push(`${t('media.moviesPlural')} ${col.movieCount}`)
  if ((col.tvSeriesCount ?? 0) > 0) parts.push(`${t('media.tvSeries')} ${col.tvSeriesCount}`)
  if ((col.animeCount ?? 0) > 0) parts.push(`${t('media.anime')} ${col.animeCount}`)
  if ((col.documentaryCount ?? 0) > 0) parts.push(`${t('media.documentary')} ${col.documentaryCount}`)
  return parts.length > 0 ? `${total} (${parts.join(' · ')})` : total
}

type CollectionsOverview = {
  own: CollectionSummary[]
  sharedWithMe: CollectionSummary[]
  friendVisible: CollectionSummary[]
}

type CollectionFilm = {
  movieId: number
  title: string
  year: number | null
  runtimeMinutes: number | null
  posterUrl: string | null
  imdbRating: number | null
  position: number
  addedByName: string | null
  mediaType?: string
  totalSeasons?: number | null
}

type Collaborator = {
  userId: number
  displayName: string
  hasAvatar: boolean
  role: 'EDITOR' | 'VIEWER'
}

type CollectionDetail = {
  collection: CollectionSummary
  items: CollectionFilm[]
  collaborators: Collaborator[]
  canLeave: boolean
}

type FilmCollectionMembership = {
  id: number
  title: string
  myRole: 'OWNER' | 'EDITOR'
  containsFilm: boolean
}

type FriendsOverview = {
  friends: { id: number; displayName: string }[]
}

type SearchFilm = {
  id: number
  title: string
  year: number | null
  mediaType?: string
}

export function CollectionsPage() {
  const { t } = useI18n()
  const [refreshKey, setRefreshKey] = useState(0)
  const state = usePrivateRecord<CollectionsOverview>(`/api/me/collections?_r=${refreshKey}`)
  const { pending, error, run } = useIdentityAction()
  const data = state.status === 'ready' ? state.data : null

  function createCollection(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const formEl = event.currentTarget
    const form = new FormData(formEl)
    const title = field(form, 'title').trim()
    const description = field(form, 'description').trim()
    const visibility = field(form, 'visibility') || 'PRIVATE'
    if (!title) return
    void run(async () => {
      const response = await writeWithCsrf('/api/me/collections', 'POST', {
        title,
        description: description || null,
        visibility,
      })
      const created: CollectionSummary = await response.json()
      formEl.reset()
      window.location.assign(`/collections/${created.id}`)
    })
  }

  function visibilityLabel(v: 'PRIVATE' | 'FRIENDS') {
    return v === 'FRIENDS' ? t('collections.visibilityFriends') : t('collections.visibilityPrivate')
  }

  function roleLabel(role: 'OWNER' | 'EDITOR' | 'VIEWER') {
    if (role === 'OWNER') return t('collections.roleOwner')
    if (role === 'EDITOR') return t('collections.roleEditor')
    return t('collections.roleViewer')
  }

  function renderList(items: CollectionSummary[], showOwner: boolean) {
    return (
      <ul className="friend-list">
        {items.map(col => (
          <li key={col.id} className="friend-row">
            <div>
              <a href={`/collections/${col.id}`}><strong>{col.title}</strong></a>
              {col.description && <p className="catalog-page-summary">{col.description}</p>}
              <p className="catalog-page-summary">
                {formatCollectionCounts(col, t)}
                {' · '}{visibilityLabel(col.visibility)}
                {showOwner && ` · ${t('collections.byOwner', { name: col.ownerName })}`}
                {col.myRole !== 'OWNER' && ` · ${roleLabel(col.myRole)}`}
              </p>
            </div>
            <div className="friend-actions">
              <a href={`/collections/${col.id}`}>{t('collections.open')}</a>
            </div>
          </li>
        ))}
      </ul>
    )
  }

  return (
    <section className="hero">
      <h1>{t('collections.title')}</h1>
      <p className="catalog-page-summary">{t('collections.subtitle')}</p>
      {state.status === 'guest' && <p className="notice"><a href="/sign-in">{t('nav.signIn')}</a>{t('collections.signInPrompt')}</p>}
      {state.status === 'loading' && !data && <p className="notice" role="status">{t('collections.loading')}</p>}
      {state.status === 'error' && <p className="notice" role="alert">{t('collections.loadError')}</p>}

      {data && (
        <>
          <section className="catalog-section" aria-labelledby="create-collection-heading">
            <h2 id="create-collection-heading">{t('collections.createHeading')}</h2>
            <form className="account-form" onSubmit={createCollection}>
              <label>
                {t('collections.nameLabel')}
                <input name="title" maxLength={80} required disabled={pending} placeholder={t('collections.namePlaceholder')} />
              </label>
              <label>
                {t('collections.descLabel')}
                <textarea name="description" rows={2} maxLength={400} disabled={pending} placeholder={t('collections.descPlaceholder')} />
              </label>
              <label>
                {t('collections.visibilityLabel')}
                <select name="visibility" defaultValue="PRIVATE" disabled={pending}>
                  <option value="PRIVATE">{t('collections.visibilityPrivate')}</option>
                  <option value="FRIENDS">{t('collections.visibilityFriends')}</option>
                </select>
              </label>
              <button disabled={pending}>{pending ? t('common.pleaseWait') : t('collections.createButton')}</button>
              {error && <p role="alert">{error}</p>}
            </form>
          </section>

          <section className="catalog-section" aria-labelledby="my-collections-heading">
            <h2 id="my-collections-heading">{t('collections.ownHeading', { count: data.own.length })}</h2>
            {data.own.length === 0
              ? <p className="notice">{t('collections.ownEmpty')}</p>
              : renderList(data.own, false)}
          </section>

          {data.sharedWithMe.length > 0 && (
            <section className="catalog-section" aria-labelledby="shared-collections-heading">
              <h2 id="shared-collections-heading">{t('collections.sharedHeading', { count: data.sharedWithMe.length })}</h2>
              {renderList(data.sharedWithMe, true)}
            </section>
          )}

          {data.friendVisible.length > 0 && (
            <section className="catalog-section" aria-labelledby="friends-collections-heading">
              <h2 id="friends-collections-heading">{t('collections.friendsHeading', { count: data.friendVisible.length })}</h2>
              {renderList(data.friendVisible, true)}
            </section>
          )}
        </>
      )}
      {refreshKey < 0 && null}
    </section>
  )
}

export function CollectionDetailPage({ id }: { id: string }) {
  const { t } = useI18n()
  const [viewMode, setViewMode] = useState<'grid' | 'list'>(() => readStoredCollectionView())
  const urlParams = new URLSearchParams(window.location.search)
  const mediaType = parseCollectionMediaTab(urlParams.get('mediaType'))
  const requestedPage = parseCollectionPage(urlParams.get('page'))
  const [refreshKey, setRefreshKey] = useState(0)

  function changeViewMode(next: 'grid' | 'list') {
    setViewMode(next)
    try {
      window.localStorage.setItem('afterframe.collectionView', next)
    } catch {
      // ignore storage errors
    }
  }
  const state = usePrivateRecord<CollectionDetail>(`/api/me/collections/${id}?_r=${refreshKey}`)
  const friendsState = usePrivateRecord<FriendsOverview>('/api/me/friends')
  const [searchResults, setSearchResults] = useState<SearchFilm[] | null>(null)
  const [editing, setEditing] = useState(false)
  const [notice, setNotice] = useState('')
  const [dragIdx, setDragIdx] = useState<number | null>(null)
  const [dragOverIdx, setDragOverIdx] = useState<number | null>(null)
  const { pending, error, run } = useIdentityAction()

  const detail = state.status === 'ready' ? state.data : null
  const canEdit = detail?.collection.myRole === 'OWNER' || detail?.collection.myRole === 'EDITOR'
  const isOwner = detail?.collection.myRole === 'OWNER'

  const allItems = detail?.items ?? []
  const filteredItems = mediaType === 'ALL'
    ? allItems
    : allItems.filter(item => (item.mediaType ?? 'MOVIE') === mediaType)
  const totalPages = filteredItems.length === 0 ? 0 : Math.ceil(filteredItems.length / COLLECTION_PAGE_SIZE)
  const currentPage = totalPages === 0 ? 0 : Math.min(requestedPage, totalPages - 1)
  const pageStart = currentPage * COLLECTION_PAGE_SIZE
  const pageItems = filteredItems.slice(pageStart, pageStart + COLLECTION_PAGE_SIZE)
  const pageTotals: PageTotals<CollectionFilm> = {
    items: pageItems,
    page: currentPage,
    hasMore: currentPage + 1 < totalPages,
    totalItems: filteredItems.length,
    totalPages,
  }
  const paginationParams = new URLSearchParams()
  if (mediaType !== 'ALL') paginationParams.set('mediaType', mediaType)

  const mediaTabs: readonly { value: CollectionMediaTab; label: string; count: number }[] = [
    { value: 'ALL', label: t('common.all'), count: allItems.length },
    { value: 'MOVIE', label: t('media.movie'), count: allItems.filter(i => (i.mediaType ?? 'MOVIE') === 'MOVIE').length },
    { value: 'TV_SERIES', label: t('media.tvSeries'), count: allItems.filter(i => i.mediaType === 'TV_SERIES').length },
    { value: 'ANIME', label: t('media.anime'), count: allItems.filter(i => i.mediaType === 'ANIME').length },
    { value: 'DOCUMENTARY', label: t('media.documentary'), count: allItems.filter(i => i.mediaType === 'DOCUMENTARY').length },
  ]

  function mediaTabHref(tab: CollectionMediaTab) {
    const p = new URLSearchParams()
    if (tab !== 'ALL') p.set('mediaType', tab)
    const qs = p.toString()
    return qs ? `/collections/${id}?${qs}#collection-films-section` : `/collections/${id}#collection-films-section`
  }

  function reload() {
    setRefreshKey(v => v + 1)
  }

  function searchFilms(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const q = field(new FormData(event.currentTarget), 'query').trim()
    if (!q) return
    setNotice('')
    void run(async () => {
      const searchParams = new URLSearchParams({ query: q, size: '8', mediaType })
      const response = await fetch('/api/movies?' + searchParams, { cache: 'no-store' })
      if (!response.ok) throw new Error(t('common.catalogLoadError'))
      const page: { items: SearchFilm[] } = await response.json()
      setSearchResults(page.items)
    })
  }

  function addFilm(movieId: number) {
    setNotice('')
    void run(async () => {
      await writeWithCsrf(`/api/me/collections/${id}/items`, 'POST', { movieId })
      reload()
    })
  }

  function removeFilm(movieId: number) {
    setNotice('')
    void run(async () => {
      await writeWithCsrf(`/api/me/collections/${id}/items/${movieId}`, 'DELETE')
      reload()
    })
  }

  function moveFilm(filteredIndex: number, delta: number) {
    if (!detail) return
    const targetFiltered = filteredIndex + delta
    if (targetFiltered < 0 || targetFiltered >= filteredItems.length) return
    const fromMovieId = filteredItems[filteredIndex].movieId
    const toMovieId = filteredItems[targetFiltered].movieId
    const next = [...detail.items]
    const fromGlobal = next.findIndex(item => item.movieId === fromMovieId)
    const toGlobal = next.findIndex(item => item.movieId === toMovieId)
    if (fromGlobal < 0 || toGlobal < 0) return
    const temp = next[fromGlobal]
    next[fromGlobal] = next[toGlobal]
    next[toGlobal] = temp
    void run(async () => {
      await writeWithCsrf(`/api/me/collections/${id}/items/order`, 'PUT', {
        movieIds: next.map(item => item.movieId),
      })
      reload()
    })
  }

  function reorderByDrop(fromFilteredIdx: number, toFilteredIdx: number) {
    if (!detail || fromFilteredIdx === toFilteredIdx) return
    if (fromFilteredIdx < 0 || toFilteredIdx < 0 || fromFilteredIdx >= filteredItems.length || toFilteredIdx >= filteredItems.length) return
    const nextFiltered = [...filteredItems]
    const [moved] = nextFiltered.splice(fromFilteredIdx, 1)
    nextFiltered.splice(toFilteredIdx, 0, moved)
    let next: CollectionFilm[]
    if (mediaType === 'ALL') {
      next = nextFiltered
    } else {
      const filteredIds = new Set(filteredItems.map(i => i.movieId))
      let cursor = 0
      next = detail.items.map(item => filteredIds.has(item.movieId) ? nextFiltered[cursor++] : item)
    }
    void run(async () => {
      await writeWithCsrf(`/api/me/collections/${id}/items/order`, 'PUT', {
        movieIds: next.map(item => item.movieId),
      })
      reload()
    })
  }

  function saveEdit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const title = field(form, 'title').trim()
    const description = field(form, 'description').trim()
    const visibility = field(form, 'visibility') || 'PRIVATE'
    void run(async () => {
      await writeWithCsrf(`/api/me/collections/${id}`, 'PUT', {
        title,
        description: description || null,
        visibility,
      })
      setEditing(false)
      setNotice(t('collections.saved'))
      reload()
    })
  }

  function deleteCollection() {
    if (!detail || !window.confirm(t('collections.deleteConfirm', { name: detail.collection.title }))) return
    void run(async () => {
      await writeWithCsrf(`/api/me/collections/${id}`, 'DELETE')
      window.location.assign('/collections')
    })
  }

  function leaveCollection() {
    if (!detail || !window.confirm(t('collections.leaveConfirm', { name: detail.collection.title }))) return
    void run(async () => {
      await writeWithCsrf(`/api/me/collections/${id}/leave`, 'DELETE')
      window.location.assign('/collections')
    })
  }

  function addCollaborator(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const userId = Number(field(form, 'userId'))
    const role = field(form, 'role') || 'EDITOR'
    if (!userId) return
    setNotice('')
    void run(async () => {
      await writeWithCsrf(`/api/me/collections/${id}/members`, 'PUT', { userId, role })
      setNotice(t('collections.collaboratorSaved'))
      reload()
    })
  }

  function removeCollaborator(userId: number) {
    setNotice('')
    void run(async () => {
      await writeWithCsrf(`/api/me/collections/${id}/members/${userId}`, 'DELETE')
      reload()
    })
  }

  const existingIds = new Set(detail?.items.map(i => i.movieId) ?? [])
  const friends = friendsState.status === 'ready' && friendsState.data ? friendsState.data.friends : []

  return (
    <section className="hero">
      <p><a href="/collections">{t('collections.backToLists')}</a></p>
      {state.status === 'guest' && <p className="notice"><a href="/sign-in">{t('nav.signIn')}</a>{t('collections.signInPrompt')}</p>}
      {state.status === 'loading' && !detail && <p className="notice" role="status">{t('collections.loading')}</p>}
      {state.status === 'error' && <p className="notice" role="alert">{t('collections.notFound')}</p>}

      {detail && (
        <>
          <h1>{detail.collection.title}</h1>
          {detail.collection.description && <p className="catalog-page-summary">{detail.collection.description}</p>}
          <p className="catalog-page-summary">
            {t('collections.byOwner', { name: detail.collection.ownerName })}
            {' · '}{formatCollectionCounts(detail.collection, t)}
            {' · '}{detail.collection.visibility === 'FRIENDS' ? t('collections.visibilityFriends') : t('collections.visibilityPrivate')}
          </p>

          {isOwner && (
            <div className="account-links">
              <button type="button" className="text-button" onClick={() => setEditing(v => !v)}>
                {editing ? t('collections.cancelEdit') : t('collections.editList')}
              </button>
              <button type="button" className="text-button" disabled={pending} onClick={deleteCollection}>
                {t('collections.deleteList')}
              </button>
            </div>
          )}

          {!isOwner && detail.canLeave && (
            <div className="account-links">
              <button type="button" className="text-button" disabled={pending} onClick={leaveCollection}>
                {t('collections.leaveList')}
              </button>
            </div>
          )}

          {notice && <p className="notice" role="status">{notice}</p>}
          {error && <p className="notice" role="alert">{error}</p>}

          {isOwner && editing && (
            <section className="catalog-section">
              <form className="account-form" onSubmit={saveEdit}>
                <label>
                  {t('collections.nameLabel')}
                  <input name="title" maxLength={80} required defaultValue={detail.collection.title} disabled={pending} />
                </label>
                <label>
                  {t('collections.descLabel')}
                  <textarea name="description" rows={2} maxLength={400} defaultValue={detail.collection.description ?? ''} disabled={pending} />
                </label>
                <label>
                  {t('collections.visibilityLabel')}
                  <select name="visibility" defaultValue={detail.collection.visibility} disabled={pending}>
                    <option value="PRIVATE">{t('collections.visibilityPrivate')}</option>
                    <option value="FRIENDS">{t('collections.visibilityFriends')}</option>
                  </select>
                </label>
                <button disabled={pending}>{pending ? t('common.pleaseWait') : t('collections.saveChanges')}</button>
              </form>
            </section>
          )}

          {canEdit && (
            <section className="catalog-section" aria-labelledby="add-film-to-list-heading">
              <h2 id="add-film-to-list-heading">{t('collections.addFilmHeading')}</h2>
              <form className="search-form" onSubmit={searchFilms}>
                <label>
                  <span>{mediaType === 'TV_SERIES' ? t('search.tvTitle') : mediaType === 'ANIME' ? t('search.animeTitle') : mediaType === 'DOCUMENTARY' ? t('search.docTitle') : mediaType === 'MOVIE' ? t('search.filmTitle') : t('search.allTitle')}</span>
                  <input name="query" type="search" required disabled={pending} placeholder={mediaType === 'TV_SERIES' ? t('search.placeholderTv') : mediaType === 'ANIME' ? t('search.placeholderAnime') : mediaType === 'DOCUMENTARY' ? t('search.placeholderDoc') : mediaType === 'MOVIE' ? t('search.placeholder') : t('search.placeholderAll')} />
                </label>
                <button disabled={pending}>{t('common.search')}</button>
              </form>
              {searchResults !== null && (
                searchResults.length === 0 ? (
                  <p className="notice">{t('search.noMatches')}</p>
                ) : (
                  <ul className="friend-list">
                    {searchResults.map(film => (
                      <li key={film.id} className="friend-row">
                        <a href={`/movies/${film.id}`}>
                          {film.title}{film.year ? ` (${film.year})` : ''}
                          {' '}<span className="media-type-badge">{t(mediaTypeLabelKey(film.mediaType ?? 'MOVIE'))}</span>
                        </a>
                        <div className="friend-actions">
                          {existingIds.has(film.id) ? (
                            <span className="film-status">{t('collections.alreadyAdded')}</span>
                          ) : (
                            <button type="button" disabled={pending} onClick={() => addFilm(film.id)}>
                              {t('collections.addFilmButton')}
                            </button>
                          )}
                        </div>
                      </li>
                    ))}
                  </ul>
                )
              )}
            </section>
          )}

          <section id="collection-films-section" className="catalog-section" aria-labelledby="collection-films-heading">
            <h2 id="collection-films-heading">{t('collections.filmsHeading')}</h2>
            <div className="view-toolbar">
              <nav className="collection-chip-row my-films-media-tabs" aria-label={t('series.mediaFilterAria')}>
                {mediaTabs.map(tab => (
                  <a
                    key={tab.value}
                    href={mediaTabHref(tab.value)}
                    className={`collection-chip ${mediaType === tab.value ? 'active' : ''}`}
                    aria-current={mediaType === tab.value ? 'page' : undefined}
                  >
                    {tab.label}{tab.count > 0 ? ` (${tab.count})` : ''}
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
            <FilmPageSummary data={pageTotals} mediaType={mediaType} />
            {filteredItems.length === 0 ? (
              <p className="notice">{t('collections.filmsEmpty')}</p>
            ) : (
              <>
                {viewMode === 'grid' ? (
                  <ol className="catalog-grid">
                    {pageItems.map((film, idx) => {
                      const filteredIdx = pageStart + idx
                      return (
                        <CollectionPosterCard
                          key={film.movieId}
                          film={film}
                          rank={filteredIdx + 1}
                          totalCount={filteredItems.length}
                          canEdit={Boolean(canEdit)}
                          pending={pending}
                          isDragging={dragIdx === filteredIdx}
                          isDragOver={dragOverIdx === filteredIdx && dragIdx !== null && dragIdx !== filteredIdx}
                          onDragStart={() => { setDragIdx(filteredIdx); setDragOverIdx(null) }}
                          onDragOver={e => { e.preventDefault(); if (dragOverIdx !== filteredIdx) setDragOverIdx(filteredIdx) }}
                          onDragLeave={() => { if (dragOverIdx === filteredIdx) setDragOverIdx(null) }}
                          onDrop={e => {
                            e.preventDefault()
                            const from = dragIdx
                            setDragIdx(null)
                            setDragOverIdx(null)
                            if (from !== null && from !== filteredIdx) reorderByDrop(from, filteredIdx)
                          }}
                          onDragEnd={() => { setDragIdx(null); setDragOverIdx(null) }}
                          onMove={delta => moveFilm(filteredIdx, delta)}
                          onRemove={() => removeFilm(film.movieId)}
                        />
                      )
                    })}
                  </ol>
                ) : (
                  <ol className="collection-film-list">
                    {pageItems.map((film, idx) => {
                      const filteredIdx = pageStart + idx
                      return (
                        <li key={film.movieId} className="collection-film-row">
                          <a href={`/movies/${film.movieId}`} className="collection-film-thumb">
                            {film.posterUrl ? (
                              <img src={film.posterUrl} alt={t('film.posterAlt', { title: film.title })} loading="lazy" />
                            ) : (
                              <span className="collection-film-fallback">{filteredIdx + 1}</span>
                            )}
                          </a>
                          <div className="collection-film-info">
                            <h3>
                              <a href={`/movies/${film.movieId}`}>{filteredIdx + 1}. {film.title}</a>
                              {' '}<span className="media-type-badge">{t(mediaTypeLabelKey(film.mediaType ?? 'MOVIE'))}</span>
                            </h3>
                            <p className="catalog-page-summary">
                              {[
                                film.year ?? t('common.yearUnknown'),
                                film.mediaType && film.mediaType !== 'MOVIE'
                                  ? (film.totalSeasons != null && film.totalSeasons > 0
                                    ? t(film.totalSeasons === 1 ? 'common.seasonSingular' : 'common.seasonPlural', { count: film.totalSeasons })
                                    : null)
                                  : (film.runtimeMinutes ? t('common.minutes', { minutes: film.runtimeMinutes }) : null),
                                film.imdbRating != null ? `IMDb ${film.imdbRating.toFixed(1)}` : null,
                              ].filter(Boolean).join(' · ')}
                            </p>
                          </div>
                          {canEdit && (
                            <div className="friend-actions">
                              <button type="button" className="text-button" disabled={pending || filteredIdx === 0}
                                onClick={() => moveFilm(filteredIdx, -1)} aria-label={t('collections.moveUp')}>↑</button>
                              <button type="button" className="text-button" disabled={pending || filteredIdx === filteredItems.length - 1}
                                onClick={() => moveFilm(filteredIdx, 1)} aria-label={t('collections.moveDown')}>↓</button>
                              <button type="button" className="text-button" disabled={pending}
                                onClick={() => removeFilm(film.movieId)}>{t('common.remove')}</button>
                            </div>
                          )}
                        </li>
                      )
                    })}
                  </ol>
                )}
                <NumberedPagination
                  data={pageTotals}
                  params={paginationParams}
                  label={t('collections.filmsHeading')}
                  resultsId="collection-films-section"
                />
              </>
            )}
          </section>

          {(isOwner || detail.collaborators.length > 0) && (
            <section className="catalog-section" aria-labelledby="collaborators-heading">
              <h2 id="collaborators-heading">{t('collections.collaboratorsHeading')}</h2>
              <p className="catalog-page-summary">{t('collections.collaboratorsHint')}</p>
              {detail.collaborators.length > 0 && (
                <ul className="friend-list">
                  {detail.collaborators.map(collab => (
                    <li key={collab.userId} className="friend-row">
                      <a href={`/members/${collab.userId}`}>{collab.displayName}</a>
                      <div className="friend-actions">
                        <span>{collab.role === 'EDITOR' ? t('collections.roleEditor') : t('collections.roleViewer')}</span>
                        {isOwner && (
                          <button type="button" className="text-button" disabled={pending}
                            onClick={() => removeCollaborator(collab.userId)}>
                            {t('common.remove')}
                          </button>
                        )}
                      </div>
                    </li>
                  ))}
                </ul>
              )}
              {isOwner && friends.length > 0 && (
                <form className="audit-filters" onSubmit={addCollaborator}>
                  <label>
                    {t('collections.chooseFriend')}
                    <select name="userId" required defaultValue="" disabled={pending}>
                      <option value="" disabled>{t('collections.chooseFriendPlaceholder')}</option>
                      {friends.map(f => <option key={f.id} value={f.id}>{f.displayName}</option>)}
                    </select>
                  </label>
                  <label>
                    {t('collections.roleLabel')}
                    <select name="role" defaultValue="EDITOR" disabled={pending}>
                      <option value="EDITOR">{t('collections.roleEditor')}</option>
                      <option value="VIEWER">{t('collections.roleViewer')}</option>
                    </select>
                  </label>
                  <button type="submit" disabled={pending}>{t('collections.addCollaborator')}</button>
                </form>
              )}
            </section>
          )}
        </>
      )}
    </section>
  )
}

export function FilmCollectionsWidget({ movieId }: { movieId: string }) {
  const { t } = useI18n()
  const [refreshKey, setRefreshKey] = useState(0)
  const state = usePrivateRecord<FilmCollectionMembership[]>(`/api/me/movies/${movieId}/collections?_r=${refreshKey}`)
  const { pending, error, run } = useIdentityAction()

  if (state.status !== 'ready' || !state.data || state.data.length === 0) return null

  function toggle(list: FilmCollectionMembership) {
    void run(async () => {
      if (list.containsFilm) {
        await writeWithCsrf(`/api/me/collections/${list.id}/items/${movieId}`, 'DELETE')
      } else {
        await writeWithCsrf(`/api/me/collections/${list.id}/items`, 'POST', { movieId: Number(movieId) })
      }
      setRefreshKey(v => v + 1)
    })
  }

  return (
    <section className="catalog-section" aria-labelledby="film-collections-heading">
      <h2 id="film-collections-heading">{t('collections.filmWidgetHeading')}</h2>
      <div className="collection-chip-row">
        {state.data.map(list => (
          <button
            key={list.id}
            type="button"
            className={list.containsFilm ? 'collection-chip active' : 'collection-chip'}
            disabled={pending}
            onClick={() => toggle(list)}
          >
            {list.containsFilm ? '✓ ' : '+ '}{list.title}
          </button>
        ))}
      </div>
      {error && <p className="notice" role="alert">{error}</p>}
    </section>
  )
}
