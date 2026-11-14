import { Navigate } from 'react-router-dom'

/** Ручной вывод отключён — выплаты автоматические; кошелёк = счётчик. */
export default function WalletWithdraw() {
  return <Navigate to="/app/wallet" replace />
}
