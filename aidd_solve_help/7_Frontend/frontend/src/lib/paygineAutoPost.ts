export type PaygineAutoPost = {
  action?: string
  fields?: Record<string, string>
}

function ensureNamedFrame(name: string) {
  if (typeof document === 'undefined' || !name) return
  const frames = document.querySelectorAll('iframe')
  for (const f of frames) {
    if (f.name === name) return
  }
  const iframe = document.createElement('iframe')
  iframe.name = name
  iframe.title = name
  iframe.style.display = 'none'
  document.body.appendChild(iframe)
}

/** SDPayIn — браузерная форма Best2Pay: шлём токен/карту POST-ом с устройства пользователя. */
export function submitPaygineAutoPost(payload?: PaygineAutoPost | null, target?: string): boolean {
  const action = payload?.action?.trim()
  const fields = payload?.fields
  if (!action || !fields || typeof fields !== 'object') {
    return false
  }
  const form = document.createElement('form')
  form.method = 'POST'
  form.action = action
  form.acceptCharset = 'UTF-8'
  form.style.display = 'none'
  if (target) {
    ensureNamedFrame(target)
    form.target = target
  }
  for (const [name, raw] of Object.entries(fields)) {
    if (raw == null || raw === '') continue
    const input = document.createElement('input')
    input.type = 'hidden'
    input.name = name
    input.value = String(raw)
    form.appendChild(input)
  }
  document.body.appendChild(form)
  form.submit()
  return true
}
