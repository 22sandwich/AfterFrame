import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { currentMember, field, postIdentity, profileChangedEvent, useIdentityAction } from './identity'
import type { Member } from './identity'
import { AccountAvatar } from './AccountProfile'
import { LanguageSwitcher, useI18n } from './i18n'

export function AccountNav({ showCatalog: _showCatalog = true }: { showCatalog?: boolean }) {
  const { t, syncAccountLocale } = useI18n()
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
          if (account?.profile?.preferredLocale) {
            syncAccountLocale(account.profile.preferredLocale)
          }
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
    <nav className="account-nav" aria-label={t('nav.aria')}>
      <a href="/" className="catalog-link" aria-current={window.location.pathname === '/' || window.location.pathname === '/series' ? 'page' : undefined}>
        {t('nav.catalog')}
      </a>
      {member === null && <a href="/sign-in">{t('nav.signIn')}</a>}
      {member && (
        <>
          <a href="/recommendations" aria-current={window.location.pathname === '/recommendations' ? 'page' : undefined}>
            {t('nav.recommendations')}
          </a>
          <a href="/my-films" aria-current={window.location.pathname === '/my-films' ? 'page' : undefined}>
            {t('nav.myFilms')}
          </a>
          <a href="/collections" aria-current={window.location.pathname.startsWith('/collections') ? 'page' : undefined}>
            {t('nav.collections')}
          </a>
          {member.profile?.directorRankingNavVisible !== false && (
            <a href="/my-directors" aria-current={window.location.pathname === '/my-directors' ? 'page' : undefined}>
              {t('nav.myDirectors')}
            </a>
          )}
          <a href="/friends" aria-current={window.location.pathname === '/friends' ? 'page' : undefined}>
            {t('nav.friends')}
          </a>
          {member.role === 'ADMIN' && (
            <a href="/admin" aria-current={window.location.pathname.startsWith('/admin') ? 'page' : undefined}>
              {t('nav.admin')}
            </a>
          )}
          <a className="account-profile-link" href="/account" aria-current={window.location.pathname === '/account' ? 'page' : undefined}>
            <AccountAvatar profile={member.profile} revision={profileRevision} />
            <span className="account-email">{member.profile?.displayName || t('nav.account')}</span>
          </a>
          <button type="button" disabled={pending} onClick={() => void run(async () => {
            await postIdentity('/api/auth/logout')
            window.location.assign('/')
          })}>{pending ? t('nav.signingOut') : t('nav.signOut')}</button>
        </>
      )}
      <LanguageSwitcher signedIn={Boolean(member)} />
      {error && <p role="alert">{error}</p>}
    </nav>
  )
}

export function SignIn({ accountCreated, registrationOpen }: { accountCreated: boolean; registrationOpen: boolean }) {
  const { t } = useI18n()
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
      <h1>{t('auth.signInTitle')}</h1>
      {accountCreated && <p className="notice" role="status">{t('auth.accountCreated')}</p>}
      <form className="account-form" onSubmit={submit}>
        <label>{t('auth.email')}<input name="email" type="email" autoComplete="username" maxLength={254} required /></label>
        <label>{t('auth.password')}<input name="password" type="password" autoComplete="current-password" maxLength={256} required /></label>
        <button disabled={pending}>{pending ? t('auth.signingIn') : t('auth.signInTitle')}</button>
        {error && <p role="alert">{error}</p>}
        <div className="account-links">
          {registrationOpen && <a href="/register">{t('auth.useInvitation')}</a>}
          <a href="/reset-password">{t('auth.forgotPassword')}</a>
        </div>
      </form>
    </section>
  )
}

export function Register() {
  const { t } = useI18n()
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
      setError(t('auth.passwordsMismatch'))
      return
    }
    const displayName = field(form, 'displayName').trim()
    void run(async () => {
      await postIdentity('/api/auth/register', {
        verificationToken: field(form, 'verificationToken').trim(),
        displayName,
        password,
      })
      window.location.assign('/sign-in?registered=1')
    })
  }

  return (
    <section className="hero">
      <h1>{tokenRequested ? t('auth.verifyTitle') : t('auth.joinTitle')}</h1>
      {tokenRequested ? (
        <form key="verify" className="account-form" onSubmit={createAccount}>
          <p role="status">{t('auth.verifySent')}</p>
          <label>{t('auth.verificationToken')}<input name="verificationToken" autoComplete="off" spellCheck={false} maxLength={128} required /></label>
          <label>{t('auth.displayName')}<input name="displayName" autoComplete="nickname" minLength={2} maxLength={60} placeholder={t('auth.displayNamePlaceholder')} required /></label>
          <label>{t('auth.password')}<input name="password" type="password" autoComplete="new-password" maxLength={256} required /></label>
          <label>{t('auth.confirmPassword')}<input name="confirmPassword" type="password" autoComplete="new-password" maxLength={256} required /></label>
          <button disabled={pending}>{pending ? t('auth.creatingAccount') : t('auth.createAccount')}</button>
          {error && <p role="alert">{error}</p>}
          <button className="text-button" type="button" disabled={pending} onClick={() => {
            setError('')
            setTokenRequested(false)
          }}>{t('auth.changeEmail')}</button>
        </form>
      ) : (
        <form key="invite" className="account-form" onSubmit={requestToken}>
          <label>{t('auth.invitationCode')}<input name="invitationCode" defaultValue={invitation.invitationCode} autoComplete="off" spellCheck={false} maxLength={128} required /></label>
          <label>{t('auth.email')}<input name="email" type="email" defaultValue={invitation.email} autoComplete="email" maxLength={254} required /></label>
          <button disabled={pending}>{pending ? t('auth.requestingToken') : t('auth.sendVerification')}</button>
          {error && <p role="alert">{error}</p>}
          <a href="/sign-in">{t('auth.alreadyMember')}</a>
        </form>
      )}
    </section>
  )
}
