import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { useAdminRead } from './adminRead'
import { postIdentity, useIdentityAction, writeWithCsrf } from './identity'
import { useI18n } from './i18n'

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

function statusLabel(user: User, zh: boolean) {
  return user.status === 'ACTIVE' ? (zh ? '活跃' : 'Active') : (zh ? '已停用' : 'Disabled')
}

function quotaLabel(limit: number | null, zh: boolean) {
  if (limit === null) return zh ? '站点默认' : 'Site default'
  if (limit === 0) return zh ? '不限' : 'Unlimited'
  return zh ? `${limit} 次 / 天` : `${limit} / day`
}

export function AdminUsers({ params }: { params: URLSearchParams }) {
  const zh = useI18n().locale === 'zh-CN'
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
      <h1>{zh ? '用户管理' : 'Users'}</h1>
      <form className="audit-filters" method="get" action="/admin/users">
        <label>{zh ? '昵称、邮箱或账号 ID' : 'Display name, email, or account ID'}<input name="query" maxLength={254} defaultValue={query.get('query') ?? ''} /></label>
        <label><span id="user-status-label">{zh ? '状态' : 'Status'}</span>
          <select name="status" aria-labelledby="user-status-label" defaultValue={query.get('status') ?? ''}>
            <option value="">{zh ? '全部状态' : 'All statuses'}</option><option value="ACTIVE">{zh ? '活跃' : 'Active'}</option><option value="DISABLED">{zh ? '已停用' : 'Disabled'}</option>
          </select>
        </label>
        <button type="submit">{zh ? '搜索' : 'Search'}</button>
        {(query.has('query') || query.has('status')) && <a href="/admin/users">{zh ? '清除筛选' : 'Clear filters'}</a>}
      </form>
      {state.status === 'loading' && <p role="status">{zh ? '正在加载账号列表…' : 'Loading accounts…'}</p>}
      {state.status === 'invalid' && <p role="alert">{zh ? '请检查搜索条件后重试。' : 'Check your search and try again.'}</p>}
      {state.status === 'error' && <p role="alert">{zh ? '账号列表暂时无法加载。' : 'Accounts could not be loaded.'}</p>}
      {state.status === 'ready' && (
        <>
          {state.data.items.length === 0 ? <p>{zh ? '没有找到匹配的账号。' : 'No accounts match your search.'}</p> : (
            <div className="audit-table-scroll" tabIndex={0} role="region" aria-label={zh ? '账号目录' : 'Account directory'}>
              <table className="audit-table">
                <thead><tr><th scope="col">{zh ? '账号 ID' : 'Account ID'}</th><th scope="col">{zh ? '显示昵称' : 'Display name'}</th><th scope="col">{zh ? '邮箱' : 'Email'}</th><th scope="col">{zh ? '角色' : 'Role'}</th>
                  <th scope="col">{zh ? '状态' : 'Status'}</th><th scope="col">{zh ? 'AI 日限额' : 'AI daily quota'}</th><th scope="col">{zh ? '今日已用' : 'Used today'}</th></tr></thead>
                <tbody>{state.data.items.map(user => (
                  <tr key={user.id}>
                    <td>{user.id}</td>
                    <td><a href={`/admin/users/${user.id}`}>{user.displayName || '—'}</a></td>
                    <td><a href={`/admin/users/${user.id}`}>{user.email}</a></td>
                    <td>{user.role === 'ADMIN' ? (zh ? '管理员' : 'Administrator') : (zh ? '成员' : 'Member')}</td><td>{statusLabel(user, zh)}</td>
                    <td>{quotaLabel(user.aiDailyLimit, zh)}</td><td>{user.aiRequestsToday}</td>
                  </tr>
                ))}</tbody>
              </table>
            </div>
          )}
          {(query.has('beforeId') || state.data.nextBeforeId !== null) && (
            <nav className="pagination" aria-label={zh ? '账号分页' : 'Account pages'}>
              {query.has('beforeId') && <a href={pageLink(null)}>{zh ? '最新账号' : 'Newest accounts'}</a>}
              {state.data.nextBeforeId !== null && <a href={pageLink(state.data.nextBeforeId)}>{zh ? '更早账号' : 'Older accounts'}</a>}
            </nav>
          )}
        </>
      )}
    </section>
  )
}

function UserAiQuotaForm({ user, onSaved, zh }: { user: User; onSaved: (updated: User) => void; zh: boolean }) {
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
      setSavedNotice(zh ? `已保存 AI 限额：${quotaLabel(updated.aiDailyLimit, true)}。` : `Saved AI quota: ${quotaLabel(updated.aiDailyLimit, false)}.`)
    })
  }

  return (
    <section className="catalog-section" aria-labelledby="user-ai-quota-heading">
      <h2 id="user-ai-quota-heading">{zh ? 'AI 每日限额' : 'AI daily quota'}</h2>
      <p className="catalog-page-summary">
        {zh
          ? '覆盖该账号的全局每日 AI 请求上限（按 UTC 日计），全局月度预算依然生效。'
          : 'Overrides the global daily AI request limit for this account (UTC day). Global monthly budget still applies.'}
      </p>
      <form className="account-form" onSubmit={submit}>
        <label>
          <span>{zh ? '限额模式' : 'Quota mode'}</span>
          <select value={mode} disabled={pending} onChange={event => setMode(event.currentTarget.value as QuotaMode)}>
            <option value="default">{zh ? '使用站点默认' : 'Use site default'}</option>
            <option value="unlimited">{zh ? '不限（0）' : 'Unlimited (0)'}</option>
            <option value="custom">{zh ? '自定义每日限额' : 'Custom daily limit'}</option>
          </select>
        </label>
        {mode === 'custom' && (
          <label>
            <span>{zh ? '每日请求次数（1–10,000）' : 'Daily requests (1–10,000)'}</span>
            <input type="number" min={1} max={10000} step={1} required disabled={pending}
              value={customValue} onChange={event => setCustomValue(event.currentTarget.value)} />
          </label>
        )}
        <button disabled={pending}>{pending ? (zh ? '正在保存…' : 'Saving…') : (zh ? '保存 AI 限额' : 'Save AI quota')}</button>
        {savedNotice && <p role="status">{savedNotice}</p>}
        {error && <p role="alert">{error}</p>}
      </form>
    </section>
  )
}

function UserInvitePermissionForm({ user, onSaved, zh }: { user: User; onSaved: (updated: User) => void; zh: boolean }) {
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
        ? (zh
            ? `已开启邀请码权限（${updated.invitationLimit === 0 ? '不限数量' : `上限 ${updated.invitationLimit} 个`}）。`
            : `Invitation permission enabled (${updated.invitationLimit === 0 ? 'unlimited' : `up to ${updated.invitationLimit} active/used codes`}).`)
        : (zh ? '已收回邀请码生成权限。' : 'Invitation permission revoked.'))
    })
  }

  return (
    <section className="catalog-section" aria-labelledby="user-invite-perm-heading">
      <h2 id="user-invite-perm-heading">{zh ? '邀请码生成权限' : 'Invitation permission'}</h2>
      <p className="catalog-page-summary">
        {zh
          ? '允许该成员在「好友」页面生成单次使用的邀请码；管理员可在邀请码管理页查看发出人并随时作废。'
          : 'Allow this member to generate single-use invitation codes from their Friends page. Administrators can see and revoke any issued code.'}
      </p>
      <form className="account-form" onSubmit={submit}>
        <label className="affinity-toggle">
          <input type="checkbox" checked={canIssue} disabled={pending}
            onChange={event => setCanIssue(event.currentTarget.checked)} />
          <span><strong>{zh ? '允许生成邀请码' : 'Allow generating invitation codes'}</strong></span>
        </label>
        <label>
          <span>{zh ? '邀请码数量上限（0 = 不限，1–100）' : 'Invitation code limit (0 = unlimited, 1–100)'}</span>
          <input type="number" min={0} max={100} step={1} required disabled={pending}
            value={limitValue} onChange={event => setLimitValue(event.currentTarget.value)} />
        </label>
        <button disabled={pending}>{pending ? (zh ? '正在保存…' : 'Saving…') : (zh ? '保存邀请码权限' : 'Save invitation permission')}</button>
        {savedNotice && <p role="status">{savedNotice}</p>}
        {error && <p role="alert">{error}</p>}
      </form>
    </section>
  )
}

export function AdminUserDetails({ id }: { id: string }) {
  const zh = useI18n().locale === 'zh-CN'
  const state = useAdminRead<User>('/api/admin/users/' + id)
  const [override, setOverride] = useState<User | null>(null)
  const [confirming, setConfirming] = useState(false)
  const user = override ?? (state.status === 'ready' ? state.data : null)
  const disabling = user?.status === 'ACTIVE'
  const operation = disabling ? (zh ? '停用账号' : 'Disable account') : (zh ? '恢复账号' : 'Restore account')

  return (
    <section className="hero">
      <h1>{zh ? '用户详情' : 'User details'}</h1>
      <p><a href="/admin/users">{zh ? '返回用户列表' : 'Back to users'}</a></p>
      {state.status === 'loading' && <p role="status">{zh ? '正在加载账号…' : 'Loading account…'}</p>}
      {state.status === 'missing' && <p role="alert">{zh ? '未找到该账号。' : 'This account could not be found.'}</p>}
      {(state.status === 'invalid' || state.status === 'error') && <p role="alert">{zh ? '账号详情暂时无法加载。' : 'This account could not be loaded.'}</p>}
      {user && (
        <>
          <dl className="admin-user-details">
            <div><dt>{zh ? '账号 ID' : 'Account ID'}</dt><dd>{user.id}</dd></div>
            <div><dt>{zh ? '显示昵称' : 'Display name'}</dt><dd>{user.displayName || '—'}</dd></div>
            <div><dt>{zh ? '邮箱' : 'Email'}</dt><dd>{user.email}</dd></div>
            <div><dt>{zh ? '角色' : 'Role'}</dt><dd>{user.role === 'ADMIN' ? (zh ? '管理员' : 'Administrator') : (zh ? '成员' : 'Member')}</dd></div>
            <div><dt>{zh ? '状态' : 'Status'}</dt><dd>{statusLabel(user, zh)}</dd></div>
            <div><dt>{zh ? 'AI 日限额' : 'AI daily quota'}</dt><dd>{quotaLabel(user.aiDailyLimit, zh)}</dd></div>
            <div><dt>{zh ? '今日 AI 请求数 (UTC)' : 'AI requests today (UTC)'}</dt><dd>{user.aiRequestsToday}</dd></div>
            <div>
              <dt>{zh ? '邀请码权限' : 'Invitation permission'}</dt>
              <dd>
                {user.role === 'ADMIN'
                  ? (zh ? '管理员（默认拥有）' : 'Administrator (always enabled)')
                  : user.canIssueInvitations
                    ? (zh ? `已开启（${user.invitationLimit === 0 ? '不限' : `上限 ${user.invitationLimit} 个`}）` : `Enabled (${user.invitationLimit === 0 ? 'Unlimited' : `Limit: ${user.invitationLimit}`})`)
                    : (zh ? '未开启' : 'Disabled')}
              </dd>
            </div>
            <div><dt>{zh ? '注册时间 (UTC)' : 'Registered (UTC)'}</dt><dd>{dateTime.format(new Date(user.createdAt))}</dd></div>
            <div><dt>{zh ? '邮箱验证时间 (UTC)' : 'Email verified (UTC)'}</dt><dd>{dateTime.format(new Date(user.emailVerifiedAt))}</dd></div>
          </dl>
          <UserAiQuotaForm user={user} onSaved={setOverride} zh={zh} />
          {user.role === 'MEMBER' && <UserInvitePermissionForm user={user} onSaved={setOverride} zh={zh} />}
          {user.role === 'MEMBER' && (
            <section className="catalog-section">
              <button type="button" onClick={() => setConfirming(true)}>{operation}</button>
              {confirming && (
                <AdminActionConfirmation action={disabling ? 'DISABLE_MEMBER' : 'RESTORE_MEMBER'} targetId={user.id}
                  title={operation + (zh ? '？' : '?')}
                  description={disabling
                    ? (zh ? `${user.email} 将被强制退出登录，所有未使用的重置密码链接将失效。` : `${user.email} will be signed out. Any pending password reset link will expire.`)
                    : (zh ? `${user.email} 将恢复正常登录权限。` : `${user.email} will be able to sign in again.`)}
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
