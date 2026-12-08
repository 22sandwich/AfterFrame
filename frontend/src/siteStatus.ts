import { useEffect, useState } from 'react'

export type SiteStatus = { registrationOpen: boolean; maintenanceMode: boolean; announcement: string | null }

export function useSiteStatus() {
  const [status, setStatus] = useState<SiteStatus | null>()
  useEffect(() => {
    let active: AbortController | undefined
    async function load() {
      active?.abort()
      const request = new AbortController()
      active = request
      try {
        const response = await fetch('/api/site/status', {
          cache: 'no-store',
          signal: AbortSignal.any([request.signal, AbortSignal.timeout(10000)]),
        })
        const current = response.ok ? await response.json() as SiteStatus : null
        if (!request.signal.aborted) setStatus(current)
      } catch {
        if (!request.signal.aborted) setStatus(null)
      }
    }

    function restore(event: PageTransitionEvent) {
      if (event.persisted) void load()
    }

    void load()
    window.addEventListener('focus', load)
    window.addEventListener('pageshow', restore)
    return () => {
      active?.abort()
      window.removeEventListener('focus', load)
      window.removeEventListener('pageshow', restore)
    }
  }, [])
  return status
}
