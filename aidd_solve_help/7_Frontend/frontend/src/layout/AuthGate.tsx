import type { ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { useAuth } from '../auth'
import { Icon } from '../ui/Icon'
import { GradientButton } from '../ui/GradientButton'
import { Spinner } from '../ui/Spinner'

type Props = {
  children: ReactNode
  /** Подзаголовок: что недоступно гостю на этой странице. */
  reason?: string
}

/**
 * Гард для приватных страниц. Если пользователь НЕ авторизован — показывает
 * заглушку с CTA на регистрацию. Если авторизован — рендерит children.
 */
export default function AuthGate({ children, reason }: Props) {
  const { token, sessionReady } = useAuth()
  const { t } = useTranslation()
  if (!sessionReady) {
    return (
      <div className="flex justify-center py-20">
        <Spinner />
      </div>
    )
  }
  if (token) return <>{children}</>

  return (
    <div className="px-container-padding pt-8 pb-10 max-w-md mx-auto flex flex-col items-center text-center gap-md">
      <div className="w-20 h-20 rounded-full bg-gradient-cta shadow-cta flex items-center justify-center text-white">
        <Icon name="lock" size={36} filled />
      </div>
      <div className="space-y-sm">
        <h1 className="headline text-h2 font-extrabold text-on-surface">{t('authGate.title')}</h1>
        <p className="text-sm text-on-surface-variant max-w-[280px] mx-auto">
          {reason ?? t('authGate.reason')}
        </p>
      </div>

      <div className="w-full space-y-2 pt-2">
        <Link to="/app/auth/register-request" className="block">
          <GradientButton
            variant="cta"
            fullWidth
            leftIcon={<Icon name="login" size={18} />}
            type="button"
          >
            {t('authGate.register')}
          </GradientButton>
        </Link>
        <Link
          to="/app"
          className="block w-full text-center py-3 text-sm font-semibold text-on-surface-variant hover:text-on-surface transition-colors"
        >
          {t('common.backHome')}
        </Link>
      </div>
    </div>
  )
}
