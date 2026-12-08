import { useEffect, useState } from 'react'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { postIdentity } from './identity'

type User = {
  id: number
  email: string
  role: 'ADMIN' | 'MEMBER'
  status: 'ACTIVE' | 'DISABLED'
  createdAt: string
  emailVerifiedAt: string
}
type UserPage = { items: User[]; nextBeforeId: number | null }
type ReadState<T> = { status: 'loading' | 'invalid' | 'missing' | 'error' } | { status: 'ready'; data: T }
const dateTime = new Intl.DateTimeFormat('en', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC' })

function useAdminRead<T>(url: string) {
  const [state, setState] = useState<ReadState<T>>({ status: 'loading' })
  useEffect(() => {
    const controller = new AbortController()
    async function load() {
      try {
        const response = await fetch(url, {
          cache: 'no-store',
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(10000)]),
        })
        const next: ReadState<T> = response.ok ? { status: 'ready', data: await response.json() }
          : { status: response.status === 400 ? 'invalid' : response.status === 404 ? 'missing' : 'error' }
        if (!controller.signal.aborted) setState(next)
      } catch {
        if (!controller.signal.aborted) setState({ status: 'error' })
      }
    }
    void load()
    return () => controller.abort()
  }, [url])
  return state
}

function statusLabel(user: User) {
  return user.status === 'ACTIVE' ? 'Active' : 'Disabled'
}

export function AdminUsers({ params }: { params: URLSearchParams }) {
  const query = new URLSearchParams()
  for (const key of ['query', 'status', 'beforeId']) {
    const value = params.get(key)
    if (value) query.set(key, value)
  }
  const state = useAdminRead<UserPage>('/api/admin/users?' + query)

  function pageLink(beforeId: number | null) {
    const page = new URLSearchParams(query)
    if (beforeId === null) page.delete('beforeId')
    else page.set('beforeId', String(beforeId))
    return '/admin/users' + (page.size ? '?' + page : '')
  }

  return (
    <section className="hero">
      <h1>Users</h1>
      <form className="audit-filters" method="get" action="/admin/users">
        <label>Email or account ID<input name="query" maxLength={254} defaultValue={query.get('query') ?? ''} /></label>
        <label><span id="user-status-label">Status</span>
          <select name="status" aria-labelledby="user-status-label" defaultValue={query.get('status') ?? ''}>
            <option value="">All statuses</option><option value="ACTIVE">Active</option><option value="DISABLED">Disabled</option>
          </select>
        </label>
        <button type="submit">Search</button>
        {(query.has('query') || query.has('status')) && <a href="/admin/users">Clear filters</a>}
      </form>
      {state.status === 'loading' && <p role="status">Loading accounts…</p>}
      {state.status === 'invalid' && <p role="alert">Check your search and try again.</p>}
      {state.status === 'error' && <p role="alert">Accounts could not be loaded.</p>}
      {state.status === 'ready' && (
        <>
          {state.data.items.length === 0 ? <p>No accounts match your search.</p> : (
            <div className="audit-table-scroll" tabIndex={0} role="region" aria-label="Account directory">
              <table className="audit-table">
                <thead><tr><th scope="col">Account ID</th><th scope="col">Email</th><th scope="col">Role</th>
                  <th scope="col">Status</th></tr></thead>
                <tbody>{state.data.items.map(user => (
                  <tr key={user.id}>
                    <td>{user.id}</td><td><a href={`/admin/users/${user.id}`}>{user.email}</a></td>
                    <td>{user.role === 'ADMIN' ? 'Administrator' : 'Member'}</td><td>{statusLabel(user)}</td>
                  </tr>
                ))}</tbody>
              </table>
            </div>
          )}
          {(query.has('beforeId') || state.data.nextBeforeId !== null) && (
            <nav className="pagination" aria-label="Account pages">
              {query.has('beforeId') && <a href={pageLink(null)}>Newest accounts</a>}
              {state.data.nextBeforeId !== null && <a href={pageLink(state.data.nextBeforeId)}>Older accounts</a>}
            </nav>
          )}
        </>
      )}
    </section>
  )
}

export function AdminUserDetails({ id }: { id: string }) {
  const state = useAdminRead<User>('/api/admin/users/' + id)
  const [confirming, setConfirming] = useState(false)
  const user = state.status === 'ready' ? state.data : null
  const disabling = user?.status === 'ACTIVE'
  const operation = disabling ? 'Disable account' : 'Restore account'

  return (
    <section className="hero">
      <h1>User details</h1>
      <p><a href="/admin/users">Back to users</a></p>
      {state.status === 'loading' && <p role="status">Loading account…</p>}
      {state.status === 'missing' && <p role="alert">This account could not be found.</p>}
      {(state.status === 'invalid' || state.status === 'error') && <p role="alert">This account could not be loaded.</p>}
      {user && (
        <>
          <dl className="admin-user-details">
            <div><dt>Account ID</dt><dd>{user.id}</dd></div>
            <div><dt>Email</dt><dd>{user.email}</dd></div>
            <div><dt>Role</dt><dd>{user.role === 'ADMIN' ? 'Administrator' : 'Member'}</dd></div>
            <div><dt>Status</dt><dd>{statusLabel(user)}</dd></div>
            <div><dt>Registered (UTC)</dt><dd>{dateTime.format(new Date(user.createdAt))}</dd></div>
            <div><dt>Email verified (UTC)</dt><dd>{dateTime.format(new Date(user.emailVerifiedAt))}</dd></div>
          </dl>
          {user.role === 'MEMBER' && (
            <>
              <button type="button" onClick={() => setConfirming(true)}>{operation}</button>
              {confirming && (
                <AdminActionConfirmation action={disabling ? 'DISABLE_MEMBER' : 'RESTORE_MEMBER'} targetId={user.id}
                  title={operation + '?'}
                  description={disabling
                    ? `${user.email} will be signed out. Any pending password reset link will expire.`
                    : `${user.email} will be able to sign in again.`}
                  onClose={() => setConfirming(false)}
                  onConfirm={async token => {
                    await postIdentity(`/api/admin/users/${id}/${disabling ? 'disable' : 'restore'}`, { token })
                    window.location.reload()
                  }} />
              )}
            </>
          )}
        </>
      )}
    </section>
  )
}
