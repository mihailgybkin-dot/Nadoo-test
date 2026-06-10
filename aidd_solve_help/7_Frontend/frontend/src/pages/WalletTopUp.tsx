import { useState } from 'react'
import { Link } from 'react-router-dom'
import { Icon } from '../ui/Icon'
import { GradientButton } from '../ui/GradientButton'

export default function WalletTopUp() {
  const [amount, setAmount] = useState('500')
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
        <h1 className="headline text-h2 font-extrabold text-on-surface">Пополнение</h1>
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
        <div className="grid grid-cols-2 gap-2">
          <button type="button" onClick={() => setAmount('500')} className="glass-panel rounded-card py-2 text-sm font-bold">
            500
          </button>
          <button type="button" onClick={() => setAmount('1000')} className="glass-panel rounded-card py-2 text-sm font-bold">
            1000
          </button>
          <button type="button" onClick={() => setAmount('2000')} className="glass-panel rounded-card py-2 text-sm font-bold">
            2000
          </button>
          <button type="button" onClick={() => setAmount('5000')} className="glass-panel rounded-card py-2 text-sm font-bold">
            5000
          </button>
        </div>
      </div>

      <div className="glass-panel rounded-card p-md space-y-3">
        <p className="text-sm font-bold text-on-surface">Способ оплаты</p>
        <button type="button" className="w-full glass-panel rounded-card p-md flex items-center justify-between">
          <span className="text-sm font-semibold text-on-surface">Банковская карта</span>
          <Icon name="credit_card" size={20} className="text-on-surface-variant" />
        </button>
        <button type="button" className="w-full glass-panel rounded-card p-md flex items-center justify-between">
          <span className="text-sm font-semibold text-on-surface">СБП</span>
          <Icon name="qr_code_2" size={20} className="text-on-surface-variant" />
        </button>
        <p className="text-xs text-on-surface-variant">
          Подключение оплаты (карта/СБП) завязано на серверные эндпоинты. UI готов, дальше подключим к вашему провайдеру.
        </p>
      </div>

      <GradientButton fullWidth variant="cta" disabled={!amount.trim() || Number(amount) <= 0}>
        Продолжить
      </GradientButton>
    </div>
  )
}

