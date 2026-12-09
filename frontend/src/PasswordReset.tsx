import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { field, postIdentity, useIdentityAction } from './identity'
import { useI18n } from './i18n'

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
  const { t } = useI18n()
  const [done, setDone] = useState(false)
  const { pending, error, setError, run } = useIdentityAction()

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const password = field(form, 'password')
    if (token && password !== field(form, 'confirmPassword')) {
      setError(t('auth.passwordsMismatch'))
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
      <h1>{token ? t('auth.newPasswordTitle') : t('auth.resetTitle')}</h1>
      {done ? (
        <div className="notice">
          <p role="status">{token ? t('auth.passwordChanged') : t('auth.resetSent')}</p>
          {token && <a href="/sign-in">{t('auth.signInNewPassword')}</a>}
        </div>
      ) : (
        <form className="account-form" onSubmit={submit}>
          {token ? (
            <>
              <label>{t('auth.newPassword')}<input name="password" type="password" autoComplete="new-password" required /></label>
              <label>{t('auth.confirmPassword')}<input name="confirmPassword" type="password" autoComplete="new-password" required /></label>
            </>
          ) : (
            <label>{t('auth.email')}<input name="email" type="email" autoComplete="email" required /></label>
          )}
          <button disabled={pending}>{pending ? t('common.pleaseWait') : token ? t('auth.changePassword') : t('auth.sendReset')}</button>
          {error && <p role="alert">{error}</p>}
          {token && <a href="/reset-password">{t('auth.requestAnotherReset')}</a>}
        </form>
      )}
    </section>
  )
}
