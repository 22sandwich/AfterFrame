import { useEffect, useState } from 'react'
import { useI18n } from './i18n'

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
const actionsZh: Record<keyof typeof actions, string> = {
  ISSUE_INVITATION: '生成邀请码',
  REVOKE_INVITATION: '作废邀请码',
  DISABLE_MEMBER: '停用成员',
  RESTORE_MEMBER: '恢复成员',
  APPLY_CATALOG_IMPORT: '批准 Wikidata 导入',
  RECORD_CATALOG_ASSET: '登记素材来源',
  APPROVE_CATALOG_ASSET: '批准素材版权',
  WITHDRAW_CATALOG_ASSET: '撤回素材',
  CHANGE_SITE_SETTINGS: '修改站点设置',
  RECORD_RECOVERY_EVIDENCE: '记录恢复演练凭证',
  CHANGE_AI_POLICY: '修改 AI 策略',
  EDIT_MOVIE: '编辑电影',
  EDIT_DIRECTOR: '编辑导演',
}
const targets: Record<string, string> = { USER: 'User', INVITATION: 'Invitation', MOVIE: 'Film', DIRECTOR: 'Director' }
const targetsZh: Record<string, string> = { USER: '用户', INVITATION: '邀请码', MOVIE: '电影', DIRECTOR: '导演' }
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
  const zh = useI18n().locale === 'zh-CN'
  const actionMap = zh ? actionsZh : actions
  const targetMap = zh ? targetsZh : targets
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
      <h1>{zh ? '审计日志' : 'Audit Logs'}</h1>
      <form className="audit-filters" method="get" action="/admin/audit-logs">
        <label><span id="audit-action-label">{zh ? '操作类型' : 'Action'}</span>
          <select aria-labelledby="audit-action-label" name="action" defaultValue={query.get('action') ?? ''}>
          <option value="">{zh ? '全部操作' : 'All actions'}</option>
          {Object.entries(actionMap).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select></label>
        <label>{zh ? '管理员 ID' : 'Administrator ID'}<input name="actorId" inputMode="numeric" pattern="[1-9][0-9]*" defaultValue={query.get('actorId') ?? ''} /></label>
        <label>{zh ? '起始日期 (UTC)' : 'From (UTC)'}<input name="from" type="date" defaultValue={query.get('from') ?? ''} /></label>
        <label>{zh ? '截止日期 (UTC)' : 'Through (UTC)'}<input name="to" type="date" defaultValue={query.get('to') ?? ''} /></label>
        <button type="submit">{zh ? '应用筛选' : 'Apply filters'}</button>
      </form>
      {state.status === 'loading' && <p role="status">{zh ? '正在加载审计日志…' : 'Loading audit logs…'}</p>}
      {state.status === 'invalid' && <p role="alert">{zh ? '请检查筛选条件后重试。' : 'Check your filters and try again.'}</p>}
      {state.status === 'error' && <p role="alert">{zh ? '审计日志暂时无法加载。' : 'Audit logs could not be loaded.'}</p>}
      {state.status === 'ready' && (
        <>
          {state.page.items.length === 0 ? <p>{zh ? '没有符合筛选条件的审计记录。' : 'No audit events match these filters.'}</p> : (
            <div className="audit-table-scroll" tabIndex={0} role="region" aria-label={zh ? '管理员操作记录' : 'Administrator activity'}>
              <table className="audit-table">
                <thead><tr><th scope="col">{zh ? '时间 (UTC)' : 'Time (UTC)'}</th><th scope="col">{zh ? '管理员 ID' : 'Administrator ID'}</th>
                  <th scope="col">{zh ? '操作' : 'Action'}</th><th scope="col">{zh ? '对象' : 'Target'}</th><th scope="col">{zh ? '结果' : 'Result'}</th>
                  <th scope="col">{zh ? '请求 ID' : 'Request ID'}</th></tr></thead>
                <tbody>{state.page.items.map(entry => (
                  <tr key={entry.id}>
                    <td><time dateTime={entry.occurredAt}>{timeFormat.format(new Date(entry.occurredAt))}</time></td>
                    <td>{entry.actorId}</td>
                    <td>{actionMap[entry.action] ?? entry.action}</td>
                    <td>{targetMap[entry.targetType] ?? entry.targetType} {entry.targetId}</td>
                    <td>{entry.result === 'SUCCEEDED' ? (zh ? '成功' : 'Succeeded') : (zh ? '拒绝' : 'Rejected')}</td>
                    <td>{entry.requestId}</td>
                  </tr>
                ))}</tbody>
              </table>
            </div>
          )}
          {(query.has('beforeId') || state.page.nextBeforeId !== null) && (
            <nav className="pagination" aria-label={zh ? '审计日志分页' : 'Audit log pages'}>
              {query.has('beforeId') && <a href={pageLink(null)}>{zh ? '最新记录' : 'Newest events'}</a>}
              {state.page.nextBeforeId !== null && <a href={pageLink(state.page.nextBeforeId)}>{zh ? '更早记录' : 'Older events'}</a>}
            </nav>
          )}
        </>
      )}
    </section>
  )
}
