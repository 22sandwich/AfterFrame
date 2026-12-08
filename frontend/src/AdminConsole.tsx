import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import { AdminOverview } from './AdminOverview'

type Access = 'loading' | 'ready' | 'guest' | 'denied' | 'error'

export function AdminConsole({ page, children }: {
  page: 'overview' | 'invitations' | 'audit' | 'users' | 'catalog' | 'assets' | 'ai' | 'system' | 'settings'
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
        <a href="/admin/catalog/movies" aria-current={page === 'catalog' ? 'page' : undefined}>Catalog</a>
        <a href="/admin/assets" aria-current={page === 'assets' ? 'page' : undefined}>Assets</a>
        <a href="/admin/ai-usage" aria-current={page === 'ai' ? 'page' : undefined}>AI Usage</a>
        <a href="/admin/system" aria-current={page === 'system' ? 'page' : undefined}>System</a>
        <a href="/admin/settings" aria-current={page === 'settings' ? 'page' : undefined}>Settings</a>
        <a href="/admin/audit-logs" aria-current={page === 'audit' ? 'page' : undefined}>Audit Logs</a>
      </nav>
      {page === 'overview' ? <AdminOverview /> : children}
    </>
  )
}
