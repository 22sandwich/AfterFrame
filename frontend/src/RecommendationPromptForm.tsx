import type { FormEvent } from 'react'
import { field, useIdentityAction, writeWithCsrf } from './identity'
import { usePrivateRecord } from './ViewingRecords'

export function RecommendationPromptForm() {
  const { pending, error, run } = useIdentityAction()
  const mode = usePrivateRecord<{ mode: 'simulation' | 'openai' }>('/api/me/recommendations/interpret')

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const prompt = field(new FormData(event.currentTarget), 'prompt')
    void run(async () => {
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
            <small>({mode.data.mode === 'openai' ? 'GPT-6 Luna' : 'simulation'})</small>
          )}</span>
          <input name="prompt" type="text" required maxLength={300} disabled={pending}
            aria-describedby="recommendation-prompt-example" />
        </label>
        <button disabled={pending}>{pending ? 'Reading request…' : 'Find films'}</button>
      </div>
      <p className="recommendation-prompt-example" id="recommendation-prompt-example">
        Try “Recommend unwatched films within 120 minutes”.
      </p>
      {error && <p className="notice" role="alert">{error}</p>}
    </form>
  )
}
