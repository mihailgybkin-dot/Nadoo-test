const ALLOWED_EXTENSIONS = ['.pdf', '.jpg', '.jpeg', '.png', '.webp', '.heic', '.heif'] as const

const MIME_TO_EXT: Record<string, string> = {
  'application/pdf': '.pdf',
  'image/jpeg': '.jpg',
  'image/png': '.png',
  'image/webp': '.webp',
  'image/heic': '.heic',
  'image/heif': '.heif',
}

export type VerificationUploadKind = 'photo' | 'pdf'

export function isAllowedVerificationFile(file: File): boolean {
  const name = file.name.toLowerCase()
  if (ALLOWED_EXTENSIONS.some((ext) => name.endsWith(ext))) return true
  const mime = file.type.toLowerCase()
  if (mime === 'application/pdf') return true
  return mime.startsWith('image/')
}

export function verificationFileKind(file: File): VerificationUploadKind | null {
  const name = file.name.toLowerCase()
  const mime = file.type.toLowerCase()
  if (name.endsWith('.pdf') || mime === 'application/pdf') return 'pdf'
  if (mime.startsWith('image/') || /\.(jpe?g|png|webp|heic|heif)$/i.test(name)) return 'photo'
  return null
}

/** Файлы с камеры иногда без расширения — добавляем по MIME для бэкенда. */
export function normalizeVerificationUpload(file: File): File {
  const name = file.name.trim() || 'passport'
  const lower = name.toLowerCase()
  if (ALLOWED_EXTENSIONS.some((ext) => lower.endsWith(ext))) {
    return file
  }
  const ext = MIME_TO_EXT[file.type.toLowerCase()]
  if (!ext) return file
  const base = name.includes('.') ? name.slice(0, name.lastIndexOf('.')) : name
  return new File([file], `${base}${ext}`, { type: file.type, lastModified: file.lastModified })
}

export function validateVerificationFile(file: File): string | null {
  if (!file || file.size === 0) return 'Выберите файл паспорта или удостоверения'
  const maxBytes = 25 * 1024 * 1024
  if (file.size > maxBytes) return 'Файл слишком большой (максимум 25 МБ)'
  if (!isAllowedVerificationFile(file)) {
    return 'Допустимы фото (JPG, PNG, WEBP, HEIC) или PDF'
  }
  return null
}

export const VERIFICATION_PHOTO_ACCEPT = 'image/*,.jpg,.jpeg,.png,.webp,.heic,.heif'
export const VERIFICATION_PDF_ACCEPT = 'application/pdf,.pdf'
export const VERIFICATION_MAX_FILES = 3
