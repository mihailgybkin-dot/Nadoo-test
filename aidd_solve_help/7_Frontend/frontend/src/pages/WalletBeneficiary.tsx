import { Navigate } from 'react-router-dom'

/** Реквизиты бенефициара заполняются на этапе верификации. */
export default function WalletBeneficiary() {
  return <Navigate to="/app/verification#beneficiary" replace />
}
