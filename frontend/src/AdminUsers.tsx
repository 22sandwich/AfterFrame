import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { useAdminRead } from './adminRead'
import { postIdentity, useIdentityAction, writeWithCsrf } from './identity'

type User = {
  id: number
  email: string
  displayName: string | null
  role: 'ADMIN' | 'MEMBER'
  status: 'ACTIVE' | 'DISABLED'
  createdAt: string
  emailVerifiedAt: string
  aiDailyLimit: number | null
  aiRequestsToday: number
  canIssueInvitations: boolean
  invitationLimit: number
}
type UserPage = { items: User[]; nextBeforeId: number | null }
type QuotaMode = 'default' | 'unlimited' | 'custom'
const dateTime = new Intl.DateTimeFormat('en', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC' })

function statusLabel(user: User) {
  return user.status === 'ACTIVE' ? 'Active' : 'Disabled'
}

function quotaLabel(limit: number | null) {
  if (limit === null) return 'Site default'
  if (limit === 0) return 'Unlimited'
  return `${limit} / day`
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
        <label>Display name, email, or account ID<input name="query" maxLength={254} defaultValue={query.get('query') ?? ''} /></label>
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
                <thead><tr><th scope="col">Account ID</th><th scope="col">Display name</th><th scope="col">Email</th><th scope="col">Role</th>
                  <th scope="col">Status</th><th scope="col">AI daily quota</th><th scope="col">Used today</th></tr></thead>
                <tbody>{state.data.items.map(user => (
                  <tr key={user.id}>
                    <td>{user.id}</td>
                    <td><a href={`/admin/users/${user.id}`}>{user.displayName || '—'}</a></td>
                    <td><a href={`/admin/users/${user.id}`}>{user.email}</a></td>
                    <td>{user.role === 'ADMIN' ? 'Administrator' : 'Member'}</td><td>{statusLabel(user)}</td>
                    <td>{quotaLabel(user.aiDailyLimit)}</td><td>{user.aiRequestsToday}</td>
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

function UserAiQuotaForm({ user, onSaved }: { user: User; onSaved: (updated: User) => void }) {
  const initialMode: QuotaMode = user.aiDailyLimit === null ? 'default' : user.aiDailyLimit === 0 ? 'unlimited' : 'custom'
  const [mode, setMode] = useState<QuotaMode>(initialMode)
  const [customValue, setCustomValue] = useState(user.aiDailyLimit && user.aiDailyLimit > 0 ? String(user.aiDailyLimit) : '20')
  const [savedNotice, setSavedNotice] = useState('')
  const { pending, error, run } = useIdentityAction()

  useEffect(() => {
    setMode(user.aiDailyLimit === null ? 'default' : user.aiDailyLimit === 0 ? 'unlimited' : 'custom')
    if (user.aiDailyLimit && user.aiDailyLimit > 0) setCustomValue(String(user.aiDailyLimit))
  }, [user.id, user.aiDailyLimit])

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSavedNotice('')
    let dailyLimit: number | null = null
    if (mode === 'unlimited') {
      dailyLimit = 0
    } else if (mode === 'custom') {
      const parsed = Number(customValue)
      if (!Number.isInteger(parsed) || parsed < 1 || parsed > 10000) return
      dailyLimit = parsed
    }
    void run(async () => {
      const response = await writeWithCsrf(`/api/admin/users/${user.id}/ai-quota`, 'PUT', { dailyLimit })
      const updated: User = await response.json()
      onSaved(updated)
      setSavedNotice(`Saved AI quota: ${quotaLabel(updated.aiDailyLimit)}.`)
    })
  }

  return (
    <section className="catalog-section" aria-labelledby="user-ai-quota-heading">
      <h2 id="user-ai-quota-heading">AI daily quota</h2>
      <p className="catalog-page-summary">
        Overrides the global daily AI request limit for this account (UTC day). Global monthly budget still applies.
      </p>
      <form className="account-form" onSubmit={submit}>
        <label>
          <span>Quota mode</span>
          <select value={mode} disabled={pending} onChange={event => setMode(event.currentTarget.value as QuotaMode)}>
            <option value="default">Use site default</option>
            <option value="unlimited">Unlimited (0)</option>
            <option value="custom">Custom daily limit</option>
          </select>
        </label>
        {mode === 'custom' && (
          <label>
            <span>Daily requests (1–10,000)</span>
            <input type="number" min={1} max={10000} step={1} required disabled={pending}
              value={customValue} onChange={event => setCustomValue(event.currentTarget.value)} />
          </label>
        )}
        <button disabled={pending}>{pending ? 'Saving…' : 'Save AI quota'}</button>
        {savedNotice && <p role="status">{savedNotice}</p>}
        {error && <p role="alert">{error}</p>}
      </form>
    </section>
  )
}

function UserInvitePermissionForm({ user, onSaved }: { user: User; onSaved: (updated: User) => void }) {
  const [canIssue, setCanIssue] = useState(user.canIssueInvitations)
  const [limitValue, setLimitValue] = useState(String(user.invitationLimit))
  const [savedNotice, setSavedNotice] = useState('')
  const { pending, error, run } = useIdentityAction()

  useEffect(() => {
    setCanIssue(user.canIssueInvitations)
    setLimitValue(String(user.invitationLimit))
  }, [user.id, user.canIssueInvitations, user.invitationLimit])

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSavedNotice('')
    const parsed = Number(limitValue)
    if (!Number.isInteger(parsed) || parsed < 0 || parsed > 100) return
    void run(async () => {
      const response = await writeWithCsrf(`/api/admin/users/${user.id}/invite-permission`, 'PUT', {
        canIssueInvitations: canIssue,
        invitationLimit: parsed,
      })
      const updated: User = await response.json()
      onSaved(updated)
      setSavedNotice(updated.canIssueInvitations
        ? `Invitation permission enabled (${updated.invitationLimit === 0 ? 'unlimited' : `up to ${updated.invitationLimit} active/used codes`}).`
        : 'Invitation permission revoked.')
    })
  }

  return (
    <section className="catalog-section" aria-labelledby="user-invite-perm-heading">
      <h2 id="user-invite-perm-heading">Invitation permission</h2>
      <p className="catalog-page-summary">
        Allow this member to generate single-use invitation codes from their Friends page. Administrators can see and revoke any issued code.
      </p>
      <form className="account-form" onSubmit={submit}>
        <label className="affinity-toggle">
          <input type="checkbox" checked={canIssue} disabled={pending}
            onChange={event => setCanIssue(event.currentTarget.checked)} />
          <span><strong>Allow generating invitation codes</strong></span>
        </label>
        <label>
          <span>Invitation code limit (0 = unlimited, 1–100)</span>
          <input type="number" min={0} max={100} step={1} required disabled={pending}
            value={limitValue} onChange={event => setLimitValue(event.currentTarget.value)} />
        </label>
        <button disabled={pending}>{pending ? 'Saving…' : 'Save invitation permission'}</button>
        {savedNotice && <p role="status">{savedNotice}</p>}
        {error && <p role="alert">{error}</p>}
      </form>
    </section>
  )
}

export function AdminUserDetails({ id }: { id: string }) {
  const state = useAdminRead<User>('/api/admin/users/' + id)
  const [override, setOverride] = useState<User | null>(null)
  const [confirming, setConfirming] = useState(false)
  const user = override ?? (state.status === 'ready' ? state.data : null)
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
            <div><dt>Display name</dt><dd>{user.displayName || '—'}</dd></div>
            <div><dt>Email</dt><dd>{user.email}</dd></div>
            <div><dt>Role</dt><dd>{user.role === 'ADMIN' ? 'Administrator' : 'Member'}</dd></div>
            <div><dt>Status</dt><dd>{statusLabel(user)}</dd></div>
            <div><dt>AI daily quota</dt><dd>{quotaLabel(user.aiDailyLimit)}</dd></div>
            <div><dt>AI requests today (UTC)</dt><dd>{user.aiRequestsToday}</dd></div>
            <div>
              <dt>Invitation permission</dt>
              <dd>
                {user.role === 'ADMIN'
                  ? 'Administrator (always enabled)'
                  : user.canIssueInvitations
                    ? `Enabled (${user.invitationLimit === 0 ? 'Unlimited' : `Limit: ${user.invitationLimit}`})`
                    : 'Disabled'}
              </dd>
            </div>
            <div><dt>Registered (UTC)</dt><dd>{dateTime.format(new Date(user.createdAt))}</dd></div>
            <div><dt>Email verified (UTC)</dt><dd>{dateTime.format(new Date(user.emailVerifiedAt))}</dd></div>
          </dl>
          <UserAiQuotaForm user={user} onSaved={setOverride} />
          {user.role === 'MEMBER' && <UserInvitePermissionForm user={user} onSaved={setOverride} />}
          {user.role === 'MEMBER' && (
            <section className="catalog-section">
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
            </section>
          )}
        </>
      )}
    </section>
  )
}
