import { useState } from 'react'
import type { FormEvent } from 'react'
import { useAdminRead } from './adminRead'
import { FilmPageSummary, NumberedPagination } from './FilmPagination'
import type { PageTotals } from './FilmPagination'
import { field, useIdentityAction, writeWithCsrf } from './identity'
import { useI18n } from './i18n'

type Kind = 'movies' | 'directors'
type Provenance = { editorialFields: string[]; editedAt: string | null; sourceRetrievedAt: string | null }
type CatalogEntry = { id: number; wikidataQid: string | null; revision: number; provenance: Provenance } & (
  { title: string; originalTitle: string | null; year: number | null; runtimeMinutes: number | null; directorCount: number }
  | { name: string; filmCount: number }
)
type CatalogPage = PageTotals<CatalogEntry>
type Value = string | number | null
type EditableField = { key: string; label: string; value: Value; optional?: boolean; numeric?: boolean }

const base = '/admin/catalog/'
const api = '/api/admin/catalog/'
const qualityLabels = {
  MISSING_YEAR: 'Missing release year',
  MISSING_RUNTIME: 'Missing runtime',
  MISSING_DIRECTOR: 'Missing director',
  POSSIBLE_DUPLICATE: 'Possible duplicate',
}
const qualityLabelsZh: Record<keyof typeof qualityLabels, string> = {
  MISSING_YEAR: '缺少上映年份',
  MISSING_RUNTIME: '缺少片长',
  MISSING_DIRECTOR: '缺少导演',
  POSSIBLE_DUPLICATE: '疑似重复条目',
}

function catalogTitle(item: CatalogEntry) {
  return 'title' in item ? item.title : item.name
}

export function AdminCatalogDirectory({ kind, params }: { kind: Kind; params: URLSearchParams }) {
  const zh = useI18n().locale === 'zh-CN'
  const qLabels = zh ? qualityLabelsZh : qualityLabels
  const isFilm = kind === 'movies'
  const query = new URLSearchParams()
  const filterParams = new URLSearchParams()
  for (const key of ['query', 'quality', 'page']) {
    const value = params.get(key)
    if (value && (isFilm || key !== 'quality')) {
      query.set(key, value)
      if (key !== 'page') filterParams.set(key, value)
    }
  }
  const state = useAdminRead<CatalogPage>(api + kind + (query.size ? '?' + query : ''))

  return (
    <section className="hero">
      <h1>{zh ? '片库管理' : 'Catalog'}</h1>
      <nav className="account-links" aria-label={zh ? '片库分类' : 'Catalog sections'}>
        <a href={base + 'movies'} aria-current={isFilm ? 'page' : undefined}>{zh ? '电影' : 'Films'}</a>
        <a href={base + 'directors'} aria-current={isFilm ? undefined : 'page'}>{zh ? '导演' : 'Directors'}</a>
        <a href={base + 'imports'}>{zh ? 'Wikidata 导入' : 'Wikidata imports'}</a>
      </nav>
      <form className="audit-filters" method="get" action={base + kind}>
        <label>{isFilm ? (zh ? '片名或 Wikidata QID' : 'Title or Wikidata QID') : (zh ? '姓名或 Wikidata QID' : 'Name or Wikidata QID')}
          <input name="query" maxLength={254} defaultValue={query.get('query') ?? ''} />
        </label>
        {isFilm && <label><span id="catalog-quality-label">{zh ? '质量巡检' : 'Quality check'}</span>
          <select name="quality" aria-labelledby="catalog-quality-label" defaultValue={query.get('quality') ?? ''}>
            <option value="">{zh ? '全部电影' : 'All films'}</option>
            {Object.entries(qLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </label>}
        <button type="submit">{zh ? '搜索' : 'Search'}</button>
        {(query.has('query') || query.has('quality')) && <a href={base + kind}>{zh ? '清除筛选' : 'Clear filters'}</a>}
      </form>
      {query.get('quality') === 'POSSIBLE_DUPLICATE' && <p>{zh ? '列出片名与上映年份相同的电影。' : 'Films with the same title and release year.'}</p>}
      <div id="admin-catalog-results">
        {state.status === 'loading' && <p role="status">{zh ? '正在加载片库条目…' : 'Loading catalog entries…'}</p>}
        {state.status === 'invalid' && <p role="alert">{zh ? '请检查筛选条件和页码后重试。' : 'Check the filters and page number and try again.'}</p>}
        {state.status === 'error' && <p role="alert">{zh ? '片库条目暂时无法加载。' : 'Catalog entries could not be loaded.'}</p>}
        {state.status === 'ready' && (
          <>
            <FilmPageSummary data={state.data}
              singular={isFilm ? (zh ? '部电影' : 'film') : (zh ? '位导演' : 'director')}
              plural={isFilm ? (zh ? '部电影' : 'films') : (zh ? '位导演' : 'directors')} />
            {state.data.items.length === 0 ? (
              <p role="status">{state.data.totalItems > 0 ? (zh ? '当前页没有条目。' : 'No entries on this page.') : (zh ? '没有符合筛选条件的条目。' : 'No entries match these filters.')}</p>
            ) : (
              <div className="audit-table-scroll" tabIndex={0} role="region" aria-label={isFilm ? (zh ? '电影目录' : 'Film directory') : (zh ? '导演目录' : 'Director directory')}>
                <table className="audit-table">
                  <thead><tr><th scope="col">{isFilm ? (zh ? '电影' : 'Film') : (zh ? '导演' : 'Director')}</th><th scope="col">Wikidata QID</th>
                    {isFilm && <><th scope="col">{zh ? '年份' : 'Year'}</th><th scope="col">{zh ? '片长' : 'Runtime'}</th></>}
                    <th scope="col">{isFilm ? (zh ? '关联导演数' : 'Linked directors') : (zh ? '收录影片数' : 'Collected films')}</th></tr></thead>
                  <tbody>{state.data.items.map(item => (
                    <tr key={item.id}>
                      <td><a href={base + kind + '/' + item.id}>{catalogTitle(item)}</a></td>
                      <td>{item.wikidataQid ?? '—'}</td>
                      {'title' in item ? <><td>{item.year ?? (zh ? '未知' : 'Unknown')}</td>
                        <td>{item.runtimeMinutes === null ? (zh ? '未知' : 'Unknown') : (zh ? `${item.runtimeMinutes} 分钟` : item.runtimeMinutes + ' min')}</td>
                        <td>{item.directorCount}</td></> : <td>{item.filmCount}</td>}
                    </tr>
                  ))}</tbody>
                </table>
              </div>
            )}
            <NumberedPagination data={state.data} params={filterParams}
              label={isFilm ? (zh ? '电影片库分页' : 'Film catalog pages') : (zh ? '导演片库分页' : 'Director catalog pages')} resultsId="admin-catalog-results" />
          </>
        )}
      </div>
    </section>
  )
}

export function CatalogEntryEditor({ kind, id }: { kind: Kind; id: string }) {
  const url = api + kind + '/' + id
  const state = useAdminRead<CatalogEntry>(url)
  return (
    <section className="hero">
      <h1>{kind === 'movies' ? 'Edit film' : 'Edit director'}</h1>
      <p className="account-links">
        <a href={base + kind}>Back to {kind === 'movies' ? 'films' : 'directors'}</a>
        {state.status === 'ready' && <a href={`/${kind}/${id}`}>View catalog page</a>}
      </p>
      {state.status === 'loading' && <p role="status">Loading catalog entry…</p>}
      {state.status === 'missing' && <p role="alert">This catalog entry could not be found.</p>}
      {(state.status === 'error' || state.status === 'invalid') && <p role="alert">This catalog entry could not be loaded.</p>}
      {state.status === 'ready' && <EditFields entry={state.data} url={url} />}
    </section>
  )
}

function EditFields({ entry, url }: { entry: CatalogEntry; url: string }) {
  const [proposed, setProposed] = useState<Record<string, Value> | null>(null)
  const { pending, error, setError, run } = useIdentityAction()
  const fields: EditableField[] = 'title' in entry ? [
    { key: 'title', label: 'Title', value: entry.title },
    { key: 'originalTitle', label: 'Original title', value: entry.originalTitle, optional: true },
    { key: 'year', label: 'Release year', value: entry.year, optional: true, numeric: true },
    { key: 'runtimeMinutes', label: 'Runtime (minutes)', value: entry.runtimeMinutes, optional: true, numeric: true },
  ] : [{ key: 'name', label: 'Name', value: entry.name }]

  function review(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const changes: Record<string, Value> = {}
    for (const item of fields) {
      const entered = field(form, item.key).trim()
      const value = entered === '' ? null : item.numeric ? Number(entered) : entered
      if (value !== item.value) changes[item.key] = value
    }
    setError(Object.keys(changes).length ? '' : 'There are no changes to review.')
    setProposed(Object.keys(changes).length ? changes : null)
  }

  return (
    <>
      <p>
        {entry.wikidataQid
          ? <a href={`https://www.wikidata.org/wiki/${entry.wikidataQid}`}>Wikidata · {entry.wikidataQid}</a>
          : 'No Wikidata QID'}
        {entry.provenance.sourceRetrievedAt && ' · Retrieved ' + new Date(entry.provenance.sourceRetrievedAt).toLocaleDateString('en')}
      </p>
      {entry.provenance.editedAt && <p>Last edited {new Date(entry.provenance.editedAt).toLocaleString('en')}</p>}
      <form className="account-form" onSubmit={review}>
        {fields.map(item => (
          <label key={item.key}>{item.label}
            <input name={item.key} type={item.numeric ? 'number' : 'text'} min={item.numeric ? 1 : undefined}
              step={item.numeric ? 1 : undefined} maxLength={item.numeric ? undefined : 512}
              defaultValue={item.value ?? ''} required={!item.optional} disabled={proposed !== null} />
            {entry.provenance.editorialFields.includes(item.key) && <small>Manually edited</small>}
          </label>
        ))}
        {proposed === null && <button type="submit">Review changes</button>}
      </form>
      {proposed !== null && (
        <section aria-label="Review catalog changes">
          <h2>Review changes</h2>
          <ul>{fields.filter(item => item.key in proposed).map(item => (
            <li key={item.key}>{item.label}: {item.value ?? 'Unknown'} → {proposed[item.key] ?? 'Unknown'}</li>
          ))}</ul>
          <div className="account-links">
            <button type="button" disabled={pending} onClick={() => { setProposed(null); setError('') }}>Back to editing</button>
            <button type="button" disabled={pending} onClick={() => void run(async () => {
              await writeWithCsrf(url, 'PATCH', { revision: entry.revision, ...proposed })
              window.location.reload()
            })}>{pending ? 'Saving…' : 'Save changes'}</button>
          </div>
        </section>
      )}
      {error && <p role="alert">{error}</p>}
    </>
  )
}
