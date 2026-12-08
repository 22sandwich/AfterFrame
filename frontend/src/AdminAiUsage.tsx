import { useState } from 'react'
import type { FormEvent } from 'react'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { useAdminRead } from './adminRead'
import { field, writeWithCsrf } from './identity'

const endpoint = '/api/admin/ai-usage'
const integer = new Intl.NumberFormat('en-US')
const estimate = new Intl.NumberFormat('en-US', {
  style: 'currency', currency: 'USD', maximumFractionDigits: 6,
})
type Policy = { revision: number; liveEnabled: boolean; dailyLimit: number | null; monthlyBudgetCents: number }
type Summary = {
  providerConfigured: boolean
  policyWritesEnabled: boolean
  model: string
  rateVersion: string
  defaultDailyLimit: number
  policy: Policy
  totals: {
    today: number; requests: number; succeeded: number; unsupported: number; providerRejected: number
    errors: number; timedOut: number; pending: number; unknownUsage: number
    knownInputTokens: number; knownOutputTokens: number; estimatedNanoUsd: number; reservedNanoUsd: number
  }
}

export function AdminAiUsage() {
  const state = useAdminRead<Summary>(endpoint)
  return (
    <section className="hero admin-overview">
      <h1>AI Usage</h1>
      {state.status === 'loading' && <p role="status">Loading model usage…</p>}
      {state.status !== 'ready' && state.status !== 'loading' && <p role="alert">AI usage could not be loaded.</p>}
      {state.status === 'ready' && <UsageBreakdown summary={state.data} />}
    </section>
  )
}

function UsageBreakdown({ summary }: { summary: Summary }) {
  const { policy, totals } = summary
  const limit = policy.dailyLimit ?? summary.defaultDailyLimit
  const unknown = totals.unknownUsage > 0
  const amount = totals.estimatedNanoUsd / 1e9
  const held = totals.reservedNanoUsd / 1e9
  return (
    <>
      <h2>Requests</h2>
      <p>UTC month to date. Counts cover live requests recorded by AfterFrame.</p>
      <dl className="overview-totals">
        <div><dt>Today</dt><dd>{integer.format(totals.today)}</dd></div>
        <div><dt>This month</dt><dd>{integer.format(totals.requests)}</dd></div>
        <div><dt>Successful</dt><dd>{integer.format(totals.succeeded)}</dd></div>
        <div><dt>Unsupported request</dt><dd>{integer.format(totals.unsupported)}</dd></div>
        <div><dt>Provider rejected</dt><dd>{integer.format(totals.providerRejected)}</dd></div>
        <div><dt>Provider or response error</dt><dd>{integer.format(totals.errors)}</dd></div>
        <div><dt>Timed out</dt><dd>{integer.format(totals.timedOut)}</dd></div>
        <div><dt>In flight</dt><dd>{integer.format(totals.pending)}</dd></div>
      </dl>
      <h2>Tokens and estimated cost</h2>
      <dl className="overview-totals">
        <div><dt>Reported input tokens</dt><dd>{integer.format(totals.knownInputTokens)}</dd></div>
        <div><dt>Reported output tokens</dt><dd>{integer.format(totals.knownOutputTokens)}</dd></div>
        <div><dt>Requests with incomplete usage</dt><dd>{integer.format(totals.unknownUsage)}</dd></div>
        <div><dt>Estimated cost from reported usage (USD)</dt><dd>{unknown && totals.unknownUsage === totals.requests ? 'Unknown' : estimate.format(amount)}</dd></div>
        <div><dt>Reserved for incomplete usage (USD)</dt><dd>{estimate.format(held)}</dd></div>
      </dl>
      <p>Estimates use uncached standard rates for {summary.model}. Rate version {summary.rateVersion}.</p>
      <h2>Application policy</h2>
      <dl className="overview-totals">
        <div><dt>Request mode</dt><dd>{summary.providerConfigured && policy.liveEnabled ? 'Live' : 'Simulation'}</dd></div>
        <div><dt>Daily requests per account</dt><dd>{limit === 0 ? 'Unlimited' : integer.format(limit)}</dd></div>
        <div><dt>Monthly budget (USD)</dt><dd>{policy.monthlyBudgetCents === 0 ? 'Unlimited' : estimate.format(policy.monthlyBudgetCents / 100)}</dd></div>
      </dl>
      {summary.policyWritesEnabled ? <PolicyForm policy={policy} /> : <p>Policy changes are disabled in this environment.</p>}
    </>
  )
}

function PolicyForm({ policy }: { policy: Policy }) {
  const [pending, setPending] = useState<Omit<Policy, 'revision'>>()
  const [error, setError] = useState('')
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const daily = field(form, 'dailyLimit')
    const budget = field(form, 'monthlyBudget')
    if ((daily !== '' && (!/^\d{1,5}$/.test(daily) || Number(daily) > 10000))
      || !/^\d{1,5}(\.\d{1,2})?$/.test(budget) || Number(budget) > 10000) {
      setError('Enter a whole-number daily quota and a monthly USD budget from 0 to 10,000.')
      return
    }
    setError('')
    setPending({
      liveEnabled: form.has('liveEnabled'),
      dailyLimit: daily === '' ? null : Number(daily),
      monthlyBudgetCents: Math.round(Number(budget) * 100),
    })
  }

  return (
    <form className="account-form" onSubmit={submit}>
      <label><input type="checkbox" name="liveEnabled" defaultChecked={policy.liveEnabled} /> Allow live requests when configured</label>
      <label>Daily requests per account <input type="number" name="dailyLimit" min={0} max={10000} step={1}
        defaultValue={policy.dailyLimit ?? ''} aria-describedby="daily-limit-help" /></label>
      <p id="daily-limit-help">Leave blank to use the deployment value. Set 0 for unlimited.</p>
      <label>Monthly budget (USD) <input type="number" name="monthlyBudget" required min={0} max={10000} step="0.01"
        defaultValue={(policy.monthlyBudgetCents / 100).toFixed(2)} aria-describedby="monthly-budget-help" /></label>
      <p id="monthly-budget-help">Set 0 for unlimited. The application checks estimated and reserved costs before each live request.</p>
      <button type="submit">Review changes</button>
      {error && <p role="alert">{error}</p>}
      {pending && <AdminActionConfirmation action="CHANGE_AI_POLICY" targetId={1} title="Update AI application policy?"
        description={
          (pending.liveEnabled ? 'Allow configured live requests.' : 'Pause live requests and use simulation.') +
          ' Daily quota: ' + (pending.dailyLimit === null ? 'deployment value' : pending.dailyLimit === 0 ? 'unlimited' : pending.dailyLimit) +
          '. Monthly budget: ' + (pending.monthlyBudgetCents === 0 ? 'unlimited' : estimate.format(pending.monthlyBudgetCents / 100)) + '.'
        }
        onClose={() => setPending(undefined)} onConfirm={async token => {
          await writeWithCsrf(endpoint + '/policy', 'POST', { ...pending, revision: policy.revision, token })
          window.location.reload()
        }} />}
    </form>
  )
}
