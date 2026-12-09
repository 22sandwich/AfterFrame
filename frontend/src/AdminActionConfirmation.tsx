import { useEffect, useId, useRef } from 'react'
import { postIdentity, useIdentityAction } from './identity'
import { useI18n } from './i18n'

type ConfirmationAction = 'REVOKE_INVITATION' | 'DISABLE_MEMBER' | 'RESTORE_MEMBER' | 'APPLY_CATALOG_IMPORT' | 'APPROVE_CATALOG_ASSET' | 'WITHDRAW_CATALOG_ASSET' | 'CHANGE_AI_POLICY' | 'RECORD_RECOVERY_EVIDENCE' | 'CHANGE_SITE_SETTINGS'

export function AdminActionConfirmation({ action, targetId, title, description, onConfirm, onClose }: {
  action: ConfirmationAction
  targetId: number
  title: string
  description: string
  onConfirm: (token: string) => Promise<void>
  onClose: () => void
}) {
  const zh = useI18n().locale === 'zh-CN'
  const dialog = useRef<HTMLDialogElement>(null)
  const titleId = useId()
  const descriptionId = useId()
  const { pending, error, run } = useIdentityAction()

  useEffect(() => {
    const element = dialog.current
    element?.showModal()
    return () => { element?.close() }
  }, [])

  return (
    <dialog ref={dialog} className="admin-confirmation" aria-labelledby={titleId} aria-describedby={descriptionId}
      onCancel={event => { event.preventDefault(); if (!pending) onClose() }}>
      <h2 id={titleId}>{title}</h2>
      <p id={descriptionId}>{description}</p>
      {error && <p role="alert">{error}</p>}
      <div className="account-links">
        <button type="button" autoFocus disabled={pending} onClick={onClose}>{zh ? '取消' : 'Cancel'}</button>
        <button type="button" disabled={pending} onClick={() => void run(async () => {
          const response = await postIdentity('/api/admin/confirmations', { action, targetId })
          const { token }: { token: string } = await response.json()
          await onConfirm(token)
          onClose()
        })}>{pending ? (zh ? '正在执行…' : 'Applying…') : (zh ? '确认' : 'Confirm')}</button>
      </div>
    </dialog>
  )
}
