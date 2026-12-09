import type { FormEvent } from 'react'
import { field, useIdentityAction, writeWithCsrf } from './identity'
import { usePrivateRecord } from './ViewingRecords'
import { useI18n } from './i18n'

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

export function RecommendationPromptForm<TFilm>({
  mediaScope = 'MOVIE',
  onAskResult,
}: {
  mediaScope?: string
  onAskResult?: (result: AskResult<TFilm>) => void
}) {
  const { t } = useI18n()
  const { pending, error, run } = useIdentityAction()
  const mode = usePrivateRecord<{ mode: 'simulation' | 'openai' }>('/api/me/recommendations/interpret')
  const isLive = mode.status === 'ready' && mode.data?.mode === 'openai'

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const prompt = field(new FormData(event.currentTarget), 'prompt').trim()
    if (!prompt) return
    void run(async () => {
      if (isLive && onAskResult) {
        const response = await writeWithCsrf('/api/me/recommendations/ask', 'POST', { prompt, mediaScope }, 25000)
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
          <span>{t('rec.promptLabel')} {mode.status === 'ready' && mode.data && (
            <small>({isLive ? 'GPT-6 Luna' : t('rec.promptSimulation')})</small>
          )}</span>
          <input name="prompt" type="text" required maxLength={300} disabled={pending}
            placeholder={isLive ? t('rec.promptPlaceholder') : undefined}
            aria-describedby="recommendation-prompt-example" />
        </label>
        <button disabled={pending}>{pending ? t('rec.promptFinding') : t('rec.promptSubmit')}</button>
      </div>
      <p className="recommendation-prompt-example" id="recommendation-prompt-example">
        {isLive ? t('rec.promptHintLive') : t('rec.promptHintSim')}
      </p>
      {error && <p className="notice" role="alert">{error}</p>}
    </form>
  )
}
