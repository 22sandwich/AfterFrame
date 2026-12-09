import { useEffect, useState } from 'react'
import { writeWithCsrf } from './identity'
import { useI18n } from './i18n'
import type { MessageKey } from './locales/en'

type GridLayout = 'GRID_2X2' | 'GRID_3X2' | 'GRID_3X3'

type GridSummary = {
  id: number
  title: string
  layout: GridLayout
  filledCount: number
  totalSlots: number
  updatedAt: string
}

type GridFilm = {
  movieId: number
  title: string
  year: number | null
  posterUrl: string | null
  directorName: string | null
}

type GridCell = {
  position: number
  categoryKey: string | null
  customLabel: string | null
  film: GridFilm | null
}

type GridDetail = {
  id: number
  title: string
  layout: GridLayout
  totalSlots: number
  updatedAt: string
  cells: GridCell[]
}

type SearchFilm = {
  id: number
  title: string
  year: number | null
  posterUrl?: string | null
  directors?: { id: number; name: string }[]
}

const PRESET_CATEGORIES: { key: string; labelKey: MessageKey }[] = [
  { key: 'favorite', labelKey: 'grid.catFavorite' },
  { key: 'visuals', labelKey: 'grid.catVisuals' },
  { key: 'story', labelKey: 'grid.catStory' },
  { key: 'moving', labelKey: 'grid.catMoving' },
  { key: 'soundtrack', labelKey: 'grid.catSoundtrack' },
  { key: 'romantic', labelKey: 'grid.catRomantic' },
  { key: 'rewatch', labelKey: 'grid.catRewatch' },
  { key: 'hiddenGem', labelKey: 'grid.catHiddenGem' },
  { key: 'director', labelKey: 'grid.catDirector' },
]

function slotCount(layout: GridLayout): number {
  if (layout === 'GRID_2X2') return 4
  if (layout === 'GRID_3X2') return 6
  return 9
}

function columnCount(layout: GridLayout): number {
  return layout === 'GRID_2X2' ? 2 : 3
}

function resolveCellLabel(cell: GridCell, t: (key: MessageKey) => string): string {
  if (cell.customLabel && cell.customLabel.trim()) return cell.customLabel.trim()
  const preset = PRESET_CATEGORIES.find(p => p.key === cell.categoryKey)
  if (preset) return t(preset.labelKey)
  return `#${cell.position + 1}`
}

function wrapCanvasText(
  ctx: CanvasRenderingContext2D,
  text: string,
  maxWidth: number,
  maxLines: number,
): string[] {
  const words = text.split(/\s+/)
  const lines: string[] = []
  let current = ''

  // Support CJK text without spaces by splitting character-by-character if a single token overflows.
  for (const word of words) {
    const candidate = current ? `${current} ${word}` : word
    if (ctx.measureText(candidate).width <= maxWidth) {
      current = candidate
    } else if (!current) {
      let chunk = ''
      for (const ch of Array.from(word)) {
        if (ctx.measureText(chunk + ch).width > maxWidth && chunk) {
          lines.push(chunk)
          chunk = ch
          if (lines.length >= maxLines) break
        } else {
          chunk += ch
        }
      }
      current = chunk
    } else {
      lines.push(current)
      current = word
    }
    if (lines.length >= maxLines) break
  }
  if (current && lines.length < maxLines) {
    lines.push(current)
  }
  if (lines.length === maxLines) {
    let last = lines[maxLines - 1]
    while (ctx.measureText(last).width > maxWidth && last.length > 1) {
      last = last.slice(0, -1)
    }
    if (last !== lines[maxLines - 1]) {
      lines[maxLines - 1] = `${last.slice(0, -1)}…`
    }
  }
  return lines
}

function exportTypographicGridPng(
  title: string,
  layout: GridLayout,
  cells: GridCell[],
  t: (key: MessageKey) => string,
) {
  const cols = columnCount(layout)
  const rows = Math.ceil(slotCount(layout) / cols)
  const pad = 64
  const gap = 24
  const headerHeight = 120
  const footerHeight = 76
  const cardW = cols === 2 ? 460 : 340
  const cardH = cols === 2 ? 320 : 280
  const width = pad * 2 + cols * cardW + (cols - 1) * gap
  const height = pad * 2 + headerHeight + rows * cardH + (rows - 1) * gap + footerHeight

  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  const ctx = canvas.getContext('2d')
  if (!ctx) return

  // Warm dark cinema background
  const bg = ctx.createLinearGradient(0, 0, width, height)
  bg.addColorStop(0, '#181311')
  bg.addColorStop(1, '#110e0d')
  ctx.fillStyle = bg
  ctx.fillRect(0, 0, width, height)

  // Subtle top accent bar
  ctx.fillStyle = '#eb8a56'
  ctx.fillRect(pad, pad - 18, 56, 4)

  // Title & wordmark
  ctx.fillStyle = '#f5efe6'
  ctx.font = '600 40px Georgia, "Times New Roman", serif'
  ctx.textBaseline = 'top'
  ctx.fillText(title.slice(0, 48), pad, pad + 4)

  ctx.fillStyle = '#b9ab9e'
  ctx.font = '500 18px system-ui, -apple-system, sans-serif'
  ctx.fillText('AfterFrame.', pad, pad + 62)

  // Draw cells (editorial typographic cards — no third-party poster redistribution)
  cells.slice(0, slotCount(layout)).forEach((cell, idx) => {
    const col = idx % cols
    const row = Math.floor(idx / cols)
    const x = pad + col * (cardW + gap)
    const y = pad + headerHeight + row * (cardH + gap)

    // Card frame
    ctx.fillStyle = cell.film ? '#221b18' : '#1b1614'
    ctx.strokeStyle = cell.film ? 'rgba(235, 138, 86, 0.45)' : 'rgba(255, 255, 255, 0.12)'
    ctx.lineWidth = 1.5
    ctx.beginPath()
    ctx.roundRect(x, y, cardW, cardH, 10)
    ctx.fill()
    ctx.stroke()

    // Category pill text
    const label = resolveCellLabel(cell, t)
    ctx.fillStyle = '#eb8a56'
    ctx.font = '600 15px system-ui, -apple-system, sans-serif'
    ctx.fillText(label.toUpperCase(), x + 22, y + 22)

    // Divider
    ctx.strokeStyle = 'rgba(255, 255, 255, 0.08)'
    ctx.lineWidth = 1
    ctx.beginPath()
    ctx.moveTo(x + 22, y + 50)
    ctx.lineTo(x + cardW - 22, y + 50)
    ctx.stroke()

    if (cell.film) {
      ctx.fillStyle = '#f5efe6'
      ctx.font = '600 26px Georgia, "Times New Roman", serif'
      const titleLines = wrapCanvasText(ctx, cell.film.title, cardW - 44, 3)
      titleLines.forEach((line, lineIdx) => {
        ctx.fillText(line, x + 22, y + 72 + lineIdx * 34)
      })

      const metaParts = [
        cell.film.year ? String(cell.film.year) : null,
        cell.film.directorName ?? null,
      ].filter(Boolean)
      if (metaParts.length > 0) {
        ctx.fillStyle = '#b9ab9e'
        ctx.font = '400 16px system-ui, -apple-system, sans-serif'
        const metaLines = wrapCanvasText(ctx, metaParts.join(' · '), cardW - 44, 2)
        metaLines.forEach((line, lineIdx) => {
          ctx.fillText(line, x + 22, y + cardH - 56 + lineIdx * 22)
        })
      }
    } else {
      ctx.fillStyle = '#756960'
      ctx.font = 'italic 18px Georgia, "Times New Roman", serif'
      ctx.fillText('—', x + 22, y + 86)
    }
  })

  // Footer attribution
  const footerY = height - pad - 24
  ctx.strokeStyle = 'rgba(255, 255, 255, 0.12)'
  ctx.beginPath()
  ctx.moveTo(pad, footerY - 18)
  ctx.lineTo(width - pad, footerY - 18)
  ctx.stroke()

  ctx.fillStyle = '#9c8e82'
  ctx.font = '400 14px system-ui, -apple-system, sans-serif'
  ctx.fillText('afterframefilm.com · Film metadata via Wikidata / IMDb', pad, footerY)

  const link = document.createElement('a')
  const safeName = title.toLowerCase().replace(/[^a-z0-9\u4e00-\u9fff]+/gi, '-').replace(/^-|-$/g, '') || 'afterframe-grid'
  link.download = `${safeName}.png`
  link.href = canvas.toDataURL('image/png')
  link.click()
}

export function TasteGridPage() {
  const { t, locale } = useI18n()
  const [status, setStatus] = useState<'loading' | 'guest' | 'error' | 'ready'>('loading')
  const [grids, setGrids] = useState<GridSummary[]>([])
  const [activeId, setActiveId] = useState<number | null>(null)
  const [title, setTitle] = useState('')
  const [layout, setLayout] = useState<GridLayout>('GRID_3X3')
  const [cells, setCells] = useState<GridCell[]>([])
  const [selectedPos, setSelectedPos] = useState<number>(0)
  const [dirty, setDirty] = useState(false)
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')

  // Film search state
  const [query, setQuery] = useState('')
  const [searching, setSearching] = useState(false)
  const [results, setResults] = useState<SearchFilm[]>([])

  async function loadGridDetail(gridId: number, signal?: AbortSignal) {
    const res = await fetch(`/api/me/taste-grids/${gridId}`, { cache: 'no-store', signal })
    if (!res.ok) throw new Error('load-detail')
    const detail: GridDetail = await res.json()
    setActiveId(detail.id)
    setTitle(detail.title)
    setLayout(detail.layout)
    setCells(detail.cells)
    setSelectedPos(prev => (prev < detail.cells.length ? prev : 0))
    setDirty(false)
  }

  useEffect(() => {
    const controller = new AbortController()
    async function init() {
      setStatus('loading')
      setError('')
      try {
        const res = await fetch('/api/me/taste-grids', { cache: 'no-store', signal: controller.signal })
        if (controller.signal.aborted) return
        if (res.status === 401) {
          setStatus('guest')
          return
        }
        if (!res.ok) {
          setStatus('error')
          return
        }
        const list: GridSummary[] = await res.json()
        if (controller.signal.aborted) return
        setGrids(list)
        if (list.length > 0) {
          const targetId = activeId && list.some(g => g.id === activeId) ? activeId : list[0].id
          await loadGridDetail(targetId, controller.signal)
        } else {
          setActiveId(null)
          setCells([])
        }
        if (!controller.signal.aborted) setStatus('ready')
      } catch {
        if (!controller.signal.aborted) setStatus('error')
      }
    }
    void init()
    return () => controller.abort()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [locale])

  async function createNewGrid() {
    if (busy) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const res = await writeWithCsrf('/api/me/taste-grids', 'POST', {
        title: t('grid.defaultTitle'),
        layout: 'GRID_3X3',
      })
      const created: GridDetail = await res.json()
      setGrids(prev => [
        {
          id: created.id,
          title: created.title,
          layout: created.layout,
          filledCount: 0,
          totalSlots: created.totalSlots,
          updatedAt: created.updatedAt,
        },
        ...prev,
      ])
      setActiveId(created.id)
      setTitle(created.title)
      setLayout(created.layout)
      setCells(created.cells)
      setSelectedPos(0)
      setDirty(false)
      setNotice(t('grid.created'))
    } catch {
      setError(t('grid.saveError'))
    } finally {
      setBusy(false)
    }
  }

  async function selectGrid(id: number) {
    if (busy || id === activeId) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      await loadGridDetail(id)
    } catch {
      setError(t('grid.loadError'))
    } finally {
      setBusy(false)
    }
  }

  async function saveGrid() {
    if (busy || activeId == null) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const slots = slotCount(layout)
      const res = await writeWithCsrf(`/api/me/taste-grids/${activeId}`, 'PUT', {
        title: title.trim() || t('grid.defaultTitle'),
        layout,
        cells: cells.slice(0, slots).map((c, idx) => ({
          position: idx,
          categoryKey: c.categoryKey,
          customLabel: c.customLabel,
          movieId: c.film ? c.film.movieId : null,
        })),
      })
      const saved: GridDetail = await res.json()
      setTitle(saved.title)
      setLayout(saved.layout)
      setCells(saved.cells)
      setDirty(false)
      setNotice(t('grid.saved'))
      const filledCount = saved.cells.filter(c => c.film != null).length
      setGrids(prev =>
        prev.map(g =>
          g.id === saved.id
            ? { ...g, title: saved.title, layout: saved.layout, filledCount, totalSlots: saved.totalSlots, updatedAt: saved.updatedAt }
            : g,
        ),
      )
    } catch {
      setError(t('grid.saveError'))
    } finally {
      setBusy(false)
    }
  }

  async function deleteGrid() {
    if (busy || activeId == null) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      await writeWithCsrf(`/api/me/taste-grids/${activeId}`, 'DELETE')
      const remaining = grids.filter(g => g.id !== activeId)
      setGrids(remaining)
      if (remaining.length > 0) {
        await loadGridDetail(remaining[0].id)
      } else {
        setActiveId(null)
        setCells([])
      }
      setNotice(t('grid.deleted'))
    } catch {
      setError(t('grid.saveError'))
    } finally {
      setBusy(false)
    }
  }

  function changeLayout(next: GridLayout) {
    setLayout(next)
    const targetSlots = slotCount(next)
    setCells(prev => {
      const nextCells = [...prev]
      while (nextCells.length < targetSlots) {
        const pos = nextCells.length
        nextCells.push({
          position: pos,
          categoryKey: PRESET_CATEGORIES[pos]?.key ?? null,
          customLabel: null,
          film: null,
        })
      }
      return nextCells.slice(0, targetSlots).map((c, idx) => ({ ...c, position: idx }))
    })
    if (selectedPos >= targetSlots) setSelectedPos(0)
    setDirty(true)
    setNotice('')
  }

  function updateCell(pos: number, patch: Partial<GridCell>) {
    setCells(prev => prev.map((c, idx) => (idx === pos ? { ...c, ...patch } : c)))
    setDirty(true)
    setNotice('')
  }

  function swapCells(a: number, b: number) {
    if (b < 0 || b >= cells.length) return
    setCells(prev => {
      const copy = [...prev]
      const temp = copy[a]
      copy[a] = { ...copy[b], position: a }
      copy[b] = { ...temp, position: b }
      return copy
    })
    setSelectedPos(b)
    setDirty(true)
    setNotice('')
  }

  async function runSearch(e: React.FormEvent) {
    e.preventDefault()
    const q = query.trim()
    if (!q) return
    setSearching(true)
    try {
      const res = await fetch(`/api/movies?q=${encodeURIComponent(q)}&page=0`, {
        headers: { Accept: 'application/json' },
      })
      if (res.ok) {
        const data: { items?: SearchFilm[] } = await res.json()
        setResults((data.items ?? []).slice(0, 8))
      }
    } finally {
      setSearching(false)
    }
  }

  if (status === 'loading') {
    return (
      <section className="hero">
        <h1>{t('grid.title')}</h1>
        <p className="notice" role="status">{t('grid.loading')}</p>
      </section>
    )
  }

  if (status === 'guest') {
    return (
      <section className="hero">
        <h1>{t('grid.title')}</h1>
        <p><a href="/sign-in">{t('nav.signIn')}</a>{t('grid.signInPrompt')}</p>
      </section>
    )
  }

  if (status === 'error') {
    return (
      <section className="hero">
        <h1>{t('grid.title')}</h1>
        <p role="alert">{t('grid.loadError')}</p>
      </section>
    )
  }

  const activeCell = cells[selectedPos] ?? null
  const cols = columnCount(layout)

  return (
    <section className="hero taste-grid-page">
      <div className="dna-header">
        <div>
          <h1>{t('grid.title')}</h1>
          <p className="dna-subtitle">{t('grid.subtitle')}</p>
        </div>
        <div className="dna-header-links">
          <a href="/my-films">{t('nav.myFilms')}</a>
          <a href="/cinematic-dna">{t('dna.title')}</a>
        </div>
      </div>

      <section className="grid-switcher" aria-label={t('grid.savedGridsAria')}>
        {grids.map(g => (
          <button
            key={g.id}
            type="button"
            className={`collection-chip ${g.id === activeId ? 'active' : ''}`}
            disabled={busy}
            onClick={() => void selectGrid(g.id)}
          >
            {g.title} ({g.filledCount}/{g.totalSlots})
          </button>
        ))}
        <button type="button" disabled={busy} onClick={() => void createNewGrid()}>
          {t('grid.newGridBtn')}
        </button>
      </section>

      {error && <p role="alert">{error}</p>}
      {notice && <p className="notice" role="status">{notice}</p>}

      {activeId == null ? (
        <section className="catalog-section">
          <p className="notice">{t('grid.emptyState')}</p>
          <button type="button" disabled={busy} onClick={() => void createNewGrid()}>
            {t('grid.createFirstBtn')}
          </button>
        </section>
      ) : (
        <>
          <section className="grid-toolbar">
            <label className="grid-title-field">
              <span>{t('grid.gridTitleLabel')}</span>
              <input
                type="text"
                value={title}
                maxLength={80}
                onChange={e => {
                  setTitle(e.currentTarget.value)
                  setDirty(true)
                  setNotice('')
                }}
              />
            </label>

            <div className="grid-layout-group" role="group" aria-label={t('grid.layoutLabel')}>
              {(['GRID_3X3', 'GRID_3X2', 'GRID_2X2'] as GridLayout[]).map(opt => (
                <button
                  key={opt}
                  type="button"
                  className={`collection-chip ${layout === opt ? 'active' : ''}`}
                  onClick={() => changeLayout(opt)}
                >
                  {opt === 'GRID_3X3' ? '3×3' : opt === 'GRID_3X2' ? '3×2' : '2×2'}
                </button>
              ))}
            </div>

            <div className="grid-actions">
              <button type="button" disabled={busy || !dirty} onClick={() => void saveGrid()}>
                {busy ? t('grid.saving') : t('grid.saveBtn')}
              </button>
              <button
                type="button"
                className="text-button"
                onClick={() => exportTypographicGridPng(title || t('grid.defaultTitle'), layout, cells, t)}
              >
                {t('grid.exportBtn')}
              </button>
              <button type="button" className="text-button" disabled={busy} onClick={() => void deleteGrid()}>
                {t('grid.deleteBtn')}
              </button>
            </div>
          </section>

          <div className="taste-grid-workspace">
            <section className="taste-grid-preview-frame" aria-label={t('grid.previewAria')}>
              <div className="taste-grid-preview-head">
                <h2>{title || t('grid.defaultTitle')}</h2>
                <span className="taste-grid-brand">AfterFrame.</span>
              </div>

              <div className={`taste-grid-matrix cols-${cols}`}>
                {cells.map(cell => {
                  const label = resolveCellLabel(cell, t)
                  const isSelected = cell.position === selectedPos
                  return (
                    <button
                      key={cell.position}
                      type="button"
                      className={`taste-grid-tile ${isSelected ? 'selected' : ''} ${cell.film ? 'filled' : 'empty'}`}
                      onClick={() => setSelectedPos(cell.position)}
                    >
                      <span className="taste-grid-tile-cat">{label}</span>
                      {cell.film ? (
                        cell.film.posterUrl ? (
                          <div className="taste-grid-poster-wrap">
                            <img src={cell.film.posterUrl} alt={cell.film.title} loading="lazy" />
                            <div className="taste-grid-tile-overlay">
                              <strong>{cell.film.title}</strong>
                              {cell.film.year && <span>{cell.film.year}</span>}
                            </div>
                          </div>
                        ) : (
                          <div className="taste-grid-text-cover">
                            <strong>{cell.film.title}</strong>
                            <span>
                              {[cell.film.year, cell.film.directorName].filter(Boolean).join(' · ')}
                            </span>
                          </div>
                        )
                      ) : (
                        <div className="taste-grid-empty-slot">
                          <span>+ {t('grid.pickFilmHint')}</span>
                        </div>
                      )}
                    </button>
                  )
                })}
              </div>

              <p className="taste-grid-export-note">{t('grid.exportRightsNote')}</p>
            </section>

            {activeCell && (
              <aside className="taste-grid-editor" aria-label={t('grid.editorAria')}>
                <h3>{t('grid.editingSlot', { num: selectedPos + 1 })}</h3>

                <label>
                  {t('grid.categoryLabel')}
                  <select
                    value={activeCell.categoryKey ?? ''}
                    onChange={e =>
                      updateCell(selectedPos, {
                        categoryKey: e.currentTarget.value || null,
                      })
                    }
                  >
                    <option value="">{t('grid.catCustomOption')}</option>
                    {PRESET_CATEGORIES.map(p => (
                      <option key={p.key} value={p.key}>{t(p.labelKey)}</option>
                    ))}
                  </select>
                </label>

                <label>
                  {t('grid.customLabel')}
                  <input
                    type="text"
                    maxLength={40}
                    placeholder={t('grid.customLabelPlaceholder')}
                    value={activeCell.customLabel ?? ''}
                    onChange={e =>
                      updateCell(selectedPos, {
                        customLabel: e.currentTarget.value || null,
                      })
                    }
                  />
                </label>

                <div className="account-links">
                  <button
                    type="button"
                    className="text-button"
                    disabled={selectedPos === 0}
                    onClick={() => swapCells(selectedPos, selectedPos - 1)}
                  >
                    ← {t('grid.movePrev')}
                  </button>
                  <button
                    type="button"
                    className="text-button"
                    disabled={selectedPos >= cells.length - 1}
                    onClick={() => swapCells(selectedPos, selectedPos + 1)}
                  >
                    {t('grid.moveNext')} →
                  </button>
                  {activeCell.film && (
                    <button
                      type="button"
                      className="text-button"
                      onClick={() => updateCell(selectedPos, { film: null })}
                    >
                      {t('grid.clearFilm')}
                    </button>
                  )}
                </div>

                {activeCell.film && (
                  <p className="taste-grid-selected-film">
                    {t('grid.currentFilm')}: <strong>{activeCell.film.title}</strong>
                    {activeCell.film.year ? ` (${activeCell.film.year})` : ''}
                  </p>
                )}

                <form className="taste-grid-search" onSubmit={e => void runSearch(e)}>
                  <label>
                    {t('grid.searchFilmLabel')}
                    <input
                      type="search"
                      value={query}
                      placeholder={t('grid.searchFilmPlaceholder')}
                      onChange={e => setQuery(e.currentTarget.value)}
                    />
                  </label>
                  <button type="submit" disabled={searching || !query.trim()}>
                    {searching ? t('grid.searching') : t('grid.searchBtn')}
                  </button>
                </form>

                {results.length > 0 && (
                  <ul className="taste-grid-search-results">
                    {results.map(film => (
                      <li key={film.id}>
                        <div>
                          <strong>{film.title}</strong>
                          <span className="dna-bar-meta">
                            {[film.year, film.directors?.[0]?.name].filter(Boolean).join(' · ')}
                          </span>
                        </div>
                        <button
                          type="button"
                          className="text-button"
                          onClick={() => {
                            updateCell(selectedPos, {
                              film: {
                                movieId: film.id,
                                title: film.title,
                                year: film.year,
                                posterUrl: film.posterUrl ?? null,
                                directorName: film.directors?.[0]?.name ?? null,
                              },
                            })
                          }}
                        >
                          {t('grid.selectFilmBtn')}
                        </button>
                      </li>
                    ))}
                  </ul>
                )}
              </aside>
            )}
          </div>
        </>
      )}
    </section>
  )
}
