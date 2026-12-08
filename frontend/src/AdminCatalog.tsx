import { useState } from 'react'
import type { FormEvent } from 'react'
import { useAdminRead } from './adminRead'
import { FilmPageSummary, NumberedPagination } from './FilmPagination'
import type { PageTotals } from './FilmPagination'
import { field, useIdentityAction, writeWithCsrf } from './identity'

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

function catalogTitle(item: CatalogEntry) {
  return 'title' in item ? item.title : item.name
}

export function AdminCatalogDirectory({ kind, params }: { kind: Kind; params: URLSearchParams }) {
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
      <h1>Catalog</h1>
      <nav className="account-links" aria-label="Catalog sections">
        <a href={base + 'movies'} aria-current={isFilm ? 'page' : undefined}>Films</a>
        <a href={base + 'directors'} aria-current={isFilm ? undefined : 'page'}>Directors</a>
        <a href={base + 'imports'}>Wikidata imports</a>
      </nav>
      <form className="audit-filters" method="get" action={base + kind}>
        <label>{isFilm ? 'Title or Wikidata QID' : 'Name or Wikidata QID'}
          <input name="query" maxLength={254} defaultValue={query.get('query') ?? ''} />
        </label>
        {isFilm && <label><span id="catalog-quality-label">Quality check</span>
          <select name="quality" aria-labelledby="catalog-quality-label" defaultValue={query.get('quality') ?? ''}>
            <option value="">All films</option>
            {Object.entries(qualityLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </label>}
        <button type="submit">Search</button>
        {(query.has('query') || query.has('quality')) && <a href={base + kind}>Clear filters</a>}
      </form>
      {query.get('quality') === 'POSSIBLE_DUPLICATE' && <p>Films with the same title and release year.</p>}
      <div id="admin-catalog-results">
        {state.status === 'loading' && <p role="status">Loading catalog entries…</p>}
        {state.status === 'invalid' && <p role="alert">Check the filters and page number and try again.</p>}
        {state.status === 'error' && <p role="alert">Catalog entries could not be loaded.</p>}
        {state.status === 'ready' && (
          <>
            <FilmPageSummary data={state.data} singular={isFilm ? 'film' : 'director'} plural={isFilm ? 'films' : 'directors'} />
            {state.data.items.length === 0 ? (
              <p role="status">{state.data.totalItems > 0 ? 'No entries on this page.' : 'No entries match these filters.'}</p>
            ) : (
              <div className="audit-table-scroll" tabIndex={0} role="region" aria-label={isFilm ? 'Film directory' : 'Director directory'}>
                <table className="audit-table">
                  <thead><tr><th scope="col">{isFilm ? 'Film' : 'Director'}</th><th scope="col">Wikidata QID</th>
                    {isFilm && <><th scope="col">Year</th><th scope="col">Runtime</th></>}
                    <th scope="col">{isFilm ? 'Linked directors' : 'Collected films'}</th></tr></thead>
                  <tbody>{state.data.items.map(item => (
                    <tr key={item.id}>
                      <td><a href={base + kind + '/' + item.id}>{catalogTitle(item)}</a></td>
                      <td>{item.wikidataQid ?? '—'}</td>
                      {'title' in item ? <><td>{item.year ?? 'Unknown'}</td>
                        <td>{item.runtimeMinutes === null ? 'Unknown' : item.runtimeMinutes + ' min'}</td>
                        <td>{item.directorCount}</td></> : <td>{item.filmCount}</td>}
                    </tr>
                  ))}</tbody>
                </table>
              </div>
            )}
            <NumberedPagination data={state.data} params={filterParams}
              label={isFilm ? 'Film catalog pages' : 'Director catalog pages'} resultsId="admin-catalog-results" />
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
