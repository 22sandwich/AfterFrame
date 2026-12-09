import { useState } from 'react'
import type { FormEvent } from 'react'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { useAdminRead } from './adminRead'
import { field, writeWithCsrf } from './identity'
import { useI18n } from './i18n'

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
  const zh = useI18n().locale === 'zh-CN'
  const state = useAdminRead<Summary>(endpoint)
  return (
    <section className="hero admin-overview">
      <h1>{zh ? 'AI 用量' : 'AI Usage'}</h1>
      {state.status === 'loading' && <p role="status">{zh ? '正在加载模型用量…' : 'Loading model usage…'}</p>}
      {state.status !== 'ready' && state.status !== 'loading' && <p role="alert">{zh ? 'AI 用量暂时无法加载。' : 'AI usage could not be loaded.'}</p>}
      {state.status === 'ready' && <UsageBreakdown summary={state.data} zh={zh} />}
    </section>
  )
}

function UsageBreakdown({ summary, zh }: { summary: Summary; zh: boolean }) {
  const { policy, totals } = summary
  const limit = policy.dailyLimit ?? summary.defaultDailyLimit
  const unknown = totals.unknownUsage > 0
  const amount = totals.estimatedNanoUsd / 1e9
  const held = totals.reservedNanoUsd / 1e9
  return (
    <>
      <h2>{zh ? '请求统计' : 'Requests'}</h2>
      <p>{zh ? '按 UTC 本月累计，涵盖 AfterFrame 记录的实时模型请求。' : 'UTC month to date. Counts cover live requests recorded by AfterFrame.'}</p>
      <dl className="overview-totals">
        <div><dt>{zh ? '今日' : 'Today'}</dt><dd>{integer.format(totals.today)}</dd></div>
        <div><dt>{zh ? '本月' : 'This month'}</dt><dd>{integer.format(totals.requests)}</dd></div>
        <div><dt>{zh ? '成功' : 'Successful'}</dt><dd>{integer.format(totals.succeeded)}</dd></div>
        <div><dt>{zh ? '不支持的请求' : 'Unsupported request'}</dt><dd>{integer.format(totals.unsupported)}</dd></div>
        <div><dt>{zh ? '服务商拒绝' : 'Provider rejected'}</dt><dd>{integer.format(totals.providerRejected)}</dd></div>
        <div><dt>{zh ? '服务商或响应错误' : 'Provider or response error'}</dt><dd>{integer.format(totals.errors)}</dd></div>
        <div><dt>{zh ? '超时' : 'Timed out'}</dt><dd>{integer.format(totals.timedOut)}</dd></div>
        <div><dt>{zh ? '进行中' : 'In flight'}</dt><dd>{integer.format(totals.pending)}</dd></div>
      </dl>
      <h2>{zh ? 'Token 与预估费用' : 'Tokens and estimated cost'}</h2>
      <dl className="overview-totals">
        <div><dt>{zh ? '已上报输入 Token' : 'Reported input tokens'}</dt><dd>{integer.format(totals.knownInputTokens)}</dd></div>
        <div><dt>{zh ? '已上报输出 Token' : 'Reported output tokens'}</dt><dd>{integer.format(totals.knownOutputTokens)}</dd></div>
        <div><dt>{zh ? '用量不完整请求数' : 'Requests with incomplete usage'}</dt><dd>{integer.format(totals.unknownUsage)}</dd></div>
        <div><dt>{zh ? '按已上报用量预估费用 (USD)' : 'Estimated cost from reported usage (USD)'}</dt><dd>{unknown && totals.unknownUsage === totals.requests ? (zh ? '未知' : 'Unknown') : estimate.format(amount)}</dd></div>
        <div><dt>{zh ? '为不完整用量预留费用 (USD)' : 'Reserved for incomplete usage (USD)'}</dt><dd>{estimate.format(held)}</dd></div>
      </dl>
      <p>{zh ? `预估采用 ${summary.model} 标准未缓存费率（费率版本 ${summary.rateVersion}）。` : `Estimates use uncached standard rates for ${summary.model}. Rate version ${summary.rateVersion}.`}</p>
      <h2>{zh ? '应用策略' : 'Application policy'}</h2>
      <dl className="overview-totals">
        <div><dt>{zh ? '请求模式' : 'Request mode'}</dt><dd>{summary.providerConfigured && policy.liveEnabled ? (zh ? '实时' : 'Live') : (zh ? '模拟' : 'Simulation')}</dd></div>
        <div><dt>{zh ? '每账号每日限额' : 'Daily requests per account'}</dt><dd>{limit === 0 ? (zh ? '不限' : 'Unlimited') : integer.format(limit)}</dd></div>
        <div><dt>{zh ? '月度预算 (USD)' : 'Monthly budget (USD)'}</dt><dd>{policy.monthlyBudgetCents === 0 ? (zh ? '不限' : 'Unlimited') : estimate.format(policy.monthlyBudgetCents / 100)}</dd></div>
      </dl>
      {summary.policyWritesEnabled ? <PolicyForm policy={policy} zh={zh} /> : <p>{zh ? '当前环境已禁用策略修改。' : 'Policy changes are disabled in this environment.'}</p>}
    </>
  )
}

function PolicyForm({ policy, zh }: { policy: Policy; zh: boolean }) {
  const [pending, setPending] = useState<Omit<Policy, 'revision'>>()
  const [error, setError] = useState('')
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const daily = field(form, 'dailyLimit')
    const budget = field(form, 'monthlyBudget')
    if ((daily !== '' && (!/^\d{1,5}$/.test(daily) || Number(daily) > 10000))
      || !/^\d{1,5}(\.\d{1,2})?$/.test(budget) || Number(budget) > 10000) {
      setError(zh ? '请输入 0–10,000 的整数日限额与月度美元预算。' : 'Enter a whole-number daily quota and a monthly USD budget from 0 to 10,000.')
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
      <label className="site-setting-toggle"><input type="checkbox" name="liveEnabled" defaultChecked={policy.liveEnabled} /> {zh ? '已配置密钥时允许实时 AI 请求' : 'Allow live requests when configured'}</label>
      <label>{zh ? '每账号每日请求限额' : 'Daily requests per account'} <input type="number" name="dailyLimit" min={0} max={10000} step={1}
        defaultValue={policy.dailyLimit ?? ''} aria-describedby="daily-limit-help" /></label>
      <p id="daily-limit-help">{zh ? '留空使用部署默认值，填 0 表示不限。' : 'Leave blank to use the deployment value. Set 0 for unlimited.'}</p>
      <label>{zh ? '月度预算 (USD)' : 'Monthly budget (USD)'} <input type="number" name="monthlyBudget" required min={0} max={10000} step="0.01"
        defaultValue={(policy.monthlyBudgetCents / 100).toFixed(2)} aria-describedby="monthly-budget-help" /></label>
      <p id="monthly-budget-help">{zh ? '填 0 表示不限。每次实时请求前会校验已预估与预留费用。' : 'Set 0 for unlimited. The application checks estimated and reserved costs before each live request.'}</p>
      <button type="submit">{zh ? '预览变更' : 'Review changes'}</button>
      {error && <p role="alert">{error}</p>}
      {pending && <AdminActionConfirmation action="CHANGE_AI_POLICY" targetId={1} title={zh ? '更新 AI 应用策略？' : 'Update AI application policy?'}
        description={zh
          ? (pending.liveEnabled ? '允许实时请求。' : '暂停实时请求并回退模拟模式。')
            + ' 每日限额：' + (pending.dailyLimit === null ? '部署默认值' : pending.dailyLimit === 0 ? '不限' : pending.dailyLimit)
            + '；月度预算：' + (pending.monthlyBudgetCents === 0 ? '不限' : estimate.format(pending.monthlyBudgetCents / 100)) + '。'
          : (pending.liveEnabled ? 'Allow configured live requests.' : 'Pause live requests and use simulation.') +
            ' Daily quota: ' + (pending.dailyLimit === null ? 'deployment value' : pending.dailyLimit === 0 ? 'unlimited' : pending.dailyLimit) +
            '. Monthly budget: ' + (pending.monthlyBudgetCents === 0 ? 'unlimited' : estimate.format(pending.monthlyBudgetCents / 100)) + '.'}
        onClose={() => setPending(undefined)} onConfirm={async token => {
          await writeWithCsrf(endpoint + '/policy', 'POST', { ...pending, revision: policy.revision, token })
          window.location.reload()
        }} />}
    </form>
  )
}
