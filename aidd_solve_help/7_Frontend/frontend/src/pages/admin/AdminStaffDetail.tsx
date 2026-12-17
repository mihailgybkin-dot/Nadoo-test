import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { adminPath } from '../../lib/adminPaths'
import { staffAdminApi, type StaffCard } from '../../lib/adminApi'
import { formatStaffDate, staffRoleLabel, staffStatusLabel, staffStatusTone } from '../../lib/staffRoles'
import { Icon } from '../../ui/Icon'
import { Modal } from '../../ui/Modal'
import { Spinner } from '../../ui/Spinner'

type Confirm = 'reset' | 'disable' | null

export default function AdminStaffDetail() {
  const { staffId } = useParams<{ staffId: string }>()
  const [card, setCard] = useState<StaffCard | null>(null)
  const [loadError, setLoadError] = useState('')
  const [draftRole, setDraftRole] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const [confirm, setConfirm] = useState<Confirm>(null)
  const [reason, setReason] = useState('')

  const apply = (c: StaffCard) => {
    setCard(c)
    setDraftRole(c.role)
  }

  useEffect(() => {
    if (!staffId) return
    staffAdminApi
      .get(staffId)
      .then((c) => {
        apply(c)
        setLoadError('')
      })
      .catch((e) => setLoadError(e instanceof Error ? e.message : 'Не удалось загрузить сотрудника'))
  }, [staffId])

  const run = async (action: () => Promise<StaffCard>, success: (c: StaffCard) => string) => {
    setBusy(true)
    setMessage('')
    setError('')
    try {
      const c = await action()
      apply(c)
      setMessage(success(c))
      setConfirm(null)
      setReason('')
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Действие не выполнено')
    } finally {
      setBusy(false)
    }
  }

  const back = (
    <Link to={adminPath('/staff')} className="staff-back">
      <Icon name="arrow_back" size={18} /> Сотрудники
    </Link>
  )

  if (loadError && !card) {
    return (
      <div>
        {back}
        <p className="staff-error">{loadError}</p>
      </div>
    )
  }
  if (!card || !staffId) {
    return (
      <div className="staff-center">
        <Spinner />
      </div>
    )
  }

  const actions = card.actions ?? {}
  const roles = card.assignable_roles ?? []
  const emailResult = (c: StaffCard) =>
    c.status === 'EMAIL_FAILED' ? 'Письмо не отправлено — попробуйте ещё раз позже.' : `Письмо отправлено на ${c.email}.`

  return (
    <div style={{ maxWidth: 880 }}>
      {back}

      {message && <p className="staff-ok" style={{ marginBottom: 16 }}>{message}</p>}
      {error && <p className="staff-error" style={{ marginBottom: 16 }}>{error}</p>}

      <div className="staff-card staff-card--pad" style={{ marginBottom: 16 }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 18, flexWrap: 'wrap' }}>
          <h2 className="headline" style={{ margin: 0, fontSize: 20, fontWeight: 800 }}>
            {card.display_name || card.email}
          </h2>
          <span className={staffStatusTone(card.status)}>{staffStatusLabel(card.status)}</span>
          {card.is_self && <span className="staff-badge">это вы</span>}
        </div>
        <dl className="staff-dl">
          <dt>Email</dt>
          <dd>{card.email}</dd>
          <dt>Роль</dt>
          <dd>{staffRoleLabel(card.role)}</dd>
          <dt>Пригласил</dt>
          <dd>{card.invited_by_name || '—'}</dd>
          <dt>Приглашён</dt>
          <dd>{formatStaffDate(card.invited_at)}</dd>
          {card.invite_expires_at && (
            <>
              <dt>Одноразовый пароль до</dt>
              <dd>{formatStaffDate(card.invite_expires_at)}</dd>
            </>
          )}
          <dt>Последний вход</dt>
          <dd>{formatStaffDate(card.last_login_at)}</dd>
          <dt>Пароль изменён</dt>
          <dd>{formatStaffDate(card.password_changed_at)}</dd>
          {card.disabled_at && (
            <>
              <dt>Отключён</dt>
              <dd>{formatStaffDate(card.disabled_at)}</dd>
            </>
          )}
        </dl>
      </div>

      {card.is_owner ? (
        <p className="staff-table__muted">Доступ владельца платформы изменить нельзя.</p>
      ) : card.is_self ? (
        <p className="staff-table__muted">Собственный доступ здесь не меняется. Пароль — кнопкой с ключом в шапке.</p>
      ) : (
        <>
          {actions.set_role && roles.length > 0 && (
            <div className="staff-card staff-card--pad" style={{ marginBottom: 16 }}>
              <p style={{ margin: '0 0 10px', fontWeight: 700 }}>Роль</p>
              <div className="staff-chip-row" style={{ marginBottom: 12 }}>
                {!roles.includes(card.role) && (
                  <button type="button" className={`staff-chip${draftRole === card.role ? ' is-active' : ''}`} disabled>
                    {staffRoleLabel(card.role)}
                  </button>
                )}
                {roles.map((r) => (
                  <button
                    key={r}
                    type="button"
                    className={`staff-chip${draftRole === r ? ' is-active' : ''}`}
                    disabled={busy}
                    onClick={() => setDraftRole(r)}
                  >
                    {staffRoleLabel(r)}
                  </button>
                ))}
              </div>
              <div className="staff-actions">
                <button
                  type="button"
                  className="staff-btn staff-btn--primary"
                  disabled={busy || draftRole === card.role}
                  onClick={() =>
                    void run(() => staffAdminApi.setRole(staffId, draftRole), (c) => `Роль изменена: ${staffRoleLabel(c.role)}`)
                  }
                >
                  Сохранить роль
                </button>
              </div>
            </div>
          )}

          <div className="staff-actions">
            {actions.resend_invite && (
              <button
                type="button"
                className="staff-btn staff-btn--ghost"
                disabled={busy}
                onClick={() => void run(() => staffAdminApi.resendInvite(staffId), emailResult)}
              >
                <Icon name="forward_to_inbox" size={18} />
                Отправить приглашение повторно
              </button>
            )}
            {actions.reset_password && (
              <button type="button" className="staff-btn staff-btn--ghost" disabled={busy} onClick={() => setConfirm('reset')}>
                <Icon name="lock_reset" size={18} />
                Сбросить пароль
              </button>
            )}
            {actions.disable && (
              <button type="button" className="staff-btn staff-btn--danger" disabled={busy} onClick={() => setConfirm('disable')}>
                <Icon name="block" size={18} />
                Отключить доступ
              </button>
            )}
            {actions.enable && (
              <button
                type="button"
                className="staff-btn staff-btn--primary"
                disabled={busy}
                onClick={() => void run(() => staffAdminApi.enable(staffId), () => 'Доступ включён')}
              >
                <Icon name="check_circle" size={18} />
                Включить доступ
              </button>
            )}
          </div>
        </>
      )}

      <Modal
        open={confirm !== null}
        onClose={() => setConfirm(null)}
        title={confirm === 'reset' ? 'Сбросить пароль?' : 'Отключить доступ?'}
        size="md"
      >
        <div className="staff-form">
          {confirm === 'reset' ? (
            <p style={{ margin: 0, fontSize: 14 }}>
              Текущий пароль и все сессии {card.email} перестанут действовать. На почту уйдёт новый одноразовый пароль.
            </p>
          ) : (
            <>
              <p style={{ margin: 0, fontSize: 14 }}>
                Сотрудник сразу потеряет доступ к панели, все его сессии будут завершены.
              </p>
              <label className="staff-field">
                <span>Причина (необязательно)</span>
                <textarea rows={3} value={reason} onChange={(e) => setReason(e.target.value)} />
              </label>
            </>
          )}
          <div className="staff-actions" style={{ justifyContent: 'flex-end' }}>
            <button type="button" className="staff-btn staff-btn--ghost" onClick={() => setConfirm(null)}>
              Отмена
            </button>
            {confirm === 'reset' ? (
              <button
                type="button"
                className="staff-btn staff-btn--primary"
                disabled={busy}
                onClick={() => void run(() => staffAdminApi.resetPassword(staffId), emailResult)}
              >
                Сбросить
              </button>
            ) : (
              <button
                type="button"
                className="staff-btn staff-btn--danger"
                disabled={busy}
                onClick={() => void run(() => staffAdminApi.disable(staffId, reason.trim() || undefined), () => 'Доступ отключён')}
              >
                Отключить
              </button>
            )}
          </div>
        </div>
      </Modal>
    </div>
  )
}
