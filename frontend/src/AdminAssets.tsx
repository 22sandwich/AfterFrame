import { useState } from 'react'
import type { FormEvent } from 'react'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { useAdminRead } from './adminRead'
import { field, postIdentity, useIdentityAction } from './identity'
import { useI18n } from './i18n'

const url = '/admin/assets'
const api = '/api/admin/assets'
const statuses = { PENDING: 'Pending', APPROVED: 'Approved', WITHDRAWN: 'Withdrawn' }
const statusesZh = { PENDING: '待审核', APPROVED: '已批准', WITHDRAWN: '已撤回' }
const licenses = ['CC BY 2.0', 'CC BY 3.0', 'CC BY 4.0', 'CC BY-SA 4.0']
type State = keyof typeof statuses
type Asset = {
  id: number
  kind: 'POSTER' | 'PORTRAIT'
  subjectQid: string
  sourceUrl: string
  author: string
  license: string
  allowedUse: 'CATALOG_DISPLAY' | 'REFERENCE_ONLY'
  modifications: string | null
  state: State
  hasLocalCopy: boolean
  reviewedAt: string | null
  withdrawnAt: string | null
}
type Coverage = {
  totalFilms: number
  totalDirectors: number
  approvedPosters: number
  displayedPosters: number
  approvedPortraits: number
  displayedPortraits: number
}
type Page = { items: Asset[]; nextBeforeId: number | null }

export function AdminAssets({ id, params }: { id?: string; params: URLSearchParams }) {
  const zh = useI18n().locale === 'zh-CN'
  return (
    <section className="hero">
      <h1>{zh ? '素材与版权' : 'Assets'}</h1>
      {id ? <AssetDetails id={id} /> : <AssetRegister params={params} zh={zh} />}
    </section>
  )
}

function AssetRegister({ params, zh }: { params: URLSearchParams; zh: boolean }) {
  const sLabels = zh ? statusesZh : statuses
  const query = new URLSearchParams()
  for (const key of ['state', 'beforeId']) {
    const value = params.get(key)
    if (value) query.set(key, value)
  }
  const coverage = useAdminRead<Coverage>(api + '/coverage')
  const register = useAdminRead<Page>(api + '?' + query)
  function older(id: number) {
    const next = new URLSearchParams(query)
    next.set('beforeId', String(id))
    return url + '?' + next
  }

  return (
    <>
      <h2>{zh ? '覆盖率' : 'Coverage'}</h2>
      {coverage.status === 'loading' && <p role="status">{zh ? '正在加载覆盖率…' : 'Loading coverage…'}</p>}
      {coverage.status !== 'ready' && coverage.status !== 'loading' && <p role="alert">{zh ? '覆盖率暂时无法加载。' : 'Coverage could not be loaded.'}</p>}
      {coverage.status === 'ready' && <ul>
        <li>{zh
          ? `电影海报 · 已批准 ${coverage.data.approvedPosters} · 已展示 ${coverage.data.displayedPosters} · 共 ${coverage.data.totalFilms.toLocaleString()} 部电影`
          : `Film posters · ${coverage.data.approvedPosters} approved for display · ${coverage.data.displayedPosters} displayed · ${coverage.data.totalFilms.toLocaleString()} ${coverage.data.totalFilms === 1 ? 'film' : 'films'}`}</li>
        <li>{zh
          ? `导演肖像 · 已批准 ${coverage.data.approvedPortraits} · 已展示 ${coverage.data.displayedPortraits} · 共 ${coverage.data.totalDirectors.toLocaleString()} 位导演`
          : `Director portraits · ${coverage.data.approvedPortraits} approved for display · ${coverage.data.displayedPortraits} displayed · ${coverage.data.totalDirectors.toLocaleString()} ${coverage.data.totalDirectors === 1 ? 'director' : 'directors'}`}</li>
      </ul>}
      <h2>{zh ? '版权登记表' : 'Rights register'}</h2>
      <form className="audit-filters" method="get" action={url}>
        <label>{zh ? '状态' : 'Status'} <select name="state" defaultValue={query.get('state') ?? ''}>
          <option value="">{zh ? '全部状态' : 'All statuses'}</option>
          {Object.entries(sLabels).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
        </select></label>
        <button type="submit">{zh ? '筛选' : 'Filter'}</button>
        {query.size > 0 && <a href={url}>{zh ? '清除筛选' : 'Clear filters'}</a>}
      </form>
      {register.status === 'loading' && <p role="status">{zh ? '正在加载素材…' : 'Loading assets…'}</p>}
      {register.status !== 'ready' && register.status !== 'loading' && <p role="alert">{zh ? '素材列表暂时无法加载。' : 'Assets could not be loaded.'}</p>}
      {register.status === 'ready' && (register.data.items.length === 0 ? <p>{zh ? '没有匹配的素材。' : 'No matching assets.'}</p> : (
        <>
          <div className="audit-table-scroll" tabIndex={0} role="region" aria-label={zh ? '已登记素材' : 'Registered artwork'}>
            <table className="audit-table">
              <thead><tr><th scope="col">{zh ? '素材' : 'Asset'}</th><th scope="col">{zh ? '署名' : 'Credit'}</th><th scope="col">{zh ? '协议' : 'License'}</th><th scope="col">{zh ? '状态' : 'Status'}</th></tr></thead>
              <tbody>{register.data.items.map(asset => <tr key={asset.id}>
                <th scope="row"><a href={url + '/' + asset.id}>{asset.kind === 'POSTER' ? (zh ? '电影海报' : 'Film poster') : (zh ? '导演肖像' : 'Director portrait')} · {asset.subjectQid}</a></th>
                <td>{asset.author}</td><td>{asset.license}</td><td>{sLabels[asset.state]}</td>
              </tr>)}</tbody>
            </table>
          </div>
          {register.data.nextBeforeId !== null && <a href={older(register.data.nextBeforeId)}>{zh ? '更早素材' : 'Older assets'}</a>}
        </>
      ))}
      <AssetForm />
    </>
  )
}

function AssetForm() {
  const { error, pending, run } = useIdentityAction()
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const payload = Object.fromEntries(
      ['kind', 'subjectQid', 'sourceUrl', 'author', 'license', 'allowedUse', 'modifications'].map(key => [key, field(form, key)]),
    )
    void run(async () => {
      const response = await postIdentity(api, payload)
      const saved: Asset = await response.json()
      window.location.assign(url + '/' + saved.id)
    })
  }
  return (
    <>
      <h2>Record a source</h2>
      <form className="account-form" onSubmit={submit}>
        <label>Artwork type <select name="kind"><option value="POSTER">Film poster</option><option value="PORTRAIT">Director portrait</option></select></label>
        <label>Catalog Wikidata QID <input name="subjectQid" required maxLength={20} pattern="Q[1-9][0-9]{0,18}" /></label>
        <label>Wikimedia Commons file URL <input name="sourceUrl" type="url" required maxLength={500} /></label>
        <label>Author credit <input name="author" required maxLength={200} /></label>
        <label>License <select name="license">{licenses.map(license => <option key={license}>{license}</option>)}</select></label>
        <label>Allowed use <select name="allowedUse"><option value="CATALOG_DISPLAY">Catalog display</option><option value="REFERENCE_ONLY">Reference only</option></select></label>
        <label>Modifications (optional) <input name="modifications" maxLength={200} /></label>
        <button type="submit" disabled={pending}>{pending ? 'Saving…' : 'Record for review'}</button>
        {error && <p role="alert">{error}</p>}
      </form>
    </>
  )
}

function AssetDetails({ id }: { id: string }) {
  const state = useAdminRead<Asset>(api + '/' + id)
  const [decision, setDecision] = useState<'approve' | 'withdraw'>()
  if (state.status === 'loading') return <p role="status">Loading asset…</p>
  if (state.status !== 'ready') return <p role="alert">The asset could not be loaded.</p>
  const asset = state.data
  const approve = decision === 'approve'
  return (
    <>
      <a href={url}>Back to assets</a>
      <h2>{asset.kind === 'POSTER' ? 'Film poster' : 'Director portrait'} · {asset.subjectQid}</h2>
      <dl>
        <dt>Status</dt><dd>{statuses[asset.state]}</dd>
        <dt>Source</dt><dd><a href={asset.sourceUrl}>Wikimedia Commons file</a></dd>
        <dt>Credit</dt><dd>{asset.author}</dd>
        <dt>License</dt><dd>{asset.license}</dd>
        <dt>Allowed use</dt><dd>{asset.allowedUse === 'CATALOG_DISPLAY' ? 'Catalog display' : 'Reference only'}</dd>
        {asset.modifications && <><dt>Modifications</dt><dd>{asset.modifications}</dd></>}
        {asset.reviewedAt && <><dt>Approved</dt><dd>{new Date(asset.reviewedAt).toLocaleString()}</dd></>}
        {asset.withdrawnAt && <><dt>Withdrawn</dt><dd>{new Date(asset.withdrawnAt).toLocaleString()}</dd></>}
      </dl>
      {asset.kind === 'POSTER' ? <p>Film poster display is paused.</p>
        : !asset.hasLocalCopy && <p>This record has no local image file.</p>}
      <div className="account-links">
        {asset.state === 'PENDING' && <button type="button" onClick={() => setDecision('approve')}>Approve rights</button>}
        {asset.state !== 'WITHDRAWN' && <button type="button" onClick={() => setDecision('withdraw')}>Withdraw asset</button>}
      </div>
      {decision && <AdminActionConfirmation
        action={approve ? 'APPROVE_CATALOG_ASSET' : 'WITHDRAW_CATALOG_ASSET'} targetId={asset.id}
        title={approve ? 'Approve artwork rights?' : 'Withdraw this asset?'}
        description={approve ? 'Confirm that the source, credit, license and allowed use match your review.'
          : 'This closes the rights record and stops AfterFrame from serving the asset.'}
        onClose={() => setDecision(undefined)} onConfirm={async token => {
          await postIdentity(api + '/' + id + '/' + decision, { token })
          window.location.reload()
        }} />}
    </>
  )
}
