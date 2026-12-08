import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { currentMember, field, postIdentity, profileChangedEvent, useIdentityAction } from './identity'
import type { Member } from './identity'
import { AccountAvatar } from './AccountProfile'

export function AccountNav({ showCatalog }: { showCatalog: boolean }) {
  const [member, setMember] = useState<Awaited<ReturnType<typeof currentMember>>>()
  const [profileRevision, setProfileRevision] = useState(0)
  const { pending, error, run } = useIdentityAction()

  useEffect(() => {
    let active: AbortController | undefined
    function load() {
      active?.abort()
      const controller = new AbortController()
      active = controller
      currentMember(AbortSignal.any([controller.signal, AbortSignal.timeout(10000)]))
        .then(account => {
          if (controller.signal.aborted) return
          setMember(account)
          setProfileRevision(value => value + 1)
        })
        .catch(() => { if (!controller.signal.aborted) setMember(null) })
    }
    function restore(event: PageTransitionEvent) {
      if (event.persisted) {
        setMember(undefined)
        load()
      }
    }
    load()
    window.addEventListener('pageshow', restore)
    window.addEventListener(profileChangedEvent, load)
    return () => {
      active?.abort()
      window.removeEventListener('pageshow', restore)
      window.removeEventListener(profileChangedEvent, load)
    }
  }, [])

  return (
    <nav className="account-nav" aria-label="Account and catalog">
      {showCatalog && <a href="/" className="catalog-link">Film catalog</a>}
      {member === null && <a href="/sign-in">Sign in</a>}
      {member && (
        <>
          <a href="/recommendations" aria-current={window.location.pathname === '/recommendations' ? 'page' : undefined}>
            Recommendations
          </a>
          <a href="/my-films">My films</a>
          {member.role === 'ADMIN' && <a href="/admin">Admin Console</a>}
          <a className="account-profile-link" href="/account" aria-current={window.location.pathname === '/account' ? 'page' : undefined}>
            <AccountAvatar profile={member.profile} revision={profileRevision} />
            <span className="account-email">{member.profile?.displayName || 'Account'}</span>
          </a>
          <button type="button" disabled={pending} onClick={() => void run(async () => {
            await postIdentity('/api/auth/logout')
            window.location.assign('/')
          })}>{pending ? 'Signing out…' : 'Sign out'}</button>
        </>
      )}
      {error && <p role="alert">{error}</p>}
    </nav>
  )
}

export function SignIn({ accountCreated, registrationOpen }: { accountCreated: boolean; registrationOpen: boolean }) {
  const { pending, error, run } = useIdentityAction()

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    void run(async () => {
      const response = await postIdentity('/api/auth/login', { email: field(form, 'email').trim(), password: field(form, 'password') })
      const member: Member = await response.json()
      window.location.assign(member.onboardingPending ? '/onboarding' : '/')
    })
  }

  return (
    <section className="hero">
      <h1>Sign in</h1>
      {accountCreated && <p className="notice" role="status">Account created. Sign in with your email and password.</p>}
      <form className="account-form" onSubmit={submit}>
        <label>Email address<input name="email" type="email" autoComplete="username" maxLength={254} required /></label>
        <label>Password<input name="password" type="password" autoComplete="current-password" maxLength={256} required /></label>
        <button disabled={pending}>{pending ? 'Signing in…' : 'Sign in'}</button>
        {error && <p role="alert">{error}</p>}
        <div className="account-links">
          {registrationOpen && <a href="/register">Use an invitation</a>}
          <a href="/reset-password">Forgot your password?</a>
        </div>
      </form>
    </section>
  )
}

export function Register() {
  const [invitation, setInvitation] = useState({ email: '', invitationCode: '' })
  const [tokenRequested, setTokenRequested] = useState(false)
  const { pending, error, setError, run } = useIdentityAction()

  function requestToken(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const details = { email: field(form, 'email').trim(), invitationCode: field(form, 'invitationCode').trim() }
    setInvitation(details)
    void run(async () => {
      await postIdentity('/api/auth/register/verify-email', details)
      setTokenRequested(true)
    })
  }

  function createAccount(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const password = field(form, 'password')
    if (password !== field(form, 'confirmPassword')) {
      setError('The passwords do not match.')
      return
    }
    void run(async () => {
      await postIdentity('/api/auth/register', { verificationToken: field(form, 'verificationToken').trim(), password })
      window.location.assign('/sign-in?registered=1')
    })
  }

  return (
    <section className="hero">
      <h1>{tokenRequested ? 'Verify your email' : 'Join AfterFrame'}</h1>
      {tokenRequested ? (
        <form key="verify" className="account-form" onSubmit={createAccount}>
          <p role="status">If your invitation is valid, a verification token will arrive in your inbox.</p>
          <label>Verification token<input name="verificationToken" autoComplete="off" spellCheck={false} maxLength={128} required /></label>
          <label>Password<input name="password" type="password" autoComplete="new-password" maxLength={256} required /></label>
          <label>Confirm password<input name="confirmPassword" type="password" autoComplete="new-password" maxLength={256} required /></label>
          <button disabled={pending}>{pending ? 'Creating account…' : 'Create account'}</button>
          {error && <p role="alert">{error}</p>}
          <button className="text-button" type="button" disabled={pending} onClick={() => {
            setError('')
            setTokenRequested(false)
          }}>Change email or request another token</button>
        </form>
      ) : (
        <form key="invite" className="account-form" onSubmit={requestToken}>
          <label>Invitation code<input name="invitationCode" defaultValue={invitation.invitationCode} autoComplete="off" spellCheck={false} maxLength={128} required /></label>
          <label>Email address<input name="email" type="email" defaultValue={invitation.email} autoComplete="email" maxLength={254} required /></label>
          <button disabled={pending}>{pending ? 'Requesting token…' : 'Send verification email'}</button>
          {error && <p role="alert">{error}</p>}
          <a href="/sign-in">Already a member? Sign in</a>
        </form>
      )}
    </section>
  )
}
