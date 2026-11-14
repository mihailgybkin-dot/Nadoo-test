/** Тестовая оплата СБП: SDPayInSBP в отдельной вкладке (Paygine SBPTestCase). */

const SBP_WINDOW = 'paygine_sbp_test'

export function openPaygineSbpPlaceholder(): Window | null {
  try {
    const w = window.open('about:blank', SBP_WINDOW)
    if (w) {
      try {
        w.document.title = 'Best2Pay СБП'
        w.document.body.innerHTML = '<p style="font-family:sans-serif;padding:24px">Открываем форму СБП…</p>'
      } catch {
        /* cross-origin if reused */
      }
    }
    return w
  } catch {
    return null
  }
}

export function openPaygineSbpPage(url: string, existing?: Window | null): Window | null {
  const u = url?.trim()
  if (!u) return null
  if (existing && !existing.closed) {
    try {
      existing.location.replace(u)
      existing.focus()
      return existing
    } catch {
      /* fall through */
    }
  }
  try {
    const w = window.open(u, SBP_WINDOW)
    w?.focus()
    return w
  } catch {
    return null
  }
}

export type PaygineSbpTestDealFields = {
  paygine_sbp_test?: boolean
  escrow?: { paygine_sbp_test?: boolean; sbp_page_url?: string }
  sbp_page_url?: string
}

export function isPaygineSbpTestDeal(deal: PaygineSbpTestDealFields | null | undefined): boolean {
  if (!deal) return false
  return deal.paygine_sbp_test === true || deal.escrow?.paygine_sbp_test === true
}

export function dealSbpPageUrl(deal: PaygineSbpTestDealFields | null | undefined): string {
  const fromEscrow = deal?.escrow?.sbp_page_url?.trim()
  if (fromEscrow) return fromEscrow
  return deal?.sbp_page_url?.trim() || ''
}
