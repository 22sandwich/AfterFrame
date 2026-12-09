import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { field, postIdentity, useIdentityAction } from './identity'
import { AdminActionConfirmation } from './AdminActionConfirmation'

type Invitation = {
  id: number
  createdAt: string
  expiresAt: string
  status: 'ACTIVE' | 'REDEEMED' | 'REVOKED' | 'EXPIRED'
  creatorId: number
  creatorDisplayName: string | null
  creatorEmail: string
  creatorRole: 'ADMIN' | 'MEMBER'
}
type InvitationPage = { items: Invitation[]; nextBeforeId: number | null }
type IssuedInvitation = { id: number; code: string; expiresAt: string }
type ListState = { status: 'loading' | 'guest' | 'denied' | 'error' } | { status: 'ready'; page: InvitationPage }

const labels = { ACTIVE: 'Active', REDEEMED: 'Redeemed', REVOKED: 'Revoked', EXPIRED: 'Expired' }

export function AdminInvitations({ beforeId }: { beforeId: string | null }) {
  const [list, setList] = useState<ListState>({ status: 'loading' })
  const [refresh, setRefresh] = useState(0)
  const [issued, setIssued] = useState<IssuedInvitation | null>(null)
  const [revokeId, setRevokeId] = useState<number | null>(null)
  const { pending, error, run } = useIdentityAction()

  useEffect(() => {
    function restore(event: PageTransitionEvent) {
      if (event.persisted) {
        setIssued(null)
        setRevokeId(null)
        setList({ status: 'loading' })
        setRefresh(value => value + 1)
      }
    }
    window.addEventListener('pageshow', restore)
    return () => window.removeEventListener('pageshow', restore)
  }, [])

  useEffect(() => {
    const controller = new AbortController()
    const query = beforeId ? '?' + new URLSearchParams({ beforeId }) : ''
    async function load() {
      try {
        const response = await fetch('/api/admin/invitations' + query, {
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(10000)]),
          cache: 'no-store',
        })
        if (controller.signal.aborted) return
        if (response.ok) {
          const page: InvitationPage = await response.json()
          if (!controller.signal.aborted) setList({ status: 'ready', page })
        } else {
          setList({ status: response.status === 401 ? 'guest' : response.status === 403 ? 'denied' : 'error' })
        }
      } catch {
        if (!controller.signal.aborted) setList({ status: 'error' })
      }
    }
    void load()
    return () => controller.abort()
  }, [beforeId, refresh])

  function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const hours = Number(field(new FormData(event.currentTarget), 'hours'))
    void run(async () => {
      const response = await postIdentity('/api/admin/invitations', { expiresInHours: hours })
      setIssued(await response.json())
      setRefresh(value => value + 1)
    })
  }

  async function revoke(id: number, token: string) {
    try {
      await postIdentity(`/api/admin/invitations/${id}/revoke`, { token })
      if (issued?.id === id) setIssued(null)
    } finally {
      setRefresh(value => value + 1)
    }
  }

  return (
    <section className="hero">
      <h1>Invitations</h1>
      {list.status === 'loading' && <p role="status">Loading invitations…</p>}
      {list.status === 'guest' && <p><a href="/sign-in">Sign in</a> to manage invitations.</p>}
      {list.status === 'denied' && <p role="alert">Only administrators can manage invitations.</p>}
      {list.status === 'error' && <p role="alert">Invitations could not be loaded.</p>}
      {list.status === 'ready' && (
        <>
          <form className="account-form" onSubmit={create}>
            <label>Expires in hours<input name="hours" type="number" defaultValue="24" min="1" max="2147483647" required /></label>
            <button disabled={pending}>Create invitation</button>
            {error && <p role="alert">{error}</p>}
          </form>
          {issued && (
            <section className="account-form" aria-label="New invitation">
              <p role="status">Copy this code now. It is shown only when the invitation is created.</p>
              <label>Invitation code<input readOnly value={issued.code} onFocus={event => event.currentTarget.select()} /></label>
              <p>Expires {new Date(issued.expiresAt).toLocaleString()}</p>
              <button className="text-button" type="button" onClick={() => setIssued(null)}>Hide code</button>
            </section>
          )}
          <section className="invitation-list" aria-label="Invitation history">
            <h2>Invitation history</h2>
            {list.page.items.length === 0 && <p>No invitations on this page.</p>}
            <ul>
              {list.page.items.map(item => (
                <li key={item.id}>
                  <div>
                    <strong>Invitation {item.id}</strong>
                    <p>
                      Issued by <a href={`/admin/users/${item.creatorId}`}>{item.creatorDisplayName || item.creatorEmail}</a>
                      {' '}({item.creatorRole === 'ADMIN' ? 'Admin' : 'Member'})
                      {' · '}Created {new Date(item.createdAt).toLocaleString()}
                      {' · '}Expires {new Date(item.expiresAt).toLocaleString()}
                    </p>
                  </div>
                  <span>{labels[item.status]}</span>
                  {item.status === 'ACTIVE' && (
                    <button className="text-button" type="button" disabled={pending} onClick={() => setRevokeId(item.id)}>
                      Revoke<span className="screen-reader-only"> invitation {item.id}</span>
                    </button>
                  )}
                </li>
              ))}
            </ul>
            {(beforeId || list.page.nextBeforeId) && (
              <nav className="pagination" aria-label="Invitation pages">
                {beforeId && <a href="/admin/invitations">Newest invitations</a>}
                {list.page.nextBeforeId && <a href={`?beforeId=${list.page.nextBeforeId}`}>Older invitations</a>}
              </nav>
            )}
          </section>
        </>
      )}
      {revokeId !== null && (
        <AdminActionConfirmation action="REVOKE_INVITATION" targetId={revokeId}
          title={`Revoke invitation ${revokeId}?`}
          description="This invitation code will no longer work."
          onConfirm={token => revoke(revokeId, token)} onClose={() => setRevokeId(null)} />
      )}
    </section>
  )
}
