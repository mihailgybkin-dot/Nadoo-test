import { useState } from 'react'
import { Link } from 'react-router-dom'
import { Icon } from '../ui/Icon'
import { GradientButton } from '../ui/GradientButton'

export default function WalletWithdraw() {
  const [amount, setAmount] = useState('500')
  const [method, setMethod] = useState<'sbp' | 'card'>('sbp')
  return (
    <div className="px-container-padding pt-4 pb-10 max-w-md mx-auto space-y-md">
      <div className="flex items-center gap-2">
        <Link
          to="/app/wallet"
          className="w-10 h-10 rounded-full flex items-center justify-center text-primary"
          aria-label="Назад"
        >
          <Icon name="arrow_back" size={22} />
        </Link>
        <h1 className="headline text-h2 font-extrabold text-on-surface">Вывод</h1>
      </div>

      <div className="glass-panel rounded-card p-md space-y-3">
        <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">Сумма, ₽</label>
        <input
          type="number"
          value={amount}
          onChange={(e) => setAmount(e.currentTarget.value)}
          className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-card px-3 py-3 text-sm placeholder:text-on-surface-variant/50 focus:outline-none focus:ring-2 focus:ring-primary/40 focus:border-primary"
          min={0}
          step={50}
        />
      </div>

      <div className="glass-panel rounded-card p-md space-y-3">
        <p className="text-sm font-bold text-on-surface">Куда вывести</p>
        <button
          type="button"
          onClick={() => setMethod('sbp')}
          className={`w-full glass-panel rounded-card p-md flex items-center justify-between border ${
            method === 'sbp' ? 'border-primary/40 bg-primary/5' : 'border-white/5'
          }`}
        >
          <span className="text-sm font-semibold text-on-surface">СБП (по номеру телефона)</span>
          <Icon name="call" size={20} className="text-on-surface-variant" />
        </button>
        <button
          type="button"
          onClick={() => setMethod('card')}
          className={`w-full glass-panel rounded-card p-md flex items-center justify-between border ${
            method === 'card' ? 'border-primary/40 bg-primary/5' : 'border-white/5'
          }`}
        >
          <span className="text-sm font-semibold text-on-surface">Банковская карта</span>
          <Icon name="credit_card" size={20} className="text-on-surface-variant" />
        </button>
        <p className="text-xs text-on-surface-variant">
          Логику вывода подключим к серверу/провайдеру. Сейчас добавлена страница и UI в теме.
        </p>
      </div>

      <GradientButton fullWidth variant="cta" disabled={!amount.trim() || Number(amount) <= 0}>
        Создать заявку на вывод
      </GradientButton>
    </div>
  )
}

