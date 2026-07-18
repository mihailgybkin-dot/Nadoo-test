import { Link } from 'react-router-dom'
import { GradientButton } from '../ui/GradientButton'

/** Legacy OTP login — redirect users to password login. */
export default function LoginConfirm() {
  return (
    <div className="px-5 pt-6 pb-10 max-w-md mx-auto">
      <div className="glass-panel rounded-xl p-6 space-y-4">
        <h1 className="headline text-2xl font-extrabold text-on-surface">Вход по паролю</h1>
        <p className="text-sm text-on-surface-variant">
          Теперь вход идёт по email и паролю. Если пароля ещё нет или вы его забыли — восстановите через код
          из письма.
        </p>
        <Link to="/app/auth/register-request?mode=login">
          <GradientButton variant="cta" fullWidth type="button">
            Войти с паролем
          </GradientButton>
        </Link>
        <p className="text-center text-sm text-on-surface-variant">
          <Link to="/app/auth/forgot-password" className="text-primary font-semibold">
            Забыли пароль?
          </Link>
        </p>
      </div>
    </div>
  )
}
