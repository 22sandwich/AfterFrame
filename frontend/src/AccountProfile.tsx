import { useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { profileChangedEvent, useIdentityAction, writeWithCsrf } from './identity'
import type { Member, MemberProfile } from './identity'
import { usePrivateRecord } from './ViewingRecords'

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
  const member = usePrivateRecord<Member>('/api/auth/session')
  return (
    <section className="hero">
      <h1>Account</h1>
      {member.status === 'loading' && <p role="status">Loading your profile…</p>}
      {member.status === 'guest' && <p><a href="/sign-in">Sign in</a> to manage your profile.</p>}
      {member.status === 'error' && <p role="alert">Your profile could not be loaded.</p>}
      {member.status === 'ready' && member.data && <ProfileEditor key={member.data.id} member={member.data} />}
    </section>
  )
}

function ProfileEditor({ member }: { member: Member }) {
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
      if (Array.from(displayName).length > 40) throw new Error('Use up to 40 characters for your display name.')
      await writeWithCsrf(profilePath, 'PUT', { displayName })
      setName(displayName)
      updated({ ...profile, displayName: displayName || null }, 'Display name saved.')
    })
  }

  function uploadAvatar(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const avatar = new FormData(form).get('avatar')
    setMessage('')
    void run(async () => {
      if (!(avatar instanceof File) || !allowedImageTypes.includes(avatar.type)) throw new Error('Choose a JPEG or PNG image.')
      if (avatar.size > 2 * 1024 * 1024) throw new Error('Choose an image no larger than 2 MB.')
      await writeWithCsrf(avatarPath, 'PUT', avatar)
      form.reset()
      setFileName('')
      updated({ ...profile, hasAvatar: true }, 'Avatar saved.')
    })
  }

  function removeAvatar() {
    setMessage('')
    void run(async () => {
      await writeWithCsrf(avatarPath, 'DELETE')
      updated({ ...profile, hasAvatar: false }, 'Avatar removed.')
    })
  }

  return (
    <div className="profile-editor">
      <AccountAvatar profile={profile} revision={revision} className="profile-avatar" />
      <p>Your display name and avatar are visible only to you.</p>
      <form className="account-form" onSubmit={saveName}>
        <label>Display name<input autoComplete="nickname" value={name} disabled={pending} onChange={event => setName(event.currentTarget.value)} /></label>
        <button disabled={pending}>Save display name</button>
      </form>
      <form className="account-form" onSubmit={uploadAvatar}>
        <span id="avatar-label">Avatar</span>
        <div className="avatar-file-picker">
          <input ref={fileInput} type="file" name="avatar" accept="image/jpeg,image/png" hidden disabled={pending}
            onChange={event => setFileName(event.currentTarget.files?.[0]?.name ?? '')} />
          <button type="button" disabled={pending} aria-labelledby="avatar-choose avatar-label"
            aria-describedby="avatar-file-status avatar-file-help" onClick={() => fileInput.current?.click()}>
            <span id="avatar-choose">Choose file</span>
          </button>
          <span id="avatar-file-status" role="status">{fileName || 'No file selected'}</span>
        </div>
        <p id="avatar-file-help">JPEG or PNG, up to 2 MB and 4096 pixels per side.</p>
        <div className="account-links">
          <button type="submit" disabled={pending || !fileName}>Upload avatar</button>
          {profile.hasAvatar && <button type="button" className="text-button" disabled={pending} onClick={removeAvatar}>Remove avatar</button>}
        </div>
      </form>
      {message && <p role="status">{message}</p>}
      {error && <p role="alert">{error}</p>}
      <p className="profile-sign-in">Signed in as <strong>{member.email}</strong></p>
      <div className="account-links"><a href="/my-films">My films</a><a href="/cinematic-dna">Cinematic DNA</a><a href="/taste-grid">Movie Taste Grid</a><a href="/reset-password">Reset password</a></div>
    </div>
  )
}
