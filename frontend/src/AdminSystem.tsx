import { useState } from 'react'
import type { FormEvent } from 'react'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { useAdminRead } from './adminRead'
import { field, writeWithCsrf } from './identity'

const api = '/api/admin/system'
const probeLabels = { UP: 'Healthy', DOWN: 'Unhealthy', UNKNOWN: 'Unknown' }
const mailLabels = { DISABLED: 'Disabled', UNKNOWN: 'Unknown', ACCEPTED: 'Accepted by transport', FAILED: 'Send failed', STALE: 'Stale' }
const transportLabels = { NONE: 'Not configured', RESEND: 'Resend', SMTP: 'SMTP', OTHER: 'Configured adapter' }
const sources = {
  RAILWAY_VOLUME_BACKUP: 'Railway volume backup',
  POSTGRES_LOGICAL_BACKUP: 'PostgreSQL logical backup',
  ISOLATED_POSTGRES_RESTORE: 'Isolated PostgreSQL restore drill',
}
const evidenceLabels = { RECENT: 'Recent', FAILED: 'Failed', STALE: 'Stale', UNKNOWN: 'Unknown' }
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
  const status = useAdminRead<Summary>(api)
  return (
    <section className="hero admin-overview">
      <h1>System</h1>
      {status.status === 'loading' && <p role="status">Checking system status…</p>}
      {status.status !== 'ready' && status.status !== 'loading' && (
        <p role="alert">System status is unavailable. Try again later.</p>
      )}
      {status.status === 'ready' && <SystemSummary data={status.data} />}
    </section>
  )
}

function SystemSummary({ data }: { data: Summary }) {
  return (
    <>
      <p>Checked <Time value={data.checkedAt} /> · <a href="/admin/system">Refresh</a></p>
      <h2>Health</h2>
      <dl className="overview-totals">
        <div><dt>Application</dt><dd>{probeLabels[data.application]}</dd></div>
        <div><dt>Database</dt><dd>{probeLabels[data.database]}</dd></div>
      </dl>
      <h2>Account email</h2>
      <p>Transport · {transportLabels[data.mail.transport]}. Status reflects recent send attempts.</p>
      <dl className="overview-totals">
        <MailStatus label="Registration verification" mail={data.mail.registration} />
        <MailStatus label="Password reset" mail={data.mail.passwordReset} />
      </dl>
      <h2>Backup and recovery</h2>
      <p>Evidence is recorded by administrators. Review recovery using a separate database.</p>
      <div className="overview-totals">
        <EvidenceSummary label="Latest backup evidence" item={data.backup} />
        <EvidenceSummary label="Latest isolated restore drill" item={data.restore} />
      </div>
      <EvidenceForm />
    </>
  )
}

function MailStatus({ label, mail }: { label: string; mail: MailResult }) {
  return (
    <div>
      <dt>{label}</dt><dd>{mailLabels[mail.status]}</dd>
      {mail.observedAt && <dd><Time value={mail.observedAt} />
        {mail.status === 'STALE' && mail.lastResult && ' · ' + mailLabels[mail.lastResult]}</dd>}
    </div>
  )
}

function EvidenceSummary({ label, item }: { label: string; item: Evidence }) {
  return (
    <section>
      <h3>{label}</h3>
      <p>{evidenceLabels[item.status]}</p>
      {item.source && item.observedAt && item.ageSeconds !== null && (
        <p>{sources[item.source]} · {item.succeeded ? 'Passed' : 'Failed'} · <Time value={item.observedAt} /> ({age(item.ageSeconds)})</p>
      )}
      <p>Stale after {item.staleAfterHours === 48 ? '48 hours' : '30 days'}.</p>
    </section>
  )
}

function EvidenceForm() {
  const [pending, setPending] = useState<{ source: Source; observedAt: string; succeeded: boolean }>()
  const [error, setError] = useState('')

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const observed = new Date(field(form, 'observedAt'))
    if (!Number.isFinite(observed.getTime()) || observed.getTime() > Date.now()) {
      setError('Enter a valid observation time in the past.')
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
      <h3>Record evidence</h3>
      <label>Source <select name="source" required defaultValue="">
        <option value="" disabled>Choose a source</option>
        {Object.entries(sources).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
      </select></label>
      <label>Observed at (local time) <input name="observedAt" type="datetime-local" required /></label>
      <label>Result <select name="result" required defaultValue="">
        <option value="" disabled>Choose a result</option>
        <option value="passed">Passed</option><option value="failed">Failed</option>
      </select></label>
      <button type="submit">Review evidence</button>
      {error && <p role="alert">{error}</p>}
      {pending && <AdminActionConfirmation action="RECORD_RECOVERY_EVIDENCE"
        targetId={pending.source === 'ISOLATED_POSTGRES_RESTORE' ? 2 : 1} title="Record recovery evidence?"
        description={sources[pending.source] + ' · ' + (pending.succeeded ? 'Passed' : 'Failed') + ' · '
          + new Date(pending.observedAt).toLocaleString()}
        onClose={() => setPending(undefined)} onConfirm={async token => {
          await writeWithCsrf(api + '/recovery-evidence', 'POST', { ...pending, token })
          window.location.reload()
        }} />}
    </form>
  )
}
