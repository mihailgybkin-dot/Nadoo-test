import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { Icon } from '../ui/Icon'
import { BeneficiaryDetailsForm } from '../components/BeneficiaryDetailsForm'

/** ИНН и реквизиты выплат — нужны только для вывода средств (не для верификации). */
export default function WalletBeneficiary() {
  const { t } = useTranslation()
  return (
    <div className="px-container-padding pt-4 pb-10 max-w-md mx-auto space-y-md">
      <div className="flex items-center gap-2">
        <Link
          to="/app/wallet"
          className="w-10 h-10 rounded-full flex items-center justify-center text-primary"
          aria-label={t('wallet.backAria')}
        >
          <Icon name="arrow_back" size={22} />
        </Link>
        <h1 className="headline text-h2 font-extrabold text-on-surface">
          {t('wallet.beneficiaryRequisites')}
        </h1>
      </div>
      <BeneficiaryDetailsForm embedded mode="full" />
    </div>
  )
}
