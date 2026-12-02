import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'

export function PasswordReset() {
  const [token, setToken] = useState(readResetToken)
  useEffect(() => {
    function readLink() {
      const nextToken = readResetToken()
      if (nextToken) {
        setToken(nextToken)
        window.history.replaceState(null, '', window.location.pathname + window.location.search)
      }
    }
    readLink()
    window.addEventListener('hashchange', readLink)
    return () => window.removeEventListener('hashchange', readLink)
  }, [])

  return <PasswordResetForm key={token ?? ''} token={token} />
}

function readResetToken() {
  return new URLSearchParams(window.location.hash.slice(1)).get('token')
}

function PasswordResetForm({ token }: { token: string | null }) {
  const [pending, setPending] = useState(false)
  const [done, setDone] = useState(false)
  const [error, setError] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const data = token ? { token, password: form.get('password') } : { email: form.get('email') }
    if (token && form.get('password') !== form.get('confirmPassword')) {
      setError('The passwords do not match.')
      return
    }

    setPending(true)
    setError('')
    try {
      const csrf = await fetch('/api/auth/csrf', { signal: AbortSignal.timeout(10000) })
      if (!csrf.ok) throw new Error()
      const { headerName, token: csrfToken } = await csrf.json()
      const response = await fetch(`/api/auth/password-reset/${token ? 'confirm' : 'request'}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', [headerName]: csrfToken },
        body: JSON.stringify(data),
        signal: AbortSignal.timeout(10000),
      })
      if (response.ok) {
        setDone(true)
      } else if (response.status === 400) {
        const problem = await response.json()
        setError(typeof problem.detail === 'string' ? problem.detail : 'Check your details and try again.')
      } else {
        throw new Error()
      }
    } catch {
      setError('Password reset is temporarily unavailable. Try again later.')
    } finally {
      setPending(false)
    }
  }

  return (
    <section className="hero">
      <h1>{token ? 'Choose a new password' : 'Reset your password'}</h1>
      {done ? (
        <p className="notice" role="status">{token
          ? 'Your password has been changed. Sign in again with your new password.'
          : 'If an active account uses that email address, a reset link will arrive shortly.'}</p>
      ) : (
        <form className="account-form" onSubmit={submit}>
          {token ? (
            <>
              <label>New password<input name="password" type="password" autoComplete="new-password" required /></label>
              <label>Confirm password<input name="confirmPassword" type="password" autoComplete="new-password" required /></label>
            </>
          ) : (
            <label>Email address<input name="email" type="email" autoComplete="email" required /></label>
          )}
          <button disabled={pending}>{pending ? 'Please wait…' : token ? 'Change password' : 'Send reset link'}</button>
          {error && <p role="alert">{error}</p>}
          {token && <a href="/reset-password">Request another reset link</a>}
        </form>
      )}
    </section>
  )
}
