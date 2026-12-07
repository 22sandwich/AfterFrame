import { useAdminRead } from './adminRead'

type Overview = {
  accounts: number
  activeAccounts: number
  disabledAccounts: number
  films: number
  directors: number
  viewingRecords: number
  aiUsageStatus: 'UNAVAILABLE'
}

const format = new Intl.NumberFormat('en')
const aiUsageLabels = { UNAVAILABLE: 'Unavailable' } satisfies Record<Overview['aiUsageStatus'], string>

export function AdminOverview() {
  const state = useAdminRead<Overview>('/api/admin/overview')
  return (
    <section className="hero admin-overview">
      <h1>Overview</h1>
      {state.status === 'loading' && <p role="status">Loading site totals…</p>}
      {state.status === 'ready' ? (
        <>
          <section aria-labelledby="overview-account-heading">
            <h2 id="overview-account-heading">Accounts</h2>
            <dl className="overview-totals">
              <div><dt>Total accounts</dt><dd>{format.format(state.data.accounts)}</dd></div>
              <div><dt>Active accounts</dt><dd>{format.format(state.data.activeAccounts)}</dd></div>
              <div><dt>Disabled accounts</dt><dd>{format.format(state.data.disabledAccounts)}</dd></div>
            </dl>
          </section>
          <section aria-labelledby="overview-catalog-heading">
            <h2 id="overview-catalog-heading">Catalog</h2>
            <dl className="overview-totals">
              <div><dt>Films</dt><dd>{format.format(state.data.films)}</dd></div>
              <div><dt>Directors</dt><dd>{format.format(state.data.directors)}</dd></div>
            </dl>
          </section>
          <section aria-labelledby="overview-activity-heading">
            <h2 id="overview-activity-heading">Activity</h2>
            <dl className="overview-totals">
              <div><dt>Watched records</dt><dd>{format.format(state.data.viewingRecords)}</dd></div>
              <div><dt>AI usage</dt><dd className="overview-status">{aiUsageLabels[state.data.aiUsageStatus]}</dd></div>
            </dl>
          </section>
        </>
      ) : state.status !== 'loading' && <p role="alert">Site totals could not be loaded.</p>}
    </section>
  )
}
