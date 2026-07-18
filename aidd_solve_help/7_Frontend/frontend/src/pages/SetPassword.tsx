import { useState } from 'react'
import { useNavigate, useLocation } from 'react-router-dom'
import { api } from '../auth'
import { isChildAgeFromDob } from '../lib/childProfile'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'

const fieldClass =
  'w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-3 text-sm placeholder:text-on-surface-variant/40 focus:outline-none focus:ring-2 focus:ring-primary/50 focus:border-primary'

export default function SetPassword() {
  const location = useLocation()
  const state = (location.state as { fromForgot?: boolean; setupPinNext?: boolean } | null) ?? {}
  const [password, setPassword] = useState('')
  const [passwordConfirm, setPasswordConfirm] = useState('')
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const navigate = useNavigate()

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    setError('')
    if (password.length < 8) {
      setError('Пароль должен содержать не менее 8 символов')
      return
    }
    if (password !== passwordConfirm) {
      setError('Пароли не совпадают')
      return
    }
    setLoading(true)
    try {
      await api.post('/v1/auth/set-password', { password })
      if (state.fromForgot || state.setupPinNext) {
        navigate('/app/auth/pin-setup', { replace: true })
        return
      }
      const me = await api.get<{ date_of_birth?: string; child_account_mode?: boolean }>('/v1/users/me')
      const child =
        me.child_account_mode || (me.date_of_birth ? isChildAgeFromDob(me.date_of_birth) : false)
      navigate(child ? '/app/child/onboarding' : '/app/profile', { replace: true })
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось сохранить пароль')
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="px-5 pt-6 pb-10 max-w-md mx-auto">
      <div className="glass-panel rounded-xl p-6 space-y-4">
        <div className="space-y-1">
          <h1 className="headline text-2xl font-extrabold text-on-surface">Новый пароль</h1>
          <p className="text-sm text-on-surface-variant">
            Задайте пароль для входа на app.nadoo.ru — дальше коды из писем не понадобятся.
          </p>
        </div>
        <form onSubmit={submit} className="space-y-3">
          <div>
            <label className="text-xs text-on-surface-variant block mb-1">Новый пароль</label>
            <input
              type="password"
              required
              className={fieldClass}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="Не менее 8 символов"
              autoComplete="new-password"
              minLength={8}
            />
          </div>
          <div>
            <label className="text-xs text-on-surface-variant block mb-1">Повторите пароль</label>
            <input
              type="password"
              required
              className={fieldClass}
              value={passwordConfirm}
              onChange={(e) => setPasswordConfirm(e.target.value)}
              placeholder="Ещё раз"
              autoComplete="new-password"
              minLength={8}
            />
          </div>
          {error && (
            <div className="rounded-lg border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
              <Icon name="error_outline" size={16} className="mr-1 align-text-bottom" />
              {error}
            </div>
          )}
          <GradientButton variant="cta" fullWidth disabled={loading} type="submit">
            {loading ? 'Сохраняем…' : 'Сохранить пароль'}
          </GradientButton>
        </form>
      </div>
    </div>
  )
}
