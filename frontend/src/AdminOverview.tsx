import { useAdminRead } from './adminRead'
import { useI18n } from './i18n'

type Overview = {
  accounts: number
  activeAccounts: number
  disabledAccounts: number
  films: number
  directors: number
  viewingRecords: number
  aiRequestsToday: number
}

const format = new Intl.NumberFormat('en')

export function AdminOverview() {
  const zh = useI18n().locale === 'zh-CN'
  const state = useAdminRead<Overview>('/api/admin/overview')
  return (
    <section className="hero admin-overview">
      <h1>{zh ? '概览' : 'Overview'}</h1>
      {state.status === 'loading' && <p role="status">{zh ? '正在加载站点统计…' : 'Loading site totals…'}</p>}
      {state.status === 'ready' ? (
        <>
          <section aria-labelledby="overview-account-heading">
            <h2 id="overview-account-heading">{zh ? '账号' : 'Accounts'}</h2>
            <dl className="overview-totals">
              <div><dt>{zh ? '总账号数' : 'Total accounts'}</dt><dd>{format.format(state.data.accounts)}</dd></div>
              <div><dt>{zh ? '活跃账号' : 'Active accounts'}</dt><dd>{format.format(state.data.activeAccounts)}</dd></div>
              <div><dt>{zh ? '已停用账号' : 'Disabled accounts'}</dt><dd>{format.format(state.data.disabledAccounts)}</dd></div>
            </dl>
          </section>
          <section aria-labelledby="overview-catalog-heading">
            <h2 id="overview-catalog-heading">{zh ? '片库' : 'Catalog'}</h2>
            <dl className="overview-totals">
              <div><dt>{zh ? '电影' : 'Films'}</dt><dd>{format.format(state.data.films)}</dd></div>
              <div><dt>{zh ? '导演' : 'Directors'}</dt><dd>{format.format(state.data.directors)}</dd></div>
            </dl>
          </section>
          <section aria-labelledby="overview-activity-heading">
            <h2 id="overview-activity-heading">{zh ? '活跃度' : 'Activity'}</h2>
            <dl className="overview-totals">
              <div><dt>{zh ? '看过记录数' : 'Watched records'}</dt><dd>{format.format(state.data.viewingRecords)}</dd></div>
              <div><dt><a href="/admin/ai-usage">{zh ? '今日实时 AI 请求数' : 'Live AI requests today'}</a></dt><dd>{format.format(state.data.aiRequestsToday)}</dd></div>
            </dl>
          </section>
        </>
      ) : state.status !== 'loading' && <p role="alert">{zh ? '站点统计暂时无法加载。' : 'Site totals could not be loaded.'}</p>}
    </section>
  )
}
