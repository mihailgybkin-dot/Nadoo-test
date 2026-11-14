import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { Icon } from '../ui/Icon'

/** Пополнение «на будущее» отключено — оплата при бронировании сделки. */
export default function WalletTopUp() {
  const { t } = useTranslation()
  return (
    <div className="px-container-padding py-xl space-y-lg max-w-lg mx-auto">
      <Link to="/app/wallet" className="inline-flex items-center gap-1 text-sm text-secondary font-bold">
        <Icon name="arrow_back" size={18} /> {t('wallet.cabinet')}
      </Link>
      <div className="glass-panel rounded-card p-lg space-y-3">
        <h1 className="headline text-xl font-extrabold text-on-surface">{t('wallet.topUpDisabledTitle')}</h1>
        <p className="text-sm text-on-surface-variant leading-relaxed">{t('wallet.topUpDisabledHint')}</p>
        <ul className="text-sm text-on-surface-variant list-disc pl-4 space-y-1">
          <li>{t('wallet.topUpRuleShort')}</li>
          <li>{t('wallet.topUpRuleLong')}</li>
        </ul>
        <p className="text-sm text-on-surface-variant">{t('wallet.topUpBindHint')}</p>
        <Link
          to="/app/wallet"
          className="block text-center py-3 rounded-card bg-gradient-emerald text-background font-bold text-sm uppercase tracking-wider"
        >
          {t('wallet.openCabinet')}
        </Link>
      </div>
    </div>
  )
}
