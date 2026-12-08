import { useState } from 'react'
import type { FormEvent } from 'react'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { useAdminRead } from './adminRead'
import { postIdentity, useIdentityAction, writeWithCsrf } from './identity'

const base = '/admin/catalog/imports'
const api = '/api/admin/catalog/imports'
const status: Record<string, string> = {
  PREVIEWING: 'Preparing preview',
  PAUSED: 'Preview paused',
  READY: 'Ready',
  APPLYING: 'Applying',
  FINISHED: 'Finished',
  PENDING: 'Pending',
  INVALID: 'Ineligible',
  APPLIED: 'Applied',
  FAILED: 'Failed',
  SUPERSEDED: 'Superseded',
}
type Job = { id: number; state: string; createdAt: string; retryAt: string | null }
type Jobs = { enabled: boolean; jobs: Job[]; nextBeforeId: number | null }
type Details = {
  enabled: boolean
  job: Job
  items: { qid: string; state: string; occurrences: number; title: string | null; existingFilm: boolean | null; reason: string | null }[]
}

export function AdminCatalogImports({ id, params }: { id?: string; params: URLSearchParams }) {
  return (
    <section className="hero">
      <h1>Wikidata imports</h1>
      <nav className="account-links" aria-label="Catalog sections">
        <a href="/admin/catalog/movies">Films</a>
        <a href="/admin/catalog/directors">Directors</a>
        <a href={base} aria-current="page">Wikidata imports</a>
      </nav>
      {id ? <ImportDetails id={id} /> : <ImportJobs beforeId={params.get('beforeId')} />}
    </section>
  )
}

function ImportJobs({ beforeId }: { beforeId: string | null }) {
  const state = useAdminRead<Jobs>(api + (beforeId ? '?' + new URLSearchParams({ beforeId }) : ''))
  const { error, pending, run } = useIdentityAction()

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const entries = String(new FormData(event.currentTarget).get('qids')).match(/[^,\s]+/g) ?? []
    void run(async () => {
      if (entries.length === 0 || entries.length > 500 || entries.some(qid => !/^Q[1-9][0-9]{0,18}$/.test(qid))) {
        throw new Error('Enter 1 to 500 Wikidata film QIDs, such as Q25188.')
      }
      const response = await writeWithCsrf(api, 'POST', { qids: entries })
      const job: { id: number } = await response.json()
      window.location.assign(base + '/' + job.id)
    })
  }

  if (state.status === 'loading') return <p role="status">Loading import jobs...</p>
  if (state.status !== 'ready') return <p role="alert">Import jobs could not be loaded.</p>
  return (
    <>
      {state.data.enabled ? (
        <form className="account-form" onSubmit={submit}>
          <label htmlFor="wikidata-qids">Film QIDs</label>
          <textarea id="wikidata-qids" name="qids" required maxLength={12000} rows={5}
            aria-describedby="qid-help" />
          <p id="qid-help">Enter up to 500 Wikidata QIDs, separated by spaces, commas, or new lines.</p>
          <button type="submit" disabled={pending}>{pending ? 'Queuing...' : 'Create preview'}</button>
          {error && <p role="alert">{error}</p>}
        </form>
      ) : <p>Wikidata imports are disabled in this environment.</p>}
      <h2>Import jobs</h2>
      {state.data.jobs.length === 0 ? <p>No import jobs yet.</p> : (
        <ul>
          {state.data.jobs.map(job => <li key={job.id}>
            <a href={base + '/' + job.id}>Job #{job.id}</a> · {status[job.state]} · {new Date(job.createdAt).toLocaleString()}
          </li>)}
        </ul>
      )}
      {beforeId && <a href={base}>Latest jobs</a>}
      {state.data.nextBeforeId !== null && <a href={base + '?beforeId=' + state.data.nextBeforeId}>Older jobs</a>}
    </>
  )
}

function ImportDetails({ id }: { id: string }) {
  const state = useAdminRead<Details>(api + '/' + id)
  const [confirm, setConfirm] = useState(false)
  const { error, pending, run } = useIdentityAction()

  if (state.status === 'loading') return <p role="status">Loading import job...</p>
  if (state.status !== 'ready') return <p role="alert">Import job could not be loaded.</p>
  const { enabled, job, items } = state.data
  const ready = items.filter(item => item.state === 'READY').length
  const retryAt = job.state === 'PAUSED' && job.retryAt ? new Date(job.retryAt) : null
  return (
    <>
      <h2>Job #{job.id}</h2>
      <p>{status[job.state]} · {items.length} {items.length === 1 ? 'film' : 'films'}</p>
      {job.state === 'READY' && <p>{ready ? ready + ' ready to apply.' : 'No films are eligible for import.'}</p>}
      {retryAt && <p>Wikidata is unavailable. Resume after {retryAt.toLocaleString()}.</p>}
      <div className="account-links">
        {(job.state === 'PREVIEWING' || job.state === 'APPLYING' || retryAt) &&
          <a href={base + '/' + id}>Refresh status</a>}
        {enabled && job.state === 'READY' && ready > 0 &&
          <button type="button" onClick={() => setConfirm(true)}>Apply preview</button>}
        {enabled && retryAt && <button type="button" disabled={pending} onClick={() => void run(async () => {
          await postIdentity(api + '/' + id + '/resume')
          window.location.reload()
        })}>Resume preview</button>}
      </div>
      {error && <p role="alert">{error}</p>}
      {confirm && <AdminActionConfirmation action="APPLY_CATALOG_IMPORT" targetId={job.id} title="Apply Wikidata preview?"
        description={'This will queue catalog changes for ' + ready + (ready === 1 ? ' film.' : ' films.')}
        onClose={() => setConfirm(false)} onConfirm={async token => {
          await postIdentity(api + '/' + id + '/apply', { token })
          window.location.reload()
        }} />}
      <div className="audit-table-scroll" tabIndex={0} role="region" aria-label="Per-film import results">
        <table className="audit-table">
          <thead><tr><th scope="col">QID</th><th scope="col">Source title</th><th scope="col">Status</th><th scope="col">Details</th></tr></thead>
          <tbody>{items.map(item => <tr key={item.qid}>
            <th scope="row">{item.qid}{item.occurrences > 1 && <small> · Entered {item.occurrences} times</small>}</th><td>{item.title ?? '—'}</td><td>{status[item.state]}</td>
            <td>{item.reason ?? (item.state === 'READY' ? (item.existingFilm ? 'Update existing film' : 'Add new film') : '—')}</td>
          </tr>)}</tbody>
        </table>
      </div>
    </>
  )
}
