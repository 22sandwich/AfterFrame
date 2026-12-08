import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'

type Access = 'loading' | 'ready' | 'guest' | 'denied' | 'error'

export function AdminConsole({ page, children }: {
  page: 'overview' | 'invitations' | 'audit' | 'users'
  children?: ReactNode
}) {
  const [access, setAccess] = useState<Access>('loading')

  useEffect(() => {
    let active: AbortController | undefined

    async function checkAccess() {
      active?.abort()
      const controller = new AbortController()
      active = controller
      setAccess('loading')
      try {
        const response = await fetch('/api/admin/session', {
          cache: 'no-store',
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(10000)]),
        })
        if (controller.signal.aborted) return
        switch (response.status) {
          case 204: setAccess('ready'); break
          case 401: setAccess('guest'); break
          case 403: setAccess('denied'); break
          default: setAccess('error')
        }
      } catch {
        if (!controller.signal.aborted) setAccess('error')
      }
    }

    function restore(event: PageTransitionEvent) {
      if (event.persisted) void checkAccess()
    }

    void checkAccess()
    window.addEventListener('pageshow', restore)
    return () => {
      active?.abort()
      window.removeEventListener('pageshow', restore)
    }
  }, [])

  if (access !== 'ready') {
    return (
      <section className="hero">
        <h1>Admin Console</h1>
        {access === 'loading' && <p role="status">Checking administrator access…</p>}
        {access === 'guest' && <p><a href="/sign-in">Sign in</a> to open the Admin Console.</p>}
        {access === 'denied' && <p role="alert">Only administrators can open the Admin Console.</p>}
        {access === 'error' && <p role="alert">The Admin Console is unavailable. Try again later.</p>}
      </section>
    )
  }

  return (
    <>
      <nav className="admin-nav" aria-label="Admin Console">
        <a href="/admin/overview" aria-current={page === 'overview' ? 'page' : undefined}>Overview</a>
        <a href="/admin/users" aria-current={page === 'users' ? 'page' : undefined}>Users</a>
        <a href="/admin/invitations" aria-current={page === 'invitations' ? 'page' : undefined}>Invitations</a>
        <a href="/admin/audit-logs" aria-current={page === 'audit' ? 'page' : undefined}>Audit Logs</a>
      </nav>
      {page === 'overview' ? (
        <section className="hero">
          <h1>Admin Console</h1>
          <p className="original-title">Manage member accounts and trial invitations, and review administrator activity.</p>
        </section>
      ) : children}
    </>
  )
}
