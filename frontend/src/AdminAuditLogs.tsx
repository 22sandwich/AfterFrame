import { useEffect, useState } from 'react'

const actions = {
  ISSUE_INVITATION: 'Issue invitation',
  REVOKE_INVITATION: 'Revoke invitation',
  DISABLE_MEMBER: 'Disable member',
  RESTORE_MEMBER: 'Restore member',
  APPLY_CATALOG_IMPORT: 'Approve Wikidata import',
  RECORD_CATALOG_ASSET: 'Record artwork source',
  APPROVE_CATALOG_ASSET: 'Approve artwork rights',
  WITHDRAW_CATALOG_ASSET: 'Withdraw artwork',
  CHANGE_SITE_SETTINGS: 'Change site settings',
  RECORD_RECOVERY_EVIDENCE: 'Record recovery evidence',
  CHANGE_AI_POLICY: 'Change AI application policy',
  EDIT_MOVIE: 'Edit film',
  EDIT_DIRECTOR: 'Edit director',
}
const targets: Record<string, string> = { USER: 'User', INVITATION: 'Invitation', MOVIE: 'Film', DIRECTOR: 'Director' }
const filters = ['action', 'actorId', 'from', 'to', 'beforeId'] as const
const timeFormat = new Intl.DateTimeFormat('en', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC' })

type AuditEntry = {
  id: number
  actorId: number
  action: keyof typeof actions
  targetType: string
  targetId: number
  result: 'SUCCEEDED' | 'REJECTED'
  requestId: string
  occurredAt: string
}
type AuditPage = { items: AuditEntry[]; nextBeforeId: number | null }
type AuditState = { status: 'loading' | 'error' | 'invalid' } | { status: 'ready'; page: AuditPage }

export function AdminAuditLogs({ params }: { params: URLSearchParams }) {
  const query = new URLSearchParams()
  for (const filter of filters) {
    const value = params.get(filter)
    if (value) query.set(filter, value)
  }
  const requestQuery = query.toString()
  const [state, setState] = useState<AuditState>({ status: 'loading' })

  useEffect(() => {
    const controller = new AbortController()
    async function load() {
      try {
        const response = await fetch('/api/admin/audit-logs?' + requestQuery, {
          cache: 'no-store',
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(10000)]),
        })
        const next: AuditState = response.ok
          ? { status: 'ready', page: await response.json() }
          : { status: response.status === 400 ? 'invalid' : 'error' }
        if (!controller.signal.aborted) setState(next)
      } catch {
        if (!controller.signal.aborted) setState({ status: 'error' })
      }
    }
    void load()
    return () => controller.abort()
  }, [requestQuery])

  function pageLink(beforeId: number | null) {
    const page = new URLSearchParams(requestQuery)
    if (beforeId === null) page.delete('beforeId')
    else page.set('beforeId', String(beforeId))
    return '/admin/audit-logs' + (page.size ? '?' + page : '')
  }

  return (
    <section className="hero">
      <h1>Audit Logs</h1>
      <form className="audit-filters" method="get" action="/admin/audit-logs">
        <label><span id="audit-action-label">Action</span>
          <select aria-labelledby="audit-action-label" name="action" defaultValue={query.get('action') ?? ''}>
          <option value="">All actions</option>
          {Object.entries(actions).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select></label>
        <label>Administrator ID<input name="actorId" inputMode="numeric" pattern="[1-9][0-9]*" defaultValue={query.get('actorId') ?? ''} /></label>
        <label>From (UTC)<input name="from" type="date" defaultValue={query.get('from') ?? ''} /></label>
        <label>Through (UTC)<input name="to" type="date" defaultValue={query.get('to') ?? ''} /></label>
        <button type="submit">Apply filters</button>
      </form>
      {state.status === 'loading' && <p role="status">Loading audit logs…</p>}
      {state.status === 'invalid' && <p role="alert">Check your filters and try again.</p>}
      {state.status === 'error' && <p role="alert">Audit logs could not be loaded.</p>}
      {state.status === 'ready' && (
        <>
          {state.page.items.length === 0 ? <p>No audit events match these filters.</p> : (
            <div className="audit-table-scroll" tabIndex={0} role="region" aria-label="Administrator activity">
              <table className="audit-table">
                <thead><tr><th scope="col">Time (UTC)</th><th scope="col">Administrator ID</th>
                  <th scope="col">Action</th><th scope="col">Target</th><th scope="col">Result</th>
                  <th scope="col">Request ID</th></tr></thead>
                <tbody>{state.page.items.map(entry => (
                  <tr key={entry.id}>
                    <td><time dateTime={entry.occurredAt}>{timeFormat.format(new Date(entry.occurredAt))}</time></td>
                    <td>{entry.actorId}</td>
                    <td>{actions[entry.action] ?? entry.action}</td>
                    <td>{targets[entry.targetType] ?? entry.targetType} {entry.targetId}</td>
                    <td>{entry.result === 'SUCCEEDED' ? 'Succeeded' : 'Rejected'}</td>
                    <td>{entry.requestId}</td>
                  </tr>
                ))}</tbody>
              </table>
            </div>
          )}
          {(query.has('beforeId') || state.page.nextBeforeId !== null) && (
            <nav className="pagination" aria-label="Audit log pages">
              {query.has('beforeId') && <a href={pageLink(null)}>Newest events</a>}
              {state.page.nextBeforeId !== null && <a href={pageLink(state.page.nextBeforeId)}>Older events</a>}
            </nav>
          )}
        </>
      )}
    </section>
  )
}
