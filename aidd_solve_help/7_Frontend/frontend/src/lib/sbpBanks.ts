export type SbpBank = {
  id: string
  name: string
  slug: string
  color: string
}

export function sbpMethodId(phone: string, bankId: string): string {
  const digits = (phone ?? '').replace(/\D/g, '')
  return `sbp:${digits}:${(bankId ?? '').trim()}`
}

export function isSbpWalletRow(row: { card_type?: string; kind?: string; payment_method_id?: string }): boolean {
  const kind = (row.kind ?? row.card_type ?? '').trim().toLowerCase()
  if (kind === 'sbp') return true
  return (row.payment_method_id ?? '').startsWith('sbp:')
}
