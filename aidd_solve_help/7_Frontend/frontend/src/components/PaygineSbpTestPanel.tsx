import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { submitPaygineAutoPost, type PaygineAutoPost } from '../lib/paygineAutoPost'
import {
  dealSbpPageUrl,
  isPaygineSbpTestDeal,
  openPaygineSbpPage,
  openPaygineSbpPlaceholder,
  type PaygineSbpTestDealFields,
} from '../lib/paygineSbpTest'

type Props = {
  dealId: string
  deal: PaygineSbpTestDealFields | null | undefined
  onRefresh?: () => void | Promise<void>
  compact?: boolean
}

const TEST_CASE_FRAME = 'paygine_sbp_testcase'

export function PaygineSbpTestPanel({ dealId, deal, onRefresh, compact }: Props) {
  const { t } = useTranslation()
  const [busy, setBusy] = useState(false)
  const [msg, setMsg] = useState('')
  const [err, setErr] = useState('')
  const [formUrl, setFormUrl] = useState(() => dealSbpPageUrl(deal))

  if (!dealId || !isPaygineSbpTestDeal(deal)) {
    return null
  }

  const showUrl = (url: string, preopened?: Window | null) => {
    const u = url.trim()
    if (!u) return false
    setFormUrl(u)
    const opened = openPaygineSbpPage(u, preopened)
    if (!opened) {
      setErr(t('deal.paygineSbpPopupBlocked'))
    }
    return !!opened
  }

  const openForm = async () => {
    setBusy(true)
    setMsg('')
    setErr('')
    const w = openPaygineSbpPlaceholder()
    try {
      // Всегда просим сервер: если старый заказ Best2Pay «сломан» (внутренняя ошибка),
      // бэкенд сделает новый Register.
      const res = await api.post<{ confirmation_url?: string; message?: string }>(
        `/v1/deals/${dealId}/escrow/pay`,
        {},
      )
      if (res.confirmation_url) {
        showUrl(res.confirmation_url, w)
        setMsg(t('deal.paygineSbpFormOpened'))
      } else {
        try {
          w?.close()
        } catch {
          /* ignore */
        }
        const known = formUrl || dealSbpPageUrl(deal)
        if (known) {
          showUrl(known)
          setMsg(t('deal.paygineSbpFormOpened'))
        } else {
          setErr(res.message || t('deal.paymentInitFail'))
        }
      }
    } catch (e) {
      try {
        w?.close()
      } catch {
        /* ignore */
      }
      setErr(e instanceof Error ? e.message : t('deal.paymentInitFail'))
    } finally {
      setBusy(false)
    }
  }

  const pollPaid = async () => {
    for (let i = 0; i < 8; i++) {
      try {
        await api.post(`/v1/deals/${dealId}/deposit`, {})
        await onRefresh?.()
        return true
      } catch {
        await new Promise((r) => setTimeout(r, 1200))
        await onRefresh?.()
      }
    }
    return false
  }

  const simulate = async () => {
    setBusy(true)
    setMsg('')
    setErr('')
    try {
      const res = await api.post<{
        message?: string
        sbp_page_url?: string
        sbp_test_case_url?: string
        sbp_test_case_auto_post?: PaygineAutoPost
        confirmed?: boolean
        need_open_form?: boolean
        need_browser_invoke?: boolean
        paygine_error_code?: string
        simulated?: boolean
        paygine_error?: string
      }>(`/v1/deals/${dealId}/escrow/sbp-simulate`, {})
      if (res.sbp_page_url) {
        setFormUrl(res.sbp_page_url)
      }
      if (res.need_open_form) {
        if (res.sbp_page_url) {
          showUrl(res.sbp_page_url)
        }
        setMsg(res.message || t('deal.paygineSbpFormOpened'))
        return
      }
      // SBPTestCase с сервера часто 403; вызываем из iframe, но НЕ перезагружаем
      // форму СБП — лишний POST/refresh на test.best2pay.net даёт «внутреннюю ошибку».
      if (res.need_browser_invoke && res.sbp_test_case_auto_post && res.paygine_error_code !== '403') {
        submitPaygineAutoPost(res.sbp_test_case_auto_post, TEST_CASE_FRAME)
        await new Promise((r) => setTimeout(r, 1500))
      }
      setMsg(res.message || t('deal.paygineSbpTestDone'))
      if (res.paygine_error && !res.simulated) {
        setErr(res.paygine_error)
      }
      if (res.confirmed) {
        await onRefresh?.()
        return
      }
      if (res.simulated) {
        const paid = await pollPaid()
        if (!paid) {
          setMsg(res.message || t('deal.paygineSbpTestDone'))
        }
        return
      }
      setErr(res.paygine_error || t('deal.paymentNotConfirmed'))
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('deal.paymentInitFail'))
    } finally {
      setBusy(false)
    }
  }

  const btnClass = compact
    ? 'rounded-card px-3 py-1.5 font-bold text-xs border border-secondary/40 text-secondary'
    : 'rounded-card px-4 py-2 font-bold text-sm border border-secondary/40 text-secondary'

  return (
    <div className={compact ? 'mt-2 space-y-2' : 'mt-3 space-y-2 border-t border-white/10 pt-3'}>
      <p className="text-xs text-on-surface-variant leading-relaxed">{t('deal.paygineSbpTestHint')}</p>
      <div className="flex flex-wrap gap-2">
        <button type="button" disabled={busy} className={btnClass} onClick={() => void openForm()}>
          {t('deal.paygineSbpTestOpenForm')}
        </button>
        <button
          type="button"
          disabled={busy}
          className={
            compact
              ? 'bg-gradient-cta text-white rounded-card px-3 py-1.5 font-bold text-xs'
              : 'bg-gradient-cta text-white rounded-card px-4 py-2 font-bold text-sm'
          }
          onClick={() => void simulate()}
        >
          {busy ? '...' : t('deal.paygineSbpTestSimulate')}
        </button>
      </div>
      {formUrl && (
        <a
          href={formUrl}
          target="_blank"
          rel="noreferrer"
          className="block text-xs font-semibold text-secondary underline underline-offset-2"
        >
          {t('deal.paygineSbpOpenLink')}
        </a>
      )}
      {msg && <p className="text-xs text-secondary leading-relaxed">{msg}</p>}
      {err && <p className="text-xs text-red-300 leading-relaxed">{err}</p>}
    </div>
  )
}
