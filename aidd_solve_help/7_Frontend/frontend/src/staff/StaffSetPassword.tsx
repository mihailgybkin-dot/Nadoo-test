import { useState, type FormEvent } from 'react'
import { Navigate, useNavigate } from 'react-router-dom'
import { Spinner } from '../ui/Spinner'
import { useStaffAuth } from './StaffAuthContext'
import { StaffAuthCard } from './StaffAuthCard'
import { PasswordRequirements, isStaffPasswordValid } from './passwordPolicy'

export default function StaffSetPassword() {
  const { me, ready, setPassword, logout } = useStaffAuth()
  const navigate = useNavigate()
  const [password, setPw] = useState('')
  const [confirm, setConfirm] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  if (!ready) {
    return (
      <div className="staff-center">
        <Spinner size="lg" />
      </div>
    )
  }
  if (!me) return <Navigate to="/login" replace />
  if (!me.password_change_required) return <Navigate to="/" replace />

  const expired = me.password_change_reason === 'expired'
  const canSubmit = isStaffPasswordValid(password) && password === confirm && !busy

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    if (!canSubmit) return
    setBusy(true)
    setError('')
    try {
      await setPassword(password)
      navigate('/', { replace: true })
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось сохранить пароль')
    } finally {
      setBusy(false)
    }
  }

  return (
    <StaffAuthCard
      title={expired ? 'Пароль устарел' : 'Задайте свой пароль'}
      subtitle={
        expired
          ? 'С последней смены прошло больше 3 месяцев. Придумайте новый пароль, чтобы продолжить.'
          : 'Вы вошли по одноразовому паролю. Замените его на свой — после этого откроются разделы панели.'
      }
    >
      <p className="staff-hint staff-hint--top">{me.email}</p>
      <form className="staff-form" onSubmit={(e) => void submit(e)}>
        <label className="staff-field">
          <span>Новый пароль</span>
          <input
            type="password"
            autoComplete="new-password"
            value={password}
            onChange={(e) => setPw(e.target.value)}
            maxLength={20}
            autoFocus
          />
        </label>
        <label className="staff-field">
          <span>Повторите пароль</span>
          <input
            type="password"
            autoComplete="new-password"
            value={confirm}
            onChange={(e) => setConfirm(e.target.value)}
            maxLength={20}
          />
        </label>
        <PasswordRequirements password={password} confirm={confirm} />
        {error && <p className="staff-error">{error}</p>}
        <button type="submit" className="staff-btn staff-btn--primary staff-btn--block" disabled={!canSubmit}>
          {busy ? 'Сохраняем…' : 'Сохранить пароль'}
        </button>
        <button
          type="button"
          className="staff-btn staff-btn--ghost staff-btn--block"
          onClick={() => void logout().then(() => navigate('/login', { replace: true }))}
        >
          Выйти
        </button>
      </form>
    </StaffAuthCard>
  )
}
