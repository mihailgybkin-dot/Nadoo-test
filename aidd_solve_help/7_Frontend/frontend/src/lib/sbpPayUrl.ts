/** Ссылка payload НСПК — это QR для банка, не страница для window.location. */
export function isNspkQrPayloadUrl(url: string | null | undefined): boolean {
  const u = (url ?? '').trim()
  if (!u) return false
  try {
    const host = new URL(u).hostname.toLowerCase()
    return host === 'qr.nspk.ru' || host.endsWith('.nspk.ru')
  } catch {
    return /qr\.nspk\.ru/i.test(u)
  }
}

/** PNG QR без сторонних npm-зависимостей (достаточно для тестового/рабочего UI). */
export function nspkQrImageUrl(payloadUrl: string, size = 280): string {
  const data = encodeURIComponent(payloadUrl.trim())
  return `https://api.qrserver.com/v1/create-qr-code/?size=${size}x${size}&data=${data}`
}
