import { useState } from 'react'
import type { FormEvent } from 'react'
import { useIdentityAction, writeWithCsrf } from './identity'
import { usePrivateRecord } from './ViewingRecords'
import { useI18n } from './i18n'

type Journal = { rating: number | null; note: string | null }
export const ratings = [0.5, 1, 1.5, 2, 2.5, 3, 3.5, 4, 4.5, 5]

export function FilmJournal({ movieId }: { movieId: string }) {
  const { t } = useI18n()
  const path = `/api/me/movies/${movieId}`
  const state = usePrivateRecord<Journal>(`${path}/journal`)
  if (state.status === 'guest') return null

  return (
    <section className="catalog-section">
      <h2>{t('journal.heading')}</h2>
      {state.status === 'loading' && <p role="status">{t('journal.loading')}</p>}
      {state.status === 'error' && <p role="alert">{t('journal.loadError')}</p>}
      {state.status === 'ready' && (
        <>
          <JournalField kind="rating" path={path} initial={String(state.data?.rating ?? '')} />
          <JournalField kind="note" path={path} initial={state.data?.note ?? ''} />
        </>
      )}
    </section>
  )
}

function JournalField({ kind, path, initial }: { kind: 'rating' | 'note'; path: string; initial: string }) {
  const { t } = useI18n()
  const [draft, setDraft] = useState(initial)
  const [saved, setSaved] = useState(initial)
  const [message, setMessage] = useState('')
  const { pending, error, run } = useIdentityAction()
  const endpoint = `${path}/${kind}`

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setMessage('')
    void run(async () => {
      const value = kind === 'rating' ? Number(draft) : draft
      await writeWithCsrf(endpoint, 'PUT', { [kind]: value })
      setSaved(draft)
      setMessage(kind === 'rating' ? t('journal.ratingSaved') : t('journal.noteSaved'))
    })
  }

  function clear() {
    setMessage('')
    void run(async () => {
      await writeWithCsrf(endpoint, 'DELETE')
      setDraft('')
      setSaved('')
      setMessage(kind === 'rating' ? t('journal.ratingCleared') : t('journal.noteCleared'))
    })
  }

  return (
    <form className="account-form" onSubmit={save}>
      {kind === 'rating' ? (
        <label>{t('journal.rating')}
          <select name="rating" required disabled={pending} value={draft}
            onChange={event => setDraft(event.currentTarget.value)}>
            <option value="">{t('journal.selectRating')}</option>
            {ratings.map(rating => <option key={rating} value={rating}>{t('journal.stars', { rating })}</option>)}
          </select>
        </label>
      ) : (
        <label>{t('journal.privateNote')}
          <textarea name="note" rows={5} required disabled={pending} value={draft}
            onChange={event => setDraft(event.currentTarget.value)} />
        </label>
      )}
      <div className="account-links">
        <button disabled={pending}>{kind === 'rating' ? t('journal.saveRating') : t('journal.saveNote')}</button>
        {saved && <button className="text-button" type="button" disabled={pending} onClick={clear}>
          {kind === 'rating' ? t('journal.clearRating') : t('journal.clearNote')}
        </button>}
      </div>
      {message && <p role="status">{message}</p>}
      {error && <p role="alert">{error}</p>}
    </form>
  )
}
