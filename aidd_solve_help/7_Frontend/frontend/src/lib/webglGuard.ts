/** Ставится нативным кодом, если WebView уже ронял отрисовку. Повторный WebGL снова убьёт процесс. */
export function webGlBlocked(): boolean {
  try {
    return document.cookie.split(';').some((part) => part.trim().startsWith('nadoo_skip_webgl=1'))
  } catch {
    return false
  }
}
