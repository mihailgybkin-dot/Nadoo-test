/** Ссылка на основное приложение (Docker :3000 или прод). Для лендинга на :7777 задайте VITE_APP_URL. */
export function landingAppUrl(path: string): string {
  const base = (import.meta.env.VITE_APP_URL as string | undefined)?.replace(/\/$/, '') ?? ''
  const p = path.startsWith('/') ? path : `/${path}`
  return base ? `${base}${p}` : p
}
