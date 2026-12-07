import { useEffect, useState } from 'react'

type ReadState<T> = { status: 'loading' | 'invalid' | 'missing' | 'error' } | { status: 'ready'; data: T }

export function useAdminRead<T>(url: string) {
  const [state, setState] = useState<ReadState<T>>({ status: 'loading' })
  useEffect(() => {
    const controller = new AbortController()
    async function load() {
      try {
        const response = await fetch(url, {
          cache: 'no-store',
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(10000)]),
        })
        const next: ReadState<T> = response.ok ? { status: 'ready', data: await response.json() }
          : { status: response.status === 400 ? 'invalid' : response.status === 404 ? 'missing' : 'error' }
        if (!controller.signal.aborted) setState(next)
      } catch {
        if (!controller.signal.aborted) setState({ status: 'error' })
      }
    }
    void load()
    return () => controller.abort()
  }, [url])
  return state
}
