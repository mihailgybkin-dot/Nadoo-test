import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { GradientButton } from '../ui/GradientButton'

/** Legacy OTP login — redirect users to password login. */
export default function LoginConfirm() {
  const { t } = useTranslation()
  return (
    <div className="px-5 pt-6 pb-10 max-w-md mx-auto">
      <div className="glass-panel rounded-xl p-6 space-y-4">
        <h1 className="headline text-2xl font-extrabold text-on-surface">{t('auth.legacyLoginTitle')}</h1>
        <p className="text-sm text-on-surface-variant">{t('auth.legacyLoginHint')}</p>
        <Link to="/app/auth/register-request?mode=login">
          <GradientButton variant="cta" fullWidth type="button">
            {t('auth.loginWithPasswordBtn')}
          </GradientButton>
        </Link>
        <p className="text-center text-sm text-on-surface-variant">
          <Link to="/app/auth/forgot-password" className="text-primary font-semibold">
            {t('auth.forgotPassword')}
          </Link>
        </p>
      </div>
    </div>
  )
}
