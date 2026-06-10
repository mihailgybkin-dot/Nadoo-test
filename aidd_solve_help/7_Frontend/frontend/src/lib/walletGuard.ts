import { api } from '../auth'

function parseMoney(v: unknown): number {
  const n = typeof v === 'number' ? v : Number(String(v ?? '').replace(',', '.'))
  return Number.isFinite(n) ? n : NaN
}

/**
 * Проверка доступного баланса кошелька (без учёта already frozen).
 * Бэкенд всё равно повторно проверит и вернёт 400, но так UI может дать понятную ошибку заранее.
 */
export async function ensureWalletBalanceAtLeast(amountRub: number, reason: string): Promise<void> {
  const need = Math.max(0, parseMoney(amountRub) || 0)
  if (need <= 0) return
  const me = await api.get<{ balance_rub?: string | number }>('/v1/users/me')
  const bal = parseMoney(me?.balance_rub)
  const available = Number.isFinite(bal) ? bal : 0
  if (available + 1e-9 < need) {
    throw new Error(
      `Недостаточно средств на балансе. Нужно ${Math.round(need).toLocaleString('ru-RU')} ₽ для операции: ${reason}. Пополните кошелёк.`,
    )
  }
}

