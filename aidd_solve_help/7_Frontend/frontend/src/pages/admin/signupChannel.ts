type SignupHints = {
  signup_channel?: unknown
  signupChannel?: unknown
  vk_user_id?: unknown
  vkUserId?: unknown
  email?: unknown
  phone?: unknown
}

function text(value: unknown): string {
  return String(value ?? '').trim()
}

export function vkIdFromUser(u: SignupHints): string {
  return text(u.vk_user_id) || text(u.vkUserId)
}

/** Канал из API или по следам учётки, если бэкенд поле ещё не отдал. */
export function resolveSignupChannel(u: SignupHints): string {
  const raw = text(u.signup_channel || u.signupChannel).toLowerCase()
  if (raw === 'vk' || raw === 'email' || raw === 'phone') {
    return raw
  }
  if (vkIdFromUser(u)) {
    return 'vk'
  }
  if (text(u.phone)) {
    return 'phone'
  }
  if (text(u.email)) {
    return 'email'
  }
  return 'unknown'
}

export function signupChannelLabel(
  channel: string | undefined,
  t: (key: string) => string,
): string {
  switch (channel) {
    case 'vk':
      return t('admin.signupChannelVk')
    case 'email':
      return t('admin.signupChannelEmail')
    case 'phone':
      return t('admin.signupChannelPhone')
    default:
      return t('admin.signupChannelUnknown')
  }
}

export function signupChannelBadgeClass(channel: string | undefined): string {
  switch (channel) {
    case 'vk':
      return 'bg-sky-500/20 text-sky-300'
    case 'email':
      return 'bg-primary/20 text-primary'
    case 'phone':
      return 'bg-emerald-500/20 text-emerald-300'
    default:
      return 'bg-surface-container-highest text-on-surface-variant'
  }
}
