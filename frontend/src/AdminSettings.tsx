import { useState } from 'react'
import type { FormEvent } from 'react'
import { AdminActionConfirmation } from './AdminActionConfirmation'
import { useAdminRead } from './adminRead'
import { field, writeWithCsrf } from './identity'
import { useI18n } from './i18n'

const api = '/api/admin/settings'
type Settings = {
  revision: number
  registrationPaused: boolean
  maintenanceMode: boolean
  announcement: string | null
}
type Status = { registrationConfigured: boolean; settings: Settings }

export function AdminSettings() {
  const zh = useI18n().locale === 'zh-CN'
  const state = useAdminRead<Status>(api)
  return (
    <section className="hero">
      <h1>{zh ? '站点设置' : 'Settings'}</h1>
      {state.status === 'loading' && <p role="status">{zh ? '正在加载站点设置…' : 'Loading site settings…'}</p>}
      {state.status !== 'ready' && state.status !== 'loading' && <p role="alert">{zh ? '站点设置暂时无法加载。' : 'Site settings could not be loaded.'}</p>}
      {state.status === 'ready' && <SettingsForm status={state.data} zh={zh} />}
    </section>
  )
}

function SettingsForm({ status, zh }: { status: Status; zh: boolean }) {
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
        {zh ? '暂停邀请码注册' : 'Pause invitation registration'}
      </label>
      <p id="registration-setting-status">
        {!registrationConfigured
          ? (zh ? '当前部署未启用注册邮件发送。' : 'Registration email is disabled in this deployment.')
          : effective
            ? (zh ? '当前已开放邀请码注册。' : 'Invitation registration is currently open.')
            : (zh ? '当前已暂停邀请码注册。' : 'Invitation registration is currently paused.')}
      </p>
      <label className="site-setting-toggle">
        <input name="maintenanceMode" type="checkbox" defaultChecked={settings.maintenanceMode}
          aria-describedby="maintenance-setting-help" />
        {zh ? '只读维护模式' : 'Read-only maintenance mode'}
      </label>
      <p id="maintenance-setting-help">
        {zh
          ? '开启后将暂停注册、成员写入及自然语言 AI 请求；登录、找回密码、浏览与管理后台仍可用。'
          : 'Pauses registration, member changes, and natural-language film requests. Sign-in, recovery, browsing, and admin access stay available.'}
      </p>
      <label htmlFor="site-announcement">{zh ? '全站公告' : 'Site announcement'}</label>
      <textarea id="site-announcement" name="announcement" rows={4} maxLength={500}
        aria-describedby="announcement-setting-help" defaultValue={settings.announcement ?? ''} />
      <p id="announcement-setting-help">
        {zh ? '最多 500 字符纯文本；清空内容即可移除公告。' : 'Up to 500 characters of plain text. Clear the field to remove the announcement.'}
      </p>
      <button type="submit">{zh ? '预览变更' : 'Review changes'}</button>
      {pending && <AdminActionConfirmation action="CHANGE_SITE_SETTINGS" targetId={pending.revision + 1}
        title={zh ? '保存站点设置？' : 'Save site settings?'}
        description={zh
          ? (pending.maintenanceMode ? '启用只读维护模式。' : '允许成员正常写入。')
            + (pending.registrationPaused ? '保持暂停邀请注册。' : registrationConfigured && !pending.maintenanceMode ? '开放邀请码注册。' : '注册仍不可用。')
            + (pending.announcement ? '在全站展示公告。' : '清除全站公告。')
          : (pending.maintenanceMode ? 'Enable read-only maintenance. ' : 'Allow member changes. ')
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
