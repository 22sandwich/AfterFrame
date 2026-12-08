import { useState } from 'react'
import type { FormEvent } from 'react'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { useAdminRead } from './adminRead'
import { field, writeWithCsrf } from './identity'

const api = '/api/admin/settings'
type Settings = {
  revision: number
  registrationPaused: boolean
  maintenanceMode: boolean
  announcement: string | null
}
type Status = { registrationConfigured: boolean; settings: Settings }

export function AdminSettings() {
  const state = useAdminRead<Status>(api)
  return (
    <section className="hero">
      <h1>Settings</h1>
      {state.status === 'loading' && <p role="status">Loading site settings…</p>}
      {state.status !== 'ready' && state.status !== 'loading' && <p role="alert">Site settings could not be loaded.</p>}
      {state.status === 'ready' && <SettingsForm status={state.data} />}
    </section>
  )
}

function SettingsForm({ status }: { status: Status }) {
  const { registrationConfigured, settings } = status
  const [pending, setPending] = useState<Settings>()
  const effective = registrationConfigured && !settings.registrationPaused && !settings.maintenanceMode
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    setPending({
      revision: settings.revision,
      registrationPaused: form.has('registrationPaused'),
      maintenanceMode: form.has('maintenanceMode'),
      announcement: field(form, 'announcement').trim() || null,
    })
  }

  return (
    <form className="account-form" onSubmit={submit}>
      <label className="site-setting-toggle">
        <input name="registrationPaused" type="checkbox" defaultChecked={settings.registrationPaused}
          aria-describedby="registration-setting-status" />
        Pause invitation registration
      </label>
      <p id="registration-setting-status">
        {!registrationConfigured ? 'Registration email is disabled in this deployment.' : effective
          ? 'Invitation registration is currently open.' : 'Invitation registration is currently paused.'}
      </p>
      <label className="site-setting-toggle">
        <input name="maintenanceMode" type="checkbox" defaultChecked={settings.maintenanceMode}
          aria-describedby="maintenance-setting-help" />
        Read-only maintenance mode
      </label>
      <p id="maintenance-setting-help">Pauses registration, member changes, and natural-language film requests. Sign-in, recovery, browsing, and admin access stay available.</p>
      <label htmlFor="site-announcement">Site announcement</label>
      <textarea id="site-announcement" name="announcement" rows={4} maxLength={500}
        aria-describedby="announcement-setting-help" defaultValue={settings.announcement ?? ''} />
      <p id="announcement-setting-help">Up to 500 characters of plain text. Clear the field to remove the announcement.</p>
      <button type="submit">Review changes</button>
      {pending && <AdminActionConfirmation action="CHANGE_SITE_SETTINGS" targetId={pending.revision + 1}
        title="Save site settings?"
        description={
          (pending.maintenanceMode ? 'Enable read-only maintenance. ' : 'Allow member changes. ')
          + (pending.registrationPaused ? 'Keep invitation registration paused. ' :
            registrationConfigured && !pending.maintenanceMode
              ? 'Open invitation registration. ' : 'Registration remains unavailable. ')
          + (pending.announcement ? 'Show the announcement site-wide.' : 'Clear the site announcement.')}
        onClose={() => setPending(undefined)} onConfirm={async token => {
          await writeWithCsrf(api, 'POST', { ...pending, token })
          window.location.reload()
        }} />}
    </form>
  )
}
