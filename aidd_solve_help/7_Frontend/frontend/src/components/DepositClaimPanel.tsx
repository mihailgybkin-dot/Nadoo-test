import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { DealActionButton } from './DealActionButton'
import { mediaSrcForDisplay } from '../lib/rentalPreviewUrl'
import { depositSplitQuote } from '../lib/paygineEconomics'

type Claim = {
  id: string
  status: string
  claimed_amount_rub: string
  approved_amount_rub?: string
  reason: string
  offer_side?: string
  offer_comment?: string
  awaiting?: 'tenant' | 'landlord' | 'support' | null
  evidence_urls?: string[]
  funds_settled?: boolean
}

export type DepositReturnMode = 'full' | 'partial'

type Props = {
  dealId: string
  isLandlord: boolean
  isTenant: boolean
  depositRub: number
  depositMethod?: string | null
  paymentRail?: string | null
  rentalListingId?: string
  /** Сообщает родителю, можно ли подписывать акт возврата. */
  onReadyChange?: (ready: boolean, mode: DepositReturnMode | null) => void
}

async function uploadPhotoFiles(files: File[]): Promise<string[]> {
  const urls: string[] = []
  for (const f of files) {
    const fd = new FormData()
    fd.append('file', f)
    const up = await api.postForm<{ url?: string }>('/v1/upload', fd)
    if (up?.url) urls.push(up.url)
  }
  return urls
}

function statusLabel(c: Claim, t: (key: string) => string): string {
  if (c.status === 'open') return t('deposit.waitTenant')
  if (c.status === 'countered') return t('deposit.waitLandlord')
  if (c.status === 'disputed') return t('deposit.waitSupport')
  if (c.status === 'accepted') return t('deposit.accepted')
  if (c.status === 'resolved') return t('deposit.resolved')
  if (c.status === 'rejected') return t('deposit.rejected')
  return c.status
}

export function DepositClaimPanel({
  dealId,
  isLandlord,
  isTenant,
  depositRub,
  depositMethod,
  paymentRail,
  onReadyChange,
}: Props) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [claims, setClaims] = useState<Claim[]>([])
  const [mode, setMode] = useState<DepositReturnMode | null>(null)
  const [amount, setAmount] = useState('')
  const [photos, setPhotos] = useState<string[]>([])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [info, setInfo] = useState<string | null>(null)
  const fileRef = useRef<HTMLInputElement>(null)

  const isCashDeposit = (depositMethod ?? '').trim().toLowerCase() === 'cash'
  const isOffPlatformDeposit =
    isCashDeposit ||
    (depositMethod ?? '').trim().toLowerCase() === 'none' ||
    !Number.isFinite(depositRub) ||
    depositRub <= 0
  const accepted = claims.find((c) => c.status === 'accepted' || c.status === 'resolved')
  const pending = claims.find((c) => c.status === 'open' || c.status === 'countered')
  const disputed = claims.find((c) => c.status === 'disputed')
  const onReadyRef = useRef(onReadyChange)
  onReadyRef.current = onReadyChange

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
    const id = window.setInterval(() => void load(), 8000)
    return () => window.clearInterval(id)
  }, [load])

  useEffect(() => {
    if (mode != null) return
    if (accepted || pending || disputed) setMode('partial')
  }, [accepted, pending, disputed, mode])

  useEffect(() => {
    const notify = onReadyRef.current
    if (!notify) return
    if (!Number.isFinite(depositRub) || depositRub <= 0 || isCashDeposit) {
      notify(true, 'full')
      return
    }
    if (mode === 'full') {
      notify(true, 'full')
      return
    }
    if (mode === 'partial' && accepted) {
      notify(true, 'partial')
      return
    }
    notify(false, mode)
  }, [accepted, depositRub, isCashDeposit, mode])

  const chooseFull = async () => {
    setMode('full')
    setError(null)
    setInfo(null)
    if (!pending && !accepted && !disputed) return
    setBusy(true)
    try {
      const res = await api.post<{ error?: string; message?: string }>(`/v1/deals/${dealId}/deposit-claims/cancel`, {})
      if (res.error) setError(res.message ?? res.error)
      else await load()
    } catch (e) {
      setError(e instanceof Error ? e.message : t('deal.errorTitle'))
    } finally {
      setBusy(false)
    }
  }

  const onPickPhotos = async (files: FileList | null) => {
    if (!files || files.length === 0) return
    setBusy(true)
    setError(null)
    try {
      const urls = await uploadPhotoFiles(Array.from(files))
      setPhotos((prev) => [...prev, ...urls])
    } catch (e) {
      setError(e instanceof Error ? e.message : t('deposit.photosUploadFail'))
    } finally {
      setBusy(false)
      if (fileRef.current) fileRef.current.value = ''
    }
  }

  const proposePartial = async () => {
    if (photos.length < 1) {
      setError(t('deposit.photosRequired'))
      return
    }
    setBusy(true)
    setError(null)
    setInfo(null)
    try {
      const res = await api.post<{ error?: string; message?: string }>(`/v1/deals/${dealId}/deposit-claims`, {
        amount_rub: amount.replace(',', '.'),
        reason: t('deposit.partialReason'),
        evidence_urls: photos,
      })
      if (res.error) setError(res.message ?? res.error)
      else {
        setInfo(res.message ?? t('deposit.created'))
        setMode('partial')
      }
      await load()
    } catch (e) {
      setError(e instanceof Error ? e.message : t('deposit.createFail'))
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
      else setInfo(res.message ?? t('deposit.amountAgreed'))
      await load()
    } catch (e) {
      setError(e instanceof Error ? e.message : t('deal.errorTitle'))
    } finally {
      setBusy(false)
    }
  }

  const disagree = async (claimId: string) => {
    setBusy(true)
    setError(null)
    try {
      const res = await api.post<{ error?: string; message?: string; chat_id?: string }>(
        `/v1/deals/deposit-claims/${claimId}/dispute`,
        { comment: t('deposit.disagreeComment') },
      )
      if (res.error) {
        setError(res.message ?? res.error)
        return
      }
      setInfo(res.message ?? t('deposit.sentToSupport'))
      await load()
      if (res.chat_id) navigate(`/app/chats/${res.chat_id}`)
    } catch (e) {
      setError(e instanceof Error ? e.message : t('deal.errorTitle'))
    } finally {
      setBusy(false)
    }
  }

  if (isOffPlatformDeposit) {
    return (
      <div className="rounded-card border border-white/10 p-md space-y-2">
        <p className="text-sm font-bold text-on-surface">{t('deposit.returnTitle')}</p>
        <p className="text-xs text-warning leading-relaxed">
          Залог был внесен наличными вне Nadoo. Платформа не резервировала средства залога и не гарантирует их возврат.
        </p>
      </div>
    )
  }

  const keepRub = accepted
    ? Number(accepted.approved_amount_rub ?? accepted.claimed_amount_rub)
    : pending
      ? Number(pending.claimed_amount_rub)
      : disputed
        ? Number(disputed.claimed_amount_rub)
        : Number(amount.replace(',', '.') || 0)
  const cardSplit = (paymentRail ?? '').trim().toLowerCase() === 'paygine'
  const quote = depositSplitQuote(depositRub, Number.isFinite(keepRub) ? keepRub : 0, cardSplit && !isCashDeposit)
  const money = (n: number) => n.toLocaleString('ru-RU', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
  const evidence = pending?.evidence_urls ?? disputed?.evidence_urls ?? accepted?.evidence_urls ?? []

  return (
    <div className="rounded-card border border-white/10 p-md space-y-3">
      <p className="text-sm font-bold text-on-surface">{t('deposit.returnTitle')}</p>
      <p className="text-xs text-on-surface-variant">{t('deposit.returnIntro', { amount: depositRub.toLocaleString('ru-RU') })}</p>

      {isCashDeposit && (
        <p className="text-xs text-warning leading-relaxed">{t('deposit.cashHint')}</p>
      )}

      {isLandlord && !isCashDeposit && (
        <div className="space-y-2">
          <label className="flex items-start gap-2 text-sm text-on-surface">
            <input
              type="checkbox"
              className="mt-1"
              checked={mode === 'full'}
              disabled={busy}
              onChange={() => void chooseFull()}
            />
            <span>{t('deposit.returnFull')}</span>
          </label>
          <label className="flex items-start gap-2 text-sm text-on-surface">
            <input
              type="checkbox"
              className="mt-1"
              checked={mode === 'partial'}
              disabled={busy}
              onChange={() => {
                setMode('partial')
                setError(null)
                setInfo(null)
              }}
            />
            <span>{t('deposit.returnPartial')}</span>
          </label>
          {mode === 'partial' && !accepted && !pending && !disputed && (
            <div className="space-y-2 pl-6">
                    <input
                value={amount}
                onChange={(e) => setAmount(e.target.value)}
                placeholder={t('deposit.keepAmount')}
                      inputMode="decimal"
                      className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-2.5 text-sm"
                    />
              <p className="text-xs text-on-surface-variant">{t('deposit.photosHint')}</p>
                    <input
                ref={fileRef}
                type="file"
                accept="image/*"
                multiple
                className="hidden"
                onChange={(e) => void onPickPhotos(e.target.files)}
                    />
                    <DealActionButton
                      tone="ghost"
                      disabled={busy}
                      onClick={() => fileRef.current?.click()}
                    >
                {t('deposit.attachPhotos')}
                    </DealActionButton>
              {photos.length > 0 && (
                <div className="flex flex-wrap gap-2">
                  {photos.map((u) => {
                    const src = mediaSrcForDisplay(u) ?? u
                    return (
                      <img key={u} src={src} alt="" className="h-16 w-16 rounded-lg object-cover border border-white/10" />
                    )
                  })}
                </div>
              )}
              <DealActionButton
                tone="cta"
                disabled={busy || !amount || photos.length < 1}
                onClick={() => void proposePartial()}
              >
                {t('deposit.proposePartial')}
              </DealActionButton>
            </div>
          )}
          {mode === 'partial' && pending && (
            <p className="text-xs text-warning pl-6">{t('deposit.waitTenantConfirm')}</p>
          )}
          {mode === 'partial' && disputed && (
            <p className="text-xs text-warning pl-6">{t('deposit.waitSupport')}</p>
          )}
          {mode === 'partial' && quote.fee > 0 && Number.isFinite(keepRub) && keepRub > 0 && keepRub < depositRub && (
            <p className="text-xs text-on-surface-variant pl-6 leading-relaxed">
              {t('deposit.landlordSplitHint', { keep: money(quote.landlord), refund: money(quote.tenant) })}
              {' '}
              {quote.viaSbp ? t('deposit.cardSplitSbpHint', { fee: money(quote.fee) }) : t('deposit.cardSplitHint', { fee: money(quote.fee) })}
            </p>
          )}
          {mode === 'partial' && accepted && (
            <p className="text-xs text-secondary pl-6">
              {t('deposit.partialAgreed', {
                keep: money(quote.landlord),
                refund: money(quote.tenant),
              })}
            </p>
          )}
        </div>
      )}

      {evidence.length > 0 && (
        <div className="flex flex-wrap gap-2">
          {evidence.map((u) => {
            const src = mediaSrcForDisplay(u) ?? u
            return (
              <a key={u} href={src} target="_blank" rel="noreferrer">
                <img src={src} alt="" className="h-16 w-16 rounded-lg object-cover border border-white/10" />
              </a>
            )
          })}
        </div>
      )}

      {isTenant && !isCashDeposit && (pending || accepted || disputed) && (
        <div className="space-y-2">
          <p className="text-xs text-on-surface">
            {t('deposit.tenantPartialHint', {
              keep: money(quote.landlord),
              refund: money(quote.tenant),
            })}
          </p>
          {quote.fee > 0 && (
            <p className="text-xs text-on-surface-variant leading-relaxed">
              {quote.viaSbp
                ? t('deposit.cardSplitSbpHint', { fee: money(quote.fee) })
                : t('deposit.cardSplitHint', { fee: money(quote.fee) })}
            </p>
          )}
          {pending && pending.awaiting === 'tenant' && (
            <>
              <DealActionButton tone="green" disabled={busy} onClick={() => void accept(pending.id)}>
                {t('deposit.confirmPartial', { keep: money(quote.landlord), refund: money(quote.tenant) })}
              </DealActionButton>
              <DealActionButton
                tone="warn"
                disabled={busy}
                onClick={() => void disagree(pending.id)}
              >
                {t('deposit.escalateSupport')}
              </DealActionButton>
            </>
          )}
          {disputed && (
            <p className="text-xs text-warning">{t('deposit.waitSupport')}</p>
          )}
          {pending && pending.awaiting !== 'tenant' && (
            <p className="text-xs text-on-surface-variant">{statusLabel(pending, t)}</p>
          )}
        </div>
      )}

      {error && <p className="text-xs text-red-300">{error}</p>}
      {info && <p className="text-xs text-green-300">{info}</p>}
    </div>
  )
}
