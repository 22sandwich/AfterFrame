import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { field, postIdentity, useIdentityAction } from './identity'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { useI18n } from './i18n'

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
const labelsZh = { ACTIVE: '有效', REDEEMED: '已使用', REVOKED: '已作废', EXPIRED: '已过期' }

export function AdminInvitations({ beforeId }: { beforeId: string | null }) {
  const zh = useI18n().locale === 'zh-CN'
  const statusLabels = zh ? labelsZh : labels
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
      <h1>{zh ? '邀请码管理' : 'Invitations'}</h1>
      {list.status === 'loading' && <p role="status">{zh ? '正在加载邀请码…' : 'Loading invitations…'}</p>}
      {list.status === 'guest' && <p><a href="/sign-in">{zh ? '登录' : 'Sign in'}</a>{zh ? '后即可管理邀请码。' : ' to manage invitations.'}</p>}
      {list.status === 'denied' && <p role="alert">{zh ? '仅管理员可以管理邀请码。' : 'Only administrators can manage invitations.'}</p>}
      {list.status === 'error' && <p role="alert">{zh ? '邀请码列表暂时无法加载。' : 'Invitations could not be loaded.'}</p>}
      {list.status === 'ready' && (
        <>
          <form className="account-form" onSubmit={create}>
            <label>{zh ? '有效时长（小时）' : 'Expires in hours'}<input name="hours" type="number" defaultValue="24" min="1" max="2147483647" required /></label>
            <button disabled={pending}>{zh ? '生成邀请码' : 'Create invitation'}</button>
            {error && <p role="alert">{error}</p>}
          </form>
          {issued && (
            <section className="account-form" aria-label={zh ? '新生成的邀请码' : 'New invitation'}>
              <p role="status">{zh ? '请立即复制此邀请码，关闭后不会再次显示。' : 'Copy this code now. It is shown only when the invitation is created.'}</p>
              <label>{zh ? '邀请码' : 'Invitation code'}<input readOnly value={issued.code} onFocus={event => event.currentTarget.select()} /></label>
              <p>{zh ? '到期时间：' : 'Expires '}{new Date(issued.expiresAt).toLocaleString()}</p>
              <button className="text-button" type="button" onClick={() => setIssued(null)}>{zh ? '隐藏邀请码' : 'Hide code'}</button>
            </section>
          )}
          <section className="invitation-list" aria-label={zh ? '邀请码历史' : 'Invitation history'}>
            <h2>{zh ? '邀请码历史' : 'Invitation history'}</h2>
            {list.page.items.length === 0 && <p>{zh ? '当前页没有邀请码。' : 'No invitations on this page.'}</p>}
            <ul>
              {list.page.items.map(item => (
                <li key={item.id}>
                  <div>
                    <strong>{zh ? `邀请码 #${item.id}` : `Invitation ${item.id}`}</strong>
                    <p>
                      {zh ? '发出人：' : 'Issued by '}
                      <a href={`/admin/users/${item.creatorId}`}>{item.creatorDisplayName || item.creatorEmail}</a>
                      {' '}({item.creatorRole === 'ADMIN' ? (zh ? '管理员' : 'Admin') : (zh ? '成员' : 'Member')})
                      {' · '}{zh ? '创建时间：' : 'Created '}{new Date(item.createdAt).toLocaleString()}
                      {' · '}{zh ? '到期时间：' : 'Expires '}{new Date(item.expiresAt).toLocaleString()}
                    </p>
                  </div>
                  <span>{statusLabels[item.status]}</span>
                  {item.status === 'ACTIVE' && (
                    <button className="text-button" type="button" disabled={pending} onClick={() => setRevokeId(item.id)}>
                      {zh ? '作废' : 'Revoke'}<span className="screen-reader-only"> {zh ? `邀请码 ${item.id}` : `invitation ${item.id}`}</span>
                    </button>
                  )}
                </li>
              ))}
            </ul>
            {(beforeId || list.page.nextBeforeId) && (
              <nav className="pagination" aria-label={zh ? '邀请码分页' : 'Invitation pages'}>
                {beforeId && <a href="/admin/invitations">{zh ? '最新邀请码' : 'Newest invitations'}</a>}
                {list.page.nextBeforeId && <a href={`?beforeId=${list.page.nextBeforeId}`}>{zh ? '更早邀请码' : 'Older invitations'}</a>}
              </nav>
            )}
          </section>
        </>
      )}
      {revokeId !== null && (
        <AdminActionConfirmation action="REVOKE_INVITATION" targetId={revokeId}
          title={zh ? `作废邀请码 #${revokeId}？` : `Revoke invitation ${revokeId}?`}
          description={zh ? '此邀请码将无法再用于注册新账号。' : 'This invitation code will no longer work.'}
          onConfirm={token => revoke(revokeId, token)} onClose={() => setRevokeId(null)} />
      )}
    </section>
  )
}
