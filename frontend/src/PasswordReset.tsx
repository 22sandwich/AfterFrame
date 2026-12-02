import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { field, postIdentity, useIdentityAction } from './identity'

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
  const [done, setDone] = useState(false)
  const { pending, error, setError, run } = useIdentityAction()

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const password = field(form, 'password')
    if (token && password !== field(form, 'confirmPassword')) {
      setError('The passwords do not match.')
      return
    }

    void run(async () => {
      if (token) await postIdentity('/api/auth/password-reset/confirm', { token, password })
      else await postIdentity('/api/auth/password-reset/request', { email: field(form, 'email').trim() })
      setDone(true)
    })
  }

  return (
    <section className="hero">
      <h1>{token ? 'Choose a new password' : 'Reset your password'}</h1>
      {done ? (
        <div className="notice">
          <p role="status">{token
            ? 'Your password has been changed.'
            : 'If an active account uses that email address, a reset link will arrive shortly.'}</p>
          {token && <a href="/sign-in">Sign in with your new password</a>}
        </div>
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
