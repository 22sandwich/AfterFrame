import type { FormEvent } from 'react'
import { field, useIdentityAction, writeWithCsrf } from './identity'
import { usePrivateRecord } from './ViewingRecords'

export type AskFilters = {
  maxRuntimeMinutes: number | null
  minYear: number | null
  maxYear: number | null
  languages: string[]
  countries: string[]
  keywords: string[]
}

export type AskResult<TFilm> = {
  prompt: string
  filters: AskFilters
  items: TFilm[]
  reasons: Readonly<Partial<Record<number, string>>>
  notice: string | null
}

export function RecommendationPromptForm<TFilm>({ onAskResult }: { onAskResult?: (result: AskResult<TFilm>) => void }) {
  const { pending, error, run } = useIdentityAction()
  const mode = usePrivateRecord<{ mode: 'simulation' | 'openai' }>('/api/me/recommendations/interpret')
  const isLive = mode.status === 'ready' && mode.data?.mode === 'openai'

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const prompt = field(new FormData(event.currentTarget), 'prompt').trim()
    if (!prompt) return
    void run(async () => {
      if (isLive && onAskResult) {
        const response = await writeWithCsrf('/api/me/recommendations/ask', 'POST', { prompt }, 25000)
        const data: Omit<AskResult<TFilm>, 'prompt'> = await response.json()
        onAskResult({ ...data, prompt })
        return
      }
      const response = await writeWithCsrf('/api/me/recommendations/interpret', 'POST', { prompt })
      const { maxRuntimeMinutes }: { maxRuntimeMinutes: number } = await response.json()
      const query = new URLSearchParams({ maxRuntimeMinutes: String(maxRuntimeMinutes) })
      window.location.assign(`/recommendations?${query}`)
    })
  }

  return (
    <form className="recommendation-prompt" onSubmit={submit}>
      <div className="recommendation-prompt-controls">
        <label>
          <span>Ask for films {mode.status === 'ready' && mode.data && (
            <small>({isLive ? 'GPT-6 Luna' : 'simulation'})</small>
          )}</span>
          <input name="prompt" type="text" required maxLength={300} disabled={pending}
            placeholder={isLive ? 'e.g. 1990s Hong Kong drama under 120 minutes' : undefined}
            aria-describedby="recommendation-prompt-example" />
        </label>
        <button disabled={pending}>{pending ? 'Finding films…' : 'Find films'}</button>
      </div>
      <p className="recommendation-prompt-example" id="recommendation-prompt-example">
        {isLive
          ? 'Ask by genre, decade, country, director, mood, or runtime (English, Chinese, Spanish, or Japanese).'
          : 'Try “Recommend unwatched films within 120 minutes”.'}
      </p>
      {error && <p className="notice" role="alert">{error}</p>}
    </form>
  )
}
