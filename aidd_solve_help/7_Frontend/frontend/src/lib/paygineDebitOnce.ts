/** Не открывать одну и ту же Debit/CVV-страницу по кругу после возврата с B2P. */

const key = (dealId: string) => `nadoo:paygine-debit:${dealId}`

export function markPaygineDebitOpened(dealId: string, orderHint?: string): void {
  if (!dealId) return
  try {
    sessionStorage.setItem(key(dealId), orderHint?.trim() || '1')
  } catch {
    /* private mode */
  }
}

export function wasPaygineDebitOpened(dealId: string): boolean {
  if (!dealId) return false
  try {
    return !!sessionStorage.getItem(key(dealId))
  } catch {
    return false
  }
}

export function clearPaygineDebitOpened(dealId: string): void {
  if (!dealId) return
  try {
    sessionStorage.removeItem(key(dealId))
  } catch {
    /* ignore */
  }
}

/** Открыть CVV-страницу только один раз на сделку в этой вкладке. */
export function openPaygineDebitOnce(dealId: string, url: string): boolean {
  const u = (url ?? '').trim()
  if (!dealId || !u) return false
  if (wasPaygineDebitOpened(dealId)) return false
  markPaygineDebitOpened(dealId, u)
  window.location.href = u
  return true
}
