import { useCallback, useEffect, useState } from 'react'
import { api } from '../auth'
import { GradientButton } from '../ui/GradientButton'

type Claim = {
  id: string
  status: string
  claimed_amount_rub: string
  approved_amount_rub?: string
  reason: string
  message?: string
}

type Props = {
  dealId: string
  isLandlord: boolean
  isTenant: boolean
  depositRub: number
}

export function DepositClaimPanel({ dealId, isLandlord, isTenant, depositRub }: Props) {
  const [claims, setClaims] = useState<Claim[]>([])
  const [amount, setAmount] = useState('')
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [info, setInfo] = useState<string | null>(null)

  const load = useCallback(async () => {
    try {
      const res = await api.get<{ claims?: Claim[] }>(`/v1/deals/${dealId}/deposit-claims`)
      setClaims(res.claims ?? [])
    } catch {
      setClaims([])
    }
  }, [dealId])

  useEffect(() => {
    void load()
  }, [load])

  const openClaim = async () => {
    setBusy(true)
    setError(null)
    setInfo(null)
    try {
      const res = await api.post<{ error?: string; message?: string }>(`/v1/deals/${dealId}/deposit-claims`, {
        amount_rub: amount.replace(',', '.'),
        reason: reason.trim(),
      })
      if (res.error) setError(res.message ?? res.error)
      else setInfo(res.message ?? 'Претензия создана')
      await load()
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Не удалось создать претензию')
    } finally {
      setBusy(false)
    }
  }

  const accept = async (claimId: string) => {
    setBusy(true)
    setError(null)
    try {
      const res = await api.post<{ error?: string; message?: string }>(
        `/v1/deals/deposit-claims/${claimId}/accept`,
        {},
      )
      if (res.error) setError(res.message ?? res.error)
      else setInfo(res.message ?? 'Залог частично раскрыт')
      await load()
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setBusy(false)
    }
  }

  const dispute = async (claimId: string) => {
    setBusy(true)
    setError(null)
    try {
      const res = await api.post<{ error?: string; message?: string }>(
        `/v1/deals/deposit-claims/${claimId}/dispute`,
        { comment: 'Оспариваю претензию' },
      )
      if (res.error) setError(res.message ?? res.error)
      else setInfo(res.message ?? 'Претензия оспорена')
      await load()
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setBusy(false)
    }
  }

  if (depositRub <= 0) return null

  const open = claims.find((c) => c.status === 'open')

  return (
    <div className="glass-panel rounded-card p-md space-y-3">
      <p className="text-sm font-bold text-on-surface">Залог и претензии</p>
      <p className="text-xs text-on-surface-variant">
        Залог {depositRub.toLocaleString('ru-RU')} ₽ на номинальном счёте. При повреждениях арендодатель
        может удержать часть суммы; остаток вернётся арендатору.
      </p>

      {claims.length > 0 && (
        <ul className="space-y-2">
          {claims.map((c) => (
            <li key={c.id} className="rounded-card border border-white/10 p-3 text-xs space-y-1">
              <p className="font-semibold text-on-surface">
                {c.claimed_amount_rub} ₽ · {c.status}
              </p>
              <p className="text-on-surface-variant">{c.reason}</p>
              {isTenant && c.status === 'open' && (
                <div className="flex gap-2 pt-1">
                  <GradientButton fullWidth variant="cta" disabled={busy} onClick={() => void accept(c.id)}>
                    Согласиться
                  </GradientButton>
                  <button
                    type="button"
                    disabled={busy}
                    onClick={() => void dispute(c.id)}
                    className="flex-1 rounded-card border border-white/20 text-sm font-semibold py-2"
                  >
                    Оспорить
                  </button>
                </div>
              )}
            </li>
          ))}
        </ul>
      )}

      {isLandlord && !open && (
        <div className="space-y-2">
          <input
            value={amount}
            onChange={(e) => setAmount(e.target.value)}
            placeholder="Сумма удержания, ₽"
            inputMode="decimal"
            className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
          />
          <textarea
            value={reason}
            onChange={(e) => setReason(e.target.value)}
            placeholder="Описание повреждений / нарушений"
            rows={3}
            className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
          />
          <GradientButton fullWidth variant="cta" disabled={busy || !amount || reason.trim().length < 10} onClick={() => void openClaim()}>
            Подать претензию по залогу
          </GradientButton>
        </div>
      )}

      {error && <p className="text-xs text-red-300">{error}</p>}
      {info && <p className="text-xs text-green-300">{info}</p>}
    </div>
  )
}
