import { useState } from 'react'
import type { FormEvent } from 'react'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { useAdminRead } from './adminRead'
import { field, writeWithCsrf } from './identity'
import { useI18n } from './i18n'

const api = '/api/admin/system'
const probeLabels = { UP: 'Healthy', DOWN: 'Unhealthy', UNKNOWN: 'Unknown' }
const probeLabelsZh = { UP: '正常', DOWN: '异常', UNKNOWN: '未知' }
const mailLabels = { DISABLED: 'Disabled', UNKNOWN: 'Unknown', ACCEPTED: 'Accepted by transport', FAILED: 'Send failed', STALE: 'Stale' }
const mailLabelsZh = { DISABLED: '已禁用', UNKNOWN: '未知', ACCEPTED: '已由邮件通道受理', FAILED: '发送失败', STALE: '已过期' }
const transportLabels = { NONE: 'Not configured', RESEND: 'Resend', SMTP: 'SMTP', OTHER: 'Configured adapter' }
const transportLabelsZh = { NONE: '未配置', RESEND: 'Resend', SMTP: 'SMTP', OTHER: '已配置通道' }
const sources = {
  RAILWAY_VOLUME_BACKUP: 'Railway volume backup',
  POSTGRES_LOGICAL_BACKUP: 'PostgreSQL logical backup',
  ISOLATED_POSTGRES_RESTORE: 'Isolated PostgreSQL restore drill',
}
const sourcesZh: Record<keyof typeof sources, string> = {
  RAILWAY_VOLUME_BACKUP: 'Railway 卷备份',
  POSTGRES_LOGICAL_BACKUP: 'PostgreSQL 逻辑备份',
  ISOLATED_POSTGRES_RESTORE: '独立 PostgreSQL 恢复演练',
}
const evidenceLabels = { RECENT: 'Recent', FAILED: 'Failed', STALE: 'Stale', UNKNOWN: 'Unknown' }
const evidenceLabelsZh = { RECENT: '近期有效', FAILED: '失败', STALE: '已过期', UNKNOWN: '未知' }
type Source = keyof typeof sources
type MailResult = {
  status: keyof typeof mailLabels
  lastResult: 'ACCEPTED' | 'FAILED' | null
  observedAt: string | null
}
type Evidence = {
  status: keyof typeof evidenceLabels
  source: Source | null
  observedAt: string | null
  recordedAt: string | null
  succeeded: boolean | null
  ageSeconds: number | null
  staleAfterHours: number
}
type Summary = {
  checkedAt: string
  application: keyof typeof probeLabels
  database: keyof typeof probeLabels
  mail: { transport: keyof typeof transportLabels; registration: MailResult; passwordReset: MailResult }
  backup: Evidence
  restore: Evidence
}

const relative = new Intl.RelativeTimeFormat('en', { numeric: 'always' })

function age(seconds: number) {
  if (seconds >= 86400) return relative.format(-Math.floor(seconds / 86400), 'day')
  if (seconds >= 3600) return relative.format(-Math.floor(seconds / 3600), 'hour')
  if (seconds >= 60) return relative.format(-Math.floor(seconds / 60), 'minute')
  return 'less than a minute ago'
}

function Time({ value }: { value: string }) {
  return <time dateTime={value}>{new Date(value).toLocaleString()}</time>
}

export function AdminSystem() {
  const zh = useI18n().locale === 'zh-CN'
  const status = useAdminRead<Summary>(api)
  return (
    <section className="hero admin-overview">
      <h1>{zh ? '系统状态' : 'System'}</h1>
      {status.status === 'loading' && <p role="status">{zh ? '正在检查系统状态…' : 'Checking system status…'}</p>}
      {status.status !== 'ready' && status.status !== 'loading' && (
        <p role="alert">{zh ? '系统状态暂时不可用，请稍后再试。' : 'System status is unavailable. Try again later.'}</p>
      )}
      {status.status === 'ready' && <SystemSummary data={status.data} zh={zh} />}
    </section>
  )
}

function SystemSummary({ data, zh }: { data: Summary; zh: boolean }) {
  const probes = zh ? probeLabelsZh : probeLabels
  const transports = zh ? transportLabelsZh : transportLabels
  return (
    <>
      <p>{zh ? '检查时间：' : 'Checked '}<Time value={data.checkedAt} /> · <a href="/admin/system">{zh ? '刷新' : 'Refresh'}</a></p>
      <h2>{zh ? '健康检查' : 'Health'}</h2>
      <dl className="overview-totals">
        <div><dt>{zh ? '应用服务' : 'Application'}</dt><dd>{probes[data.application]}</dd></div>
        <div><dt>{zh ? '数据库' : 'Database'}</dt><dd>{probes[data.database]}</dd></div>
      </dl>
      <h2>{zh ? '账号邮件' : 'Account email'}</h2>
      <p>{zh ? `邮件通道 · ${transports[data.mail.transport]}。状态反映最近的发送尝试。` : `Transport · ${transports[data.mail.transport]}. Status reflects recent send attempts.`}</p>
      <dl className="overview-totals">
        <MailStatus label={zh ? '注册验证邮件' : 'Registration verification'} mail={data.mail.registration} zh={zh} />
        <MailStatus label={zh ? '密码重置邮件' : 'Password reset'} mail={data.mail.passwordReset} zh={zh} />
      </dl>
      <h2>{zh ? '备份与恢复' : 'Backup and recovery'}</h2>
      <p>{zh ? '恢复演练凭证由管理员登记，请在独立数据库上进行恢复验证。' : 'Evidence is recorded by administrators. Review recovery using a separate database.'}</p>
      <div className="overview-totals">
        <EvidenceSummary label={zh ? '最新备份凭证' : 'Latest backup evidence'} item={data.backup} zh={zh} />
        <EvidenceSummary label={zh ? '最新独立恢复演练' : 'Latest isolated restore drill'} item={data.restore} zh={zh} />
      </div>
      <EvidenceForm zh={zh} />
    </>
  )
}

function MailStatus({ label, mail, zh }: { label: string; mail: MailResult; zh: boolean }) {
  const mLabels = zh ? mailLabelsZh : mailLabels
  return (
    <div>
      <dt>{label}</dt><dd>{mLabels[mail.status]}</dd>
      {mail.observedAt && <dd><Time value={mail.observedAt} />
        {mail.status === 'STALE' && mail.lastResult && ' · ' + mLabels[mail.lastResult]}</dd>}
    </div>
  )
}

function EvidenceSummary({ label, item, zh }: { label: string; item: Evidence; zh: boolean }) {
  const eLabels = zh ? evidenceLabelsZh : evidenceLabels
  const srcLabels = zh ? sourcesZh : sources
  return (
    <section>
      <h3>{label}</h3>
      <p>{eLabels[item.status]}</p>
      {item.source && item.observedAt && item.ageSeconds !== null && (
        <p>{srcLabels[item.source]} · {item.succeeded ? (zh ? '通过' : 'Passed') : (zh ? '失败' : 'Failed')} · <Time value={item.observedAt} /> ({age(item.ageSeconds)})</p>
      )}
      <p>{zh ? `过期周期：${item.staleAfterHours === 48 ? '48 小时' : '30 天'}。` : `Stale after ${item.staleAfterHours === 48 ? '48 hours' : '30 days'}.`}</p>
    </section>
  )
}

function EvidenceForm({ zh }: { zh: boolean }) {
  const srcLabels = zh ? sourcesZh : sources
  const [pending, setPending] = useState<{ source: Source; observedAt: string; succeeded: boolean }>()
  const [error, setError] = useState('')

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const observed = new Date(field(form, 'observedAt'))
    if (!Number.isFinite(observed.getTime()) || observed.getTime() > Date.now()) {
      setError(zh ? '请输入一个早于当前时间的有效观测时间。' : 'Enter a valid observation time in the past.')
      return
    }
    setError('')
    setPending({
      source: field(form, 'source') as Source,
      observedAt: observed.toISOString(),
      succeeded: field(form, 'result') === 'passed',
    })
  }

  return (
    <form className="account-form" onSubmit={submit}>
      <h3>{zh ? '登记凭证' : 'Record evidence'}</h3>
      <label>{zh ? '来源' : 'Source'} <select name="source" required defaultValue="">
        <option value="" disabled>{zh ? '选择来源' : 'Choose a source'}</option>
        {Object.entries(srcLabels).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
      </select></label>
      <label>{zh ? '观测时间（本地时间）' : 'Observed at (local time)'} <input name="observedAt" type="datetime-local" required /></label>
      <label>{zh ? '结果' : 'Result'} <select name="result" required defaultValue="">
        <option value="" disabled>{zh ? '选择结果' : 'Choose a result'}</option>
        <option value="passed">{zh ? '通过' : 'Passed'}</option><option value="failed">{zh ? '失败' : 'Failed'}</option>
      </select></label>
      <button type="submit">{zh ? '预览凭证' : 'Review evidence'}</button>
      {error && <p role="alert">{error}</p>}
      {pending && <AdminActionConfirmation action="RECORD_RECOVERY_EVIDENCE"
        targetId={pending.source === 'ISOLATED_POSTGRES_RESTORE' ? 2 : 1} title={zh ? '登记恢复凭证？' : 'Record recovery evidence?'}
        description={srcLabels[pending.source] + ' · ' + (pending.succeeded ? (zh ? '通过' : 'Passed') : (zh ? '失败' : 'Failed')) + ' · '
          + new Date(pending.observedAt).toLocaleString()}
        onClose={() => setPending(undefined)} onConfirm={async token => {
          await writeWithCsrf(api + '/recovery-evidence', 'POST', { ...pending, token })
          window.location.reload()
        }} />}
    </form>
  )
}
