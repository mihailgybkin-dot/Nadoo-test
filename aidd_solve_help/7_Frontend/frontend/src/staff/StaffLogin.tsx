import { useState, type FormEvent } from 'react'
import { Navigate, useLocation, useNavigate } from 'react-router-dom'
import { Spinner } from '../ui/Spinner'
import { useStaffAuth } from './StaffAuthContext'
import { StaffAuthCard } from './StaffAuthCard'

export default function StaffLogin() {
  const { me, ready, login } = useStaffAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const from = (location.state as { from?: string } | null)?.from

  if (!ready) {
    return (
      <div className="staff-center">
        <Spinner size="lg" />
      </div>
    )
  }
  if (me) {
    return <Navigate to={me.password_change_required ? '/set-password' : from || '/'} replace />
  }

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    if (!email.trim() || !password) return
    setBusy(true)
    setError('')
    try {
      const profile = await login(email, password)
      navigate(profile.password_change_required ? '/set-password' : from || '/', { replace: true })
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось войти')
    } finally {
      setBusy(false)
    }
  }

  return (
    <StaffAuthCard title="Вход в админ-панель" subtitle="Для сотрудников Nadoo">
      <form className="staff-form" onSubmit={(e) => void submit(e)}>
        <label className="staff-field">
          <span>Email</span>
          <input
            type="email"
            autoComplete="username"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            autoFocus
            required
          />
        </label>
        <label className="staff-field">
          <span>Пароль</span>
          <input
            type="password"
            autoComplete="current-password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
          />
        </label>
        {error && <p className="staff-error">{error}</p>}
        <button type="submit" className="staff-btn staff-btn--primary staff-btn--block" disabled={busy || !email.trim() || !password}>
          {busy ? 'Входим…' : 'Войти'}
        </button>
        <p className="staff-hint">
          Нет доступа или забыли пароль — попросите владельца платформы отправить новое приглашение.
        </p>
      </form>
    </StaffAuthCard>
  )
}
