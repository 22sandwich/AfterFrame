import { useState } from 'react'

export type MemberProfile = {
  displayName: string | null
  hasAvatar: boolean
  preferredLocale?: string
  directorRankingNavVisible?: boolean
  directorRankingShareVisible?: boolean
}
export type Member = { id: number; email: string; role: string; onboardingPending?: boolean; profile?: MemberProfile }
export const profileChangedEvent = 'afterframe-profile-changed'

const unavailable = 'The account service is temporarily unavailable. Try again later.'

export async function currentMember(signal: AbortSignal): Promise<Member | null> {
  const response = await fetch('/api/auth/session', { signal, cache: 'no-store' })
  return response.ok ? response.json() : null
}

export async function postIdentity(path: string, data: Record<string, string | number> = {}) {
  return writeWithCsrf(path, 'POST', data)
}

export async function writeWithCsrf(
  path: string,
  method: 'POST' | 'PUT' | 'PATCH' | 'DELETE',
  data?: Record<string, unknown> | Blob,
  timeoutMs = 10000,
) {
  const response = await send(path, method, data, timeoutMs).catch(() => { throw new Error(unavailable) })
  if (response.ok) return response
  if (response.status === 403) {
    throw new Error('Your session has changed. Try again.')
  }
  if ([400, 401, 404, 409, 413, 415, 429, 502, 503].includes(response.status)) {
    const problem = await response.json().catch(() => null)
    if (typeof problem?.detail === 'string') throw new Error(problem.detail)
  }
  if (response.status === 401) throw new Error('Sign in again to continue.')
  throw new Error(unavailable)
}

async function send(path: string, method: string, data: Record<string, unknown> | Blob | undefined, timeoutMs: number) {
  const csrf = await fetch('/api/auth/csrf', {
    cache: 'no-store',
    signal: AbortSignal.timeout(10000),
  })
  if (!csrf.ok) throw new Error()
  const { headerName, token } = await csrf.json()
  const binary = data instanceof Blob
  return fetch(path, {
    method,
    headers: { 'Content-Type': binary ? data.type : 'application/json', [headerName]: token },
    body: binary ? data : JSON.stringify(data),
    signal: AbortSignal.timeout(timeoutMs),
  })
}

export function field(form: FormData, name: string) {
  return String(form.get(name) ?? '')
}

export function useIdentityAction() {
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')

  async function run(action: () => Promise<void>) {
    if (pending) return
    setPending(true)
    setError('')
    try {
      await action()
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : unavailable)
    } finally {
      setPending(false)
    }
  }

  return { pending, error, setError, run }
}
