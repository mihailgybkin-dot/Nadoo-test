/** Роли, разделы и статусы сотрудников админ-панели (совпадают с StaffRoles / StaffPermissions на бэке). */

export type StaffRole = 'OWNER' | 'TECH_COFOUNDER' | 'ADMIN' | 'MODERATOR' | 'SUPPORT' | 'CEO'

export type StaffSection =
  | 'dashboard'
  | 'listings'
  | 'verification'
  | 'users'
  | 'deals'
  | 'inbox'
  | 'errors'
  | 'security'
  | 'payouts'
  | 'audit'
  | 'staff'

export type StaffStatus = 'INVITED' | 'EMAIL_FAILED' | 'INVITE_EXPIRED' | 'ACTIVE' | 'DISABLED'

/** Ответ GET /v1/staff/auth/me. Пока пароль не задан, sections/permissions пустые. */
export type StaffMe = {
  id: string
  email: string
  display_name?: string | null
  role: StaffRole | string
  role_label?: string
  status: StaffStatus | string
  status_label?: string
  password_change_required: boolean
  password_change_reason?: 'invite' | 'expired' | string | null
  password_expires_at?: string | null
  last_login_at?: string | null
  sections: string[]
  permissions: string[]
  assignable_roles: string[]
}

export const STAFF_ROLES: StaffRole[] = ['OWNER', 'TECH_COFOUNDER', 'ADMIN', 'MODERATOR', 'SUPPORT', 'CEO']

const ROLE_LABELS: Record<StaffRole, string> = {
  OWNER: 'Владелец',
  TECH_COFOUNDER: 'Технический сооснователь',
  ADMIN: 'Администратор',
  MODERATOR: 'Модератор',
  SUPPORT: 'Поддержка',
  CEO: 'CEO',
}

export function staffRoleLabel(role: string | null | undefined): string {
  if (!role) return '—'
  return ROLE_LABELS[role as StaffRole] ?? role
}

/** Порядок = порядок меню (как StaffPermissions.SECTIONS). */
export const STAFF_SECTIONS: Array<{ key: StaffSection; label: string; path: string; icon: string }> = [
  { key: 'dashboard', label: 'Обзор', path: '/', icon: 'dashboard' },
  { key: 'listings', label: 'Объявления', path: '/listings', icon: 'fact_check' },
  { key: 'verification', label: 'Верификация', path: '/verification', icon: 'badge' },
  { key: 'users', label: 'Пользователи', path: '/users', icon: 'group' },
  { key: 'deals', label: 'Сделки', path: '/deals', icon: 'handshake' },
  { key: 'inbox', label: 'Обращения', path: '/inbox', icon: 'support_agent' },
  { key: 'errors', label: 'Ошибки', path: '/errors', icon: 'bug_report' },
  { key: 'security', label: 'Безопасность', path: '/security', icon: 'shield' },
  { key: 'payouts', label: 'Выплаты', path: '/payouts', icon: 'account_balance' },
  { key: 'audit', label: 'Журнал', path: '/audit', icon: 'history' },
  { key: 'staff', label: 'Сотрудники', path: '/staff', icon: 'manage_accounts' },
]

export function sectionForPath(pathname: string): (typeof STAFF_SECTIONS)[number] | undefined {
  const first = pathname.split('/').filter(Boolean)[0] ?? ''
  if (!first) return STAFF_SECTIONS[0]
  return STAFF_SECTIONS.find((s) => s.path === `/${first}`)
}

/** Первый доступный раздел — куда вести, если «Обзор» роли недоступен. */
export function firstAllowedPath(sections: string[]): string | null {
  const s = STAFF_SECTIONS.find((x) => sections.includes(x.key))
  return s ? s.path : null
}

export const STAFF_STATUSES: StaffStatus[] = ['INVITED', 'EMAIL_FAILED', 'INVITE_EXPIRED', 'ACTIVE', 'DISABLED']

const STATUS_LABELS: Record<StaffStatus, string> = {
  INVITED: 'Приглашён',
  EMAIL_FAILED: 'Письмо не отправлено',
  INVITE_EXPIRED: 'Приглашение истекло',
  ACTIVE: 'Активен',
  DISABLED: 'Отключён',
}

export function staffStatusLabel(status: string | null | undefined): string {
  if (!status) return '—'
  return STATUS_LABELS[status as StaffStatus] ?? status
}

export function formatStaffDate(iso: string | null | undefined): string {
  if (!iso) return '—'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  return d.toLocaleString('ru-RU', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' })
}

export function staffStatusTone(status: string | null | undefined): string {
  switch (status) {
    case 'ACTIVE':
      return 'staff-badge staff-badge--ok'
    case 'INVITED':
      return 'staff-badge staff-badge--info'
    case 'EMAIL_FAILED':
    case 'INVITE_EXPIRED':
      return 'staff-badge staff-badge--warn'
    case 'DISABLED':
      return 'staff-badge staff-badge--off'
    default:
      return 'staff-badge'
  }
}
