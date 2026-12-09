import { useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { profileChangedEvent, useIdentityAction, writeWithCsrf } from './identity'
import type { Member, MemberProfile } from './identity'
import { usePrivateRecord } from './ViewingRecords'
import { useI18n } from './i18n'

const profilePath = '/api/me/profile'
const avatarPath = `${profilePath}/avatar`
const allowedImageTypes = ['image/jpeg', 'image/png']

export function AccountAvatar({ profile, revision, className = '' }: {
  profile?: MemberProfile; revision: number; className?: string
}) {
  const [failed, setFailed] = useState<number>()
  const initials = profile?.displayName?.split(/\s+/).slice(0, 2)
    .map(word => Array.from(word)[0]).join('').toUpperCase() || 'AF'
  return (
    <span className={`account-avatar ${className}`} aria-hidden="true">
      {profile?.hasAvatar && failed !== revision ? (
        <img src={`${avatarPath}?v=${revision}`} alt="" onError={() => setFailed(revision)} />
      ) : initials}
    </span>
  )
}

export function AccountProfile() {
  const { t } = useI18n()
  const member = usePrivateRecord<Member>('/api/auth/session')
  return (
    <section className="hero">
      <h1>{t('account.title')}</h1>
      {member.status === 'loading' && <p role="status">{t('account.loading')}</p>}
      {member.status === 'guest' && <p><a href="/sign-in">{t('nav.signIn')}</a>{t('account.signInPrompt')}</p>}
      {member.status === 'error' && <p role="alert">{t('account.loadError')}</p>}
      {member.status === 'ready' && member.data && <ProfileEditor key={member.data.id} member={member.data} />}
    </section>
  )
}

function ProfileEditor({ member }: { member: Member }) {
  const { t } = useI18n()
  const [profile, setProfile] = useState(member.profile ?? { displayName: null, hasAvatar: false })
  const [name, setName] = useState(profile.displayName ?? '')
  const [revision, setRevision] = useState(0)
  const [message, setMessage] = useState('')
  const fileInput = useRef<HTMLInputElement>(null)
  const [fileName, setFileName] = useState('')
  const { pending, error, run } = useIdentityAction()

  function updated(next: MemberProfile, confirmation: string) {
    setProfile(next)
    setRevision(previous => previous + 1)
    setMessage(confirmation)
    window.dispatchEvent(new Event(profileChangedEvent))
  }

  function saveName(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setMessage('')
    void run(async () => {
      const displayName = name.trim()
      if (Array.from(displayName).length > 40) throw new Error(t('account.nameTooLong'))
      await writeWithCsrf(profilePath, 'PUT', { displayName })
      setName(displayName)
      updated({ ...profile, displayName: displayName || null }, t('account.nameSaved'))
    })
  }

  function uploadAvatar(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const avatar = new FormData(form).get('avatar')
    setMessage('')
    void run(async () => {
      if (!(avatar instanceof File) || !allowedImageTypes.includes(avatar.type)) throw new Error(t('account.avatarTypeError'))
      if (avatar.size > 2 * 1024 * 1024) throw new Error(t('account.avatarSizeError'))
      await writeWithCsrf(avatarPath, 'PUT', avatar)
      form.reset()
      setFileName('')
      updated({ ...profile, hasAvatar: true }, t('account.avatarSaved'))
    })
  }

  function removeAvatar() {
    setMessage('')
    void run(async () => {
      await writeWithCsrf(avatarPath, 'DELETE')
      updated({ ...profile, hasAvatar: false }, t('account.avatarRemoved'))
    })
  }

  return (
    <div className="profile-editor">
      <AccountAvatar profile={profile} revision={revision} className="profile-avatar" />
      <p>{t('account.visibilityHint')}</p>
      <form className="account-form" onSubmit={saveName}>
        <label>{t('account.displayNameLabel')}<input autoComplete="nickname" value={name} disabled={pending} onChange={event => setName(event.currentTarget.value)} /></label>
        <button disabled={pending}>{t('account.saveNameBtn')}</button>
      </form>
      <form className="account-form" onSubmit={uploadAvatar}>
        <span id="avatar-label">{t('account.avatarLabel')}</span>
        <div className="avatar-file-picker">
          <input ref={fileInput} type="file" name="avatar" accept="image/jpeg,image/png" hidden disabled={pending}
            onChange={event => setFileName(event.currentTarget.files?.[0]?.name ?? '')} />
          <button type="button" disabled={pending} aria-labelledby="avatar-choose avatar-label"
            aria-describedby="avatar-file-status avatar-file-help" onClick={() => fileInput.current?.click()}>
            <span id="avatar-choose">{t('account.chooseFileBtn')}</span>
          </button>
          <span id="avatar-file-status" role="status">{fileName || t('account.noFileSelected')}</span>
        </div>
        <p id="avatar-file-help">{t('account.avatarHelp')}</p>
        <div className="account-links">
          <button type="submit" disabled={pending || !fileName}>{t('account.uploadAvatarBtn')}</button>
          {profile.hasAvatar && <button type="button" className="text-button" disabled={pending} onClick={removeAvatar}>{t('account.removeAvatarBtn')}</button>}
        </div>
      </form>
      {message && <p role="status">{message}</p>}
      {error && <p role="alert">{error}</p>}
      <p className="profile-sign-in">{t('account.signedInAs')} <strong>{member.email}</strong></p>
      <div className="account-links">
        <a href="/my-films">{t('nav.myFilms')}</a>
        <a href="/cinematic-dna">{t('dna.title')}</a>
        <a href="/taste-grid">{t('grid.title')}</a>
        <a href="/reset-password">{t('account.resetPassword')}</a>
      </div>
    </div>
  )
}
