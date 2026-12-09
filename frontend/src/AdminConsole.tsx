import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import { AdminOverview } from './AdminOverview'
import { useI18n } from './i18n'

type Access = 'loading' | 'ready' | 'guest' | 'denied' | 'error'

export function AdminConsole({ page, children }: {
  page: 'overview' | 'invitations' | 'audit' | 'users' | 'catalog' | 'assets' | 'ai' | 'system' | 'settings'
  children?: ReactNode
}) {
  const zh = useI18n().locale === 'zh-CN'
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
        <h1>{zh ? '管理后台' : 'Admin Console'}</h1>
        {access === 'loading' && <p role="status">{zh ? '正在验证管理员权限…' : 'Checking administrator access…'}</p>}
        {access === 'guest' && <p><a href="/sign-in">{zh ? '登录' : 'Sign in'}</a>{zh ? '后即可进入管理后台。' : ' to open the Admin Console.'}</p>}
        {access === 'denied' && <p role="alert">{zh ? '仅管理员可以进入管理后台。' : 'Only administrators can open the Admin Console.'}</p>}
        {access === 'error' && <p role="alert">{zh ? '管理后台暂时不可用，请稍后再试。' : 'The Admin Console is unavailable. Try again later.'}</p>}
      </section>
    )
  }

  return (
    <>
      <nav className="admin-nav" aria-label={zh ? '管理后台' : 'Admin Console'}>
        <a href="/admin/overview" aria-current={page === 'overview' ? 'page' : undefined}>{zh ? '概览' : 'Overview'}</a>
        <a href="/admin/users" aria-current={page === 'users' ? 'page' : undefined}>{zh ? '用户' : 'Users'}</a>
        <a href="/admin/invitations" aria-current={page === 'invitations' ? 'page' : undefined}>{zh ? '邀请码' : 'Invitations'}</a>
        <a href="/admin/catalog/movies" aria-current={page === 'catalog' ? 'page' : undefined}>{zh ? '片库' : 'Catalog'}</a>
        <a href="/admin/assets" aria-current={page === 'assets' ? 'page' : undefined}>{zh ? '素材' : 'Assets'}</a>
        <a href="/admin/ai-usage" aria-current={page === 'ai' ? 'page' : undefined}>{zh ? 'AI 用量' : 'AI Usage'}</a>
        <a href="/admin/system" aria-current={page === 'system' ? 'page' : undefined}>{zh ? '系统' : 'System'}</a>
        <a href="/admin/settings" aria-current={page === 'settings' ? 'page' : undefined}>{zh ? '设置' : 'Settings'}</a>
        <a href="/admin/audit-logs" aria-current={page === 'audit' ? 'page' : undefined}>{zh ? '审计日志' : 'Audit Logs'}</a>
      </nav>
      {page === 'overview' ? <AdminOverview /> : children}
    </>
  )
}
