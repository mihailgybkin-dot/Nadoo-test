import { useState, useEffect, useCallback, useMemo } from 'react'
import { Link } from 'react-router-dom'
import { api, useAuth } from '../auth'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'

type TxKind = 'income' | 'expense' | 'frozen'
type Tx = {
  id: string
  kind: TxKind
  emoji: string
  iconName: string
  title: string
  subtitle: string
  date: string
  amount: number
  isFrozen?: boolean
}

type LedgerRow = {
  id: string
  direction: string
  category: string
  title: string
  amount_rub: string
  created_at: string
  deal_id?: string
  task_listing_id?: string
  rental_listing_id?: string
}

function ledgerCategoryMeta(category: string): { emoji: string; iconName: string; subtitle: string } {
  switch (category) {
    case 'TASK_ESCROW_FREEZE':
      return { emoji: '🔒', iconName: 'lock', subtitle: 'Заморозка под задание' }
    case 'NOMINAL_ESCROW_HELD':
      return { emoji: '🔒', iconName: 'lock', subtitle: 'Эскроу (номинальный счёт)' }
    case 'TASK_ESCROW_RELEASE':
      return { emoji: '🔓', iconName: 'lock_open', subtitle: 'Возврат из заморозки' }
    case 'TASK_PAY_OUT':
      return { emoji: '💸', iconName: 'payments', subtitle: 'Оплата по заданию' }
    case 'TASK_EARN':
      return { emoji: '💰', iconName: 'savings', subtitle: 'Вознаграждение' }
    case 'RENTAL_ESCROW_FREEZE':
      return { emoji: '🔒', iconName: 'lock', subtitle: 'Заморозка под аренду' }
    case 'RENTAL_FIRST_PERIOD_PAYOUT':
      return { emoji: '📤', iconName: 'outbox', subtitle: 'Аренда: первый период' }
    case 'RENTAL_EARN':
      return { emoji: '💰', iconName: 'savings', subtitle: 'Доход от аренды' }
    case 'RENTAL_DEPOSIT_RELEASE':
      return { emoji: '🔓', iconName: 'lock_open', subtitle: 'Возврат залога' }
    case 'RENTAL_ESCROW_RELEASE':
      return { emoji: '🔓', iconName: 'lock_open', subtitle: 'Разморозка (аренда)' }
    case 'RENTAL_BUYOUT':
      return { emoji: '🏷️', iconName: 'sell', subtitle: 'Выкуп' }
    case 'RENTAL_BUYOUT_IN':
      return { emoji: '💵', iconName: 'attach_money', subtitle: 'Оплата выкупа' }
    case 'SERVICE_FEE':
      return { emoji: '📋', iconName: 'receipt_long', subtitle: 'Сервисный сбор' }
    default:
      return { emoji: '💳', iconName: 'wallet', subtitle: 'Операция' }
  }
}

function ledgerRowToTx(row: LedgerRow): Tx {
  const isCredit = row.direction === 'CREDIT'
  const meta = ledgerCategoryMeta(row.category)
  const amt = parseFloat(String(row.amount_rub).replace(',', '.'))
  const d = new Date(row.created_at)
  const dateStr = Number.isFinite(d.getTime())
    ? d.toLocaleString('ru-RU', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' })
    : row.created_at
  return {
    id: row.id,
    kind: isCredit ? 'income' : 'expense',
    emoji: meta.emoji,
    iconName: meta.iconName,
    title: row.title?.trim() || meta.subtitle,
    subtitle: meta.subtitle,
    date: dateStr,
    amount: Number.isFinite(amt) ? Math.abs(amt) : 0,
  }
}

type FrozenHold = {
  kind: string
  task_listing_id?: string
  amount_rub: string
  title: string
  deal_id?: string
  rental_listing_id?: string
  deposit_rub?: string
  first_period_rub?: string
  delivery_rub?: string
  first_period_paid?: boolean
  delivery_fee_paid?: boolean
}

function fmt(n: number): string {
  return Math.abs(n).toLocaleString('ru-RU')
}

/** Название объявления без служебных полей (режим, город и т.д.) — для старых ответов API. */
function frozenHoldListingTitle(h: FrozenHold): string {
  const raw = (h.title ?? '').trim()
  if (!raw) return h.kind === 'rental_escrow' ? 'Аренда' : 'Задание'
  const fromLine = raw.match(/(?:^|\n)\s*Название:\s*(.+?)(?:\n|$)/i)
  if (fromLine?.[1]) return fromLine[1].trim() || 'Задание'
  const fromFlat = raw.match(/^Название:\s*(.+?)(?:\s+Категория:|\s+Режим:|\s+Город:|$)/i)
  if (fromFlat?.[1]) return fromFlat[1].trim() || 'Задание'
  if (h.kind === 'task_escrow') {
    const stripped = raw
      .replace(/^Название:\s*/i, '')
      .split(/\s+(?:Категория|Режим|Город):/i)[0]
      .trim()
    return stripped || 'Задание'
  }
  return raw
}

function QuickActionButton({
  icon,
  label,
  to,
  onClick,
}: {
  icon: string
  label: string
  to?: string
  onClick?: () => void
}) {
  const inner = (
    <>
      <span className="w-14 h-14 rounded-full glass-panel flex items-center justify-center text-primary group-hover:bg-primary group-hover:text-surface transition-all shadow-lg border border-primary/20">
        <Icon name={icon} size={26} weight={300} />
      </span>
      <span className="text-[10px] uppercase font-bold tracking-widest text-on-surface-variant">{label}</span>
    </>
  )
  if (to) {
    return (
      <Link to={to} onClick={onClick} className="flex flex-col items-center gap-2 group">
        {inner}
      </Link>
    )
  }
  return (
    <button type="button" onClick={onClick} className="flex flex-col items-center gap-2 group">
      {inner}
    </button>
  )
}

export default function Wallet() {
  const { token } = useAuth()
  const [balanceRub, setBalanceRub] = useState(0)
  const [frozenRub, setFrozenRub] = useState(0)
  const [portfolioTotalRub, setPortfolioTotalRub] = useState(0)
  const [frozenHolds, setFrozenHolds] = useState<FrozenHold[]>([])
  const [txFilter, setTxFilter] = useState<'all' | 'income' | 'expense'>('all')
  const [frozenOpen, setFrozenOpen] = useState(false)
  const [monthIncomeRub, setMonthIncomeRub] = useState(0)
  const [monthExpenseRub, setMonthExpenseRub] = useState(0)
  const [ledgerRaw, setLedgerRaw] = useState<LedgerRow[]>([])
  const [loading, setLoading] = useState(true)

  const loadWallet = useCallback(() => {
    if (!token) {
      setLoading(false)
      return
    }
    api
      .get<{
        balance_rub?: string
        frozen_balance_rub?: string
        portfolio_total_rub?: string
        frozen_holds?: FrozenHold[]
        wallet_month_income_rub?: string
        wallet_month_expense_rub?: string
      }>('/v1/users/me')
      .then((m) => {
        const raw = m.balance_rub != null ? String(m.balance_rub).replace(',', '.') : '0'
        const n = parseFloat(raw)
        setBalanceRub(Number.isFinite(n) ? n : 0)
        const fr = m.frozen_balance_rub != null ? String(m.frozen_balance_rub).replace(',', '.') : '0'
        const fn = parseFloat(fr)
        setFrozenRub(Number.isFinite(fn) ? fn : 0)
        const ptRaw = m.portfolio_total_rub != null ? String(m.portfolio_total_rub).replace(',', '.') : ''
        const pt = parseFloat(ptRaw)
        setPortfolioTotalRub(
          Number.isFinite(pt) ? pt : (Number.isFinite(n) ? n : 0) + (Number.isFinite(fn) ? fn : 0),
        )
        setFrozenHolds(Array.isArray(m.frozen_holds) ? m.frozen_holds : [])
        const inc = m.wallet_month_income_rub != null ? parseFloat(String(m.wallet_month_income_rub).replace(',', '.')) : 0
        const exp = m.wallet_month_expense_rub != null ? parseFloat(String(m.wallet_month_expense_rub).replace(',', '.')) : 0
        setMonthIncomeRub(Number.isFinite(inc) ? inc : 0)
        setMonthExpenseRub(Number.isFinite(exp) ? exp : 0)
      })
      .catch(() => {
        setBalanceRub(0)
        setFrozenRub(0)
        setPortfolioTotalRub(0)
        setFrozenHolds([])
        setMonthIncomeRub(0)
        setMonthExpenseRub(0)
      })
      .finally(() => setLoading(false))
  }, [token])

  const loadLedger = useCallback(() => {
    if (!token) return
    api
      .get<LedgerRow[]>('/v1/users/me/wallet-ledger?limit=120')
      .then((rows) => setLedgerRaw(Array.isArray(rows) ? rows : []))
      .catch(() => setLedgerRaw([]))
  }, [token])

  useEffect(() => {
    if (!token) return
    loadWallet()
    loadLedger()
  }, [token, loadWallet, loadLedger])

  useEffect(() => {
    const refresh = () => {
      if (document.visibilityState === 'visible' && token) {
        loadWallet()
        loadLedger()
      }
    }
    window.addEventListener('focus', refresh)
    document.addEventListener('visibilitychange', refresh)
    return () => {
      window.removeEventListener('focus', refresh)
      document.removeEventListener('visibilitychange', refresh)
    }
  }, [token, loadWallet, loadLedger])

  const ledgerTxs = useMemo(() => ledgerRaw.map(ledgerRowToTx), [ledgerRaw])
  const filteredTx = ledgerTxs.filter((tx) => {
    if (txFilter === 'income') return tx.kind === 'income'
    if (txFilter === 'expense') return tx.kind === 'expense'
    return true
  })

  if (!token) {
    return (
      <div className="px-5 py-10 text-center">
        <Icon name="wallet" size={64} className="text-on-surface-variant/40 mx-auto block mb-3" />
        <p className="text-on-surface-variant mb-4">Кошелёк доступен только авторизованным</p>
        <Link
          to="/app/auth/register-request"
          className="inline-flex items-center gap-2 bg-gradient-cta shadow-cta text-white rounded-card px-5 py-3 font-bold text-sm"
        >
          <Icon name="login" size={18} /> Войти
        </Link>
      </div>
    )
  }

  return (
    <div className="px-container-padding pt-4 pb-8 space-y-lg max-w-md mx-auto w-full">
      {/* Balance Card — большая «карта» с CTA-градиентом */}
      <section className="rounded-sheet p-lg relative overflow-hidden bg-gradient-cta shadow-cta text-white border border-white/10">
        <div className="relative z-10">
          <p className="text-white/80 text-sm mb-1">Доступный баланс</p>
          <h2 className="headline text-[34px] font-extrabold leading-none mb-3">
            {loading ? '—' : `${fmt(balanceRub)} ₽`}
          </h2>
          <div className="flex justify-between items-center bg-black/20 rounded-card p-gutter backdrop-blur-md border border-white/5">
            <span className="text-white/90 text-sm">Заморожено в сделках</span>
            <span className="text-sm font-bold">{fmt(frozenRub)} ₽</span>
          </div>
          {portfolioTotalRub > 0 && (
            <p className="text-xs text-white/60 mt-2">
              Всего на счёте: <span className="text-white font-semibold">{fmt(portfolioTotalRub)} ₽</span>
            </p>
          )}
        </div>
        <div className="absolute -top-10 -right-10 w-32 h-32 bg-secondary rounded-full blur-[60px] opacity-20" />
        <div className="absolute -bottom-12 -left-8 w-28 h-28 bg-primary rounded-full blur-[60px] opacity-15" />
      </section>

      {/* Quick Actions */}
      <section className="flex justify-center gap-xl py-2">
        <QuickActionButton
          icon="arrow_downward"
          label="Пополнить"
          to="/app/wallet/topup"
        />
        <QuickActionButton icon="payments" label="Вывести" to="/app/wallet/withdraw" />
      </section>

      {/* Месячная статистика — две карточки */}
      <section className="grid grid-cols-2 gap-gutter">
        <div className="glass-panel rounded-card p-md flex items-center justify-between">
          <div className="flex items-center gap-2 min-w-0">
            <span className="w-9 h-9 rounded-inner bg-secondary/10 flex items-center justify-center text-secondary border border-secondary/20 shrink-0">
              <Icon name="trending_up" size={18} />
            </span>
            <span className="text-xs font-bold text-on-surface truncate">Доход / месяц</span>
          </div>
          <span className="text-sm font-extrabold text-secondary whitespace-nowrap">{fmt(monthIncomeRub)} ₽</span>
        </div>
        <div className="glass-panel rounded-card p-md flex items-center justify-between">
          <div className="flex items-center gap-2 min-w-0">
            <span className="w-9 h-9 rounded-inner bg-tertiary/10 flex items-center justify-center text-tertiary border border-tertiary/20 shrink-0">
              <Icon name="trending_down" size={18} />
            </span>
            <span className="text-xs font-bold text-on-surface truncate">Расход / месяц</span>
          </div>
          <span className="text-sm font-extrabold text-tertiary whitespace-nowrap">{fmt(monthExpenseRub)} ₽</span>
        </div>
      </section>

      {/* Заморозка */}
      <section className="glass-panel rounded-card p-md">
        <button
          type="button"
          onClick={() => setFrozenOpen((o) => !o)}
          className="w-full flex items-center justify-between"
        >
          <div className="flex items-center gap-md">
            <span className="w-10 h-10 rounded-inner bg-surface-container-highest flex items-center justify-center text-on-surface-variant border border-white/5">
              <Icon name="lock" size={20} />
            </span>
            <div className="text-left">
              <p className="text-sm font-bold text-on-surface">Заморожено</p>
              <p className="text-[11px] text-on-surface-variant">
                {frozenHolds.length > 0 ? `${frozenHolds.length} позиций` : 'Нет заморозок'}
              </p>
            </div>
          </div>
          <div className="flex items-center gap-2">
            <span className="text-base font-extrabold text-on-surface">{fmt(frozenRub)} ₽</span>
            <Icon
              name="keyboard_arrow_down"
              size={20}
              className={`text-on-surface-variant/60 transition-transform ${frozenOpen ? 'rotate-180' : ''}`}
            />
          </div>
        </button>

        {frozenOpen && (
          <div className="pt-md mt-md border-t border-white/5 space-y-2">
            {frozenHolds.length === 0 ? (
              <p className="text-xs text-on-surface-variant">Нет замороженных средств</p>
            ) : (
              frozenHolds.map((h, i) => {
                const amt = parseFloat(String(h.amount_rub).replace(',', '.'))
                const amount = Number.isFinite(amt) ? amt : 0
                const to = h.deal_id
                  ? `/app/deals/${h.deal_id}`
                  : h.task_listing_id
                  ? `/app/tasks/${h.task_listing_id}`
                  : '#'
                return (
                  <Link
                    key={`${h.kind}-${h.deal_id ?? h.task_listing_id ?? i}`}
                    to={to}
                    className="flex items-start justify-between gap-3 hover:bg-white/[0.04] rounded-inner p-2 -mx-2 transition-colors"
                  >
                    <div className="min-w-0 flex-1">
                      <p className="text-xs font-semibold text-on-surface line-clamp-2 leading-tight">
                        {frozenHoldListingTitle(h)}
                      </p>
                      <p className="text-[10px] text-primary mt-0.5">
                        {h.deal_id ? 'Открыть сделку →' : 'Открыть объявление →'}
                      </p>
                    </div>
                    <span className="text-xs font-bold text-tertiary whitespace-nowrap shrink-0">
                      −{fmt(amount)} ₽
                    </span>
                  </Link>
                )
              })
            )}
          </div>
        )}
      </section>

      {/* История транзакций */}
      <section>
        <div className="flex items-center justify-between mb-md">
          <h3 className="headline text-2xl font-extrabold text-on-surface tracking-tight">История операций</h3>
        </div>
        {/* Фильтры */}
        <div className="flex gap-2 mb-md">
          {(['all', 'income', 'expense'] as const).map((f) => {
            const labels = { all: 'Все', income: 'Доходы', expense: 'Расходы' }
            const isAct = txFilter === f
            return (
              <button
                key={f}
                type="button"
                onClick={() => setTxFilter(f)}
                className={`px-3 py-1 rounded-full text-xs font-bold transition-all border ${
                  isAct
                    ? 'bg-primary text-on-primary border-primary'
                    : 'bg-surface-container-highest text-on-surface-variant border-white/5 hover:bg-white/5'
                }`}
              >
                {labels[f]}
              </button>
            )
          })}
        </div>

        {loading ? (
          <div className="flex justify-center py-6"><Spinner /></div>
        ) : filteredTx.length === 0 ? (
          <div className="glass-panel rounded-card p-md text-center">
            <p className="text-sm text-on-surface-variant">Нет операций</p>
          </div>
        ) : (
          <div className="space-y-2">
            {filteredTx.map((tx) => {
              const isIncome = tx.kind === 'income'
              const sign = isIncome ? '+' : '−'
              const amountColor = isIncome ? 'text-secondary' : 'text-on-surface'
              const iconBgClass = isIncome
                ? 'bg-secondary/10 text-secondary border-secondary/20'
                : 'bg-surface-container-highest text-on-surface-variant border-white/5'
              return (
                <div
                  key={tx.id}
                  className={`flex items-center justify-between p-md glass-panel rounded-card ${
                    isIncome ? 'glow-cyan' : ''
                  }`}
                >
                  <div className="flex items-center gap-md min-w-0">
                    <span className={`w-10 h-10 rounded-inner flex items-center justify-center border shrink-0 ${iconBgClass}`}>
                      <Icon name={tx.iconName} size={20} />
                    </span>
                    <div className="min-w-0">
                      <p className="text-sm font-bold text-on-surface line-clamp-1">{tx.title}</p>
                      <p className="text-[10px] text-on-surface-variant uppercase tracking-wide">{tx.subtitle}</p>
                      <p className="text-[10px] text-on-surface-variant/70 mt-0.5">{tx.date}</p>
                    </div>
                  </div>
                  <span className={`text-sm font-extrabold whitespace-nowrap ${amountColor}`}>
                    {sign} {fmt(tx.amount)} ₽
                  </span>
                </div>
              )
            })}
          </div>
        )}
      </section>
    </div>
  )
}
