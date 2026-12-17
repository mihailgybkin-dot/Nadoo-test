import { api, resolveApiBaseUrl } from '../auth'
import { getTokenSync } from './authStorage'
import { getStaffAccessSync } from './staffAuthStorage'
import { isStaffHost } from './staffHost'
import { STAFF_ROLES, type StaffMe } from './staffRoles'

export type AdminRole = 'OWNER' | 'TECH_COFOUNDER' | 'ADMIN' | 'MODERATOR' | 'SUPPORT' | 'CEO' | 'USER' | string

/** Любая роль сотрудника админ-панели. */
export function isAdminRole(role: string | undefined | null): boolean {
  return !!role && (STAFF_ROLES as string[]).includes(role)
}

/** Полный операционный доступ (StaffRoles.FULL_ADMIN). */
export function isFullAdmin(role: string | undefined | null): boolean {
  return role === 'OWNER' || role === 'TECH_COFOUNDER' || role === 'ADMIN'
}

export type StaffCard = {
  id: string
  email: string
  display_name?: string | null
  role: string
  role_label?: string
  status: string
  status_label?: string
  invited_at?: string | null
  invite_expires_at?: string | null
  last_login_at?: string | null
  disabled_at?: string | null
  password_changed_at?: string | null
  created_at?: string | null
  invited_by_staff_id?: string | null
  invited_by_name?: string | null
  actions?: {
    resend_invite?: boolean
    set_role?: boolean
    reset_password?: boolean
    disable?: boolean
    enable?: boolean
  }
  assignable_roles?: string[]
  is_owner?: boolean
  is_self?: boolean
}

/** Раздел «Сотрудники» (/v1/admin/staff): владелец и технический сооснователь. */
export const staffAdminApi = {
  list: (filters: { role?: string; status?: string; query?: string } = {}) => {
    const params = new URLSearchParams()
    if (filters.role) params.set('role', filters.role)
    if (filters.status) params.set('status', filters.status)
    if (filters.query?.trim()) params.set('query', filters.query.trim())
    const qs = params.toString()
    return api.get<{ items: StaffCard[]; total: number; assignable_roles?: string[] }>(
      `/v1/admin/staff${qs ? `?${qs}` : ''}`,
    )
  },

  get: (id: string) => api.get<StaffCard>(`/v1/admin/staff/${id}`),

  create: (body: { display_name: string; email: string; role: string }) =>
    api.post<StaffCard>('/v1/admin/staff', body),

  resendInvite: (id: string) => api.post<StaffCard>(`/v1/admin/staff/${id}/resend-invite`),

  setRole: (id: string, role: string) => api.put<StaffCard>(`/v1/admin/staff/${id}/role`, { role }),

  resetPassword: (id: string) => api.post<StaffCard>(`/v1/admin/staff/${id}/reset-password`),

  disable: (id: string, reason?: string) =>
    api.post<StaffCard>(`/v1/admin/staff/${id}/disable`, reason ? { reason } : {}),

  enable: (id: string) => api.post<StaffCard>(`/v1/admin/staff/${id}/enable`),
}

export type AdminDashboard = {
  users_count?: number
  registrations_today?: number
  registrations_7d?: number
  rental_listings_count?: number
  task_listings_count?: number
  deals_active_count?: number
  completed_deals_count?: number
  cancelled_deals_count?: number
  verification_pending_count?: number
  listings_pending_count?: number
  payouts_pending_count?: number
  users_suspended_count?: number
  total_turnover?: number
  total_platform_commission?: number
  metrics_cutoff_at?: string
}

export type StaffNotificationItem = {
  id: string
  type?: string
  title?: string
  body?: string
  payload_json?: string
  read_at?: string | null
  created_at?: string | null
}

export type AdminListingRow = {
  id: string
  listing_type: 'rental' | 'task'
  title?: string
  owner_id?: string
  owner_display_name?: string
  listing_status?: string
  moderation_status?: string
  price?: string
  created_at?: string
  primary_image_url?: string
}

export type AdminPayoutRow = {
  id: string
  user_id: string
  amount_rub: string
  destination_type?: string
  destination?: string
  status?: string
  comment?: string
  created_at?: string
}

export type AdminAuditRow = {
  id: string
  action: string
  admin_display_name?: string
  admin_user_id?: string
  target_user_id?: string
  deal_id?: string
  amount_rub?: string
  reason?: string
  metadata_json?: string
  created_at?: string
}

export type PassportRequisitesBody = {
  last_name: string
  first_name: string
  middle_name?: string
  passport_series: string
  passport_number: string
}

export const adminApi = {
  getDashboard: () => api.get<AdminDashboard>('/v1/admin/dashboard'),

  resetMetrics: () =>
    api.post<{ ok: boolean; metrics_cutoff_at?: string; total_turnover?: number; total_platform_commission?: number }>(
      '/v1/admin/dashboard/metrics/reset',
    ),

  getStaffNotifications: (limit = 30) =>
    api.get<{ unread_count: number; items: StaffNotificationItem[] }>(
      `/v1/admin/notifications?limit=${limit}`,
    ),

  getStaffUnreadCount: () => api.get<{ unread_count: number }>('/v1/admin/notifications/unread-count'),

  markStaffNotificationRead: (id: string) => api.post<{ ok: boolean }>(`/v1/admin/notifications/${id}/read`),

  markAllStaffNotificationsRead: () => api.post<{ ok: boolean; marked: number }>('/v1/admin/notifications/read-all'),

  getVerificationQueue: (status = 'pending') =>
    api.get<Array<Record<string, string>>>(`/v1/admin/verification/queue?status=${encodeURIComponent(status)}`),

  getVerificationDetail: (id: string) =>
    api.get<Record<string, unknown>>(`/v1/admin/verification/${id}`),

  verificationFileUrl: (id: string, index = 0) =>
    `${resolveApiBaseUrl()}/v1/admin/verification/${id}/file?index=${index}`,

  approveVerification: (id: string, body: PassportRequisitesBody) =>
    api.post<{ ok: boolean; files_purge_at?: string }>(`/v1/admin/verification/${id}/approve`, body),

  correctVerification: (id: string, body: PassportRequisitesBody) =>
    api.post<{ ok: boolean; files_purge_at?: string }>(`/v1/admin/verification/${id}/correct`, body),

  rejectVerification: (id: string, reason: string) =>
    api.post(`/v1/admin/verification/${id}/reject`, { reason }),

  listUsers: (query: string, page: number) =>
    api.get<{
      items: Array<Record<string, string | number | boolean | null>>
      total: number
      page: number
      online_count?: number
    }>(`/v1/admin/users?query=${encodeURIComponent(query)}&page=${page}&size=20`),

  getUser: (id: string) => api.get<Record<string, unknown>>(`/v1/admin/users/${id}`),

  getUserVerificationHistory: (userId: string) =>
    api.get<Array<Record<string, unknown>>>(`/v1/admin/users/${userId}/verification/history`),

  /** ZIP-досье пользователя (профиль, документы, сделки, подтверждения личности). */
  downloadUserDossier: async (userId: string, dossierKey?: string): Promise<void> => {
    const headers: Record<string, string> = { ...(adminAuthHeaders() as Record<string, string>) }
    const key = (dossierKey ?? '').trim()
    if (key) {
      headers['X-Dossier-Key'] = key
    }
    const res = await fetch(`${resolveApiBaseUrl()}/v1/admin/users/${userId}/dossier-export`, {
      headers,
    })
    if (!res.ok) {
      const text = await res.text().catch(() => '')
      let msg = `Не удалось скачать досье (${res.status})`
      if (text) {
        try {
          const body = JSON.parse(text) as { message?: string; error?: string }
          if (body?.message) msg = String(body.message)
          else if (body?.error) msg = String(body.error)
          else msg = text
        } catch {
          msg = text
        }
      }
      throw new Error(msg)
    }
    const blob = await res.blob()
    let filename = `nadoo_dossier_${userId.slice(0, 8)}.zip`
    const cd = res.headers.get('Content-Disposition')
    if (cd) {
      const utf = /filename\*=UTF-8''([^;]+)/i.exec(cd)
      const plain = /filename="?([^";]+)"?/i.exec(cd)
      if (utf?.[1]) {
        try {
          filename = decodeURIComponent(utf[1])
        } catch {
          filename = utf[1]
        }
      } else if (plain?.[1]) {
        filename = plain[1]
      }
    }
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = filename
    document.body.appendChild(a)
    a.click()
    a.remove()
    URL.revokeObjectURL(url)
  },

  suspendUser: (id: string, reason: string) =>
    api.post(`/v1/admin/users/${id}/suspend`, { reason }),

  reactivateUser: (id: string) => api.post(`/v1/admin/users/${id}/reactivate`),

  listDeals: (status: string, dealType: string, page: number, query = '') => {
    const params = new URLSearchParams({ page: String(page), size: '20' })
    if (status) params.set('status', status)
    if (dealType) params.set('deal_type', dealType)
    if (query.trim()) params.set('query', query.trim())
    return api.get<{ items: Array<Record<string, string>>; total: number }>(`/v1/admin/deals?${params}`)
  },

  getDeal: (id: string) => api.get<Record<string, unknown>>(`/v1/admin/deals/${id}`),

  listDealDepositClaims: (dealId: string) =>
    api.get<{ claims: Array<Record<string, unknown>> }>(`/v1/admin/deals/${dealId}/deposit-claims`),

  resolveDepositClaim: (
    claimId: string,
    body: { approved_amount_rub?: string; comment?: string; reject?: boolean },
  ) => api.post(`/v1/admin/deals/deposit-claims/${claimId}/resolve`, body),

  cancelDeal: (id: string, refund: 'full' | 'deposit_only' | 'none', reason: string) =>
    api.post<Record<string, unknown>>(`/v1/admin/deals/${id}/cancel`, { refund, reason }),

  completeDeal: (id: string, reason: string) =>
    api.post<Record<string, unknown>>(`/v1/admin/deals/${id}/complete`, { reason }),

  forcePayout: (
    id: string,
    target: 'landlord_period' | 'landlord_delivery' | 'landlord_due' | 'tenant_leftover' | 'tenant_full',
    reason: string,
  ) => api.post<Record<string, unknown>>(`/v1/admin/deals/${id}/force-payout`, { target, reason }),

  resolveDispute: (
    id: string,
    resolution: 'refund_initiator' | 'payout_respondent' | 'rejected',
    comment: string,
  ) => api.post<Record<string, string>>(`/v1/admin/deals/${id}/resolve-dispute`, { resolution, comment }),

  listListings: (listingType: 'rental' | 'task', moderationStatus: string, page: number) => {
    const params = new URLSearchParams({
      listing_type: listingType,
      page: String(page),
      size: '20',
    })
    if (moderationStatus) params.set('moderation_status', moderationStatus)
    return api.get<{ items: AdminListingRow[]; total: number }>(`/v1/admin/listings?${params}`)
  },

  getRentalListing: (id: string) => api.get<Record<string, unknown>>(`/v1/admin/listings/rental/${id}`),

  getTaskListing: (id: string) => api.get<Record<string, unknown>>(`/v1/admin/listings/task/${id}`),

  approveListing: (type: 'rental' | 'task', id: string) =>
    api.post(`/v1/admin/listings/${type}/${id}/approve`),

  rejectListing: (type: 'rental' | 'task', id: string, reason: string) =>
    api.post(`/v1/admin/listings/${type}/${id}/reject`, { reason }),

  hideListing: (type: 'rental' | 'task', id: string, reason: string) =>
    api.post(`/v1/admin/listings/${type}/${id}/hide`, { reason }),

  listPendingPayouts: () => api.get<AdminPayoutRow[]>('/v1/admin/payouts'),

  completePayout: (id: string) => api.post(`/v1/admin/payouts/${id}/complete`),

  rejectPayout: (id: string, comment: string) =>
    api.post(`/v1/admin/payouts/${id}/reject`, { comment }),

  listAudit: (page: number) =>
    api.get<{ items: AdminAuditRow[]; total: number }>(`/v1/admin/audit?page=${page}&size=50`),

  listInbox: (status: string, type: string, page: number) => {
    const params = new URLSearchParams({ page: String(page), size: '20' })
    if (status && status !== 'all') params.set('status', status)
    if (type && type !== 'all') params.set('type', type)
    return api.get<{
      items: Array<Record<string, string | null>>
      total: number
      page: number
      size: number
      total_pages?: number
    }>(`/v1/admin/inbox?${params}`)
  },

  getInboxOpenCount: () => api.get<{ open_count: number }>('/v1/admin/inbox/open-count'),

  getInboxDetail: (id: string) => api.get<Record<string, unknown>>(`/v1/admin/inbox/${id}`),

  replyInbox: (id: string, body: string) =>
    api.post<Record<string, string>>(`/v1/admin/inbox/${id}/messages`, { body }),

  inboxAction: (
    id: string,
    payload: {
      action: string
      comment?: string
      amount?: string | number
      user_id?: string
      template_key?: string
      approved_amount_rub?: string | number
      deposit_claim_id?: string
      body?: string
      reject?: boolean
      reason?: string
      event_id?: string
      money_status?: string
    },
  ) => api.post<Record<string, unknown>>(`/v1/admin/inbox/${id}/actions`, payload),

  listClientErrors: (status: string, page: number, size = 20) => {
    const params = new URLSearchParams({ page: String(page), size: String(size) })
    if (status) params.set('status', status)
    return api.get<{
      items: Array<Record<string, string | number | null>>
      total: number
      page: number
      size: number
    }>(`/v1/admin/errors?${params}`)
  },

  getClientErrorsOpenCount: () =>
    api.get<{ open_count: number }>('/v1/admin/errors/open-count'),

  getClientError: (id: string) =>
    api.get<Record<string, unknown>>(`/v1/admin/errors/${id}`),

  markClientErrorSeen: (id: string) =>
    api.post<{ ok: boolean }>(`/v1/admin/errors/${id}/seen`, {}),

  resolveClientError: (id: string, note?: string) =>
    api.post<{ ok: boolean }>(`/v1/admin/errors/${id}/resolve`, note ? { note } : {}),

  resolveClientErrorsBatch: (ids: string[], note?: string) =>
    api.post<{ ok: boolean; resolved: number }>('/v1/admin/errors/resolve-batch', {
      ids,
      ...(note ? { note } : {}),
    }),

  listSecurityEvents: (status: string, page: number) => {
    const params = new URLSearchParams({ page: String(page), size: '20' })
    if (status) params.set('status', status)
    return api.get<{
      items: Array<Record<string, string | number | null>>
      total: number
      page: number
      size: number
    }>(`/v1/admin/security?${params}`)
  },

  getSecurityEventsOpenCount: () =>
    api.get<{ open_count: number }>('/v1/admin/security/open-count'),

  getSecurityEvent: (id: string) =>
    api.get<Record<string, unknown>>(`/v1/admin/security/${id}`),

  markSecurityEventSeen: (id: string) =>
    api.post<{ ok: boolean }>(`/v1/admin/security/${id}/seen`, {}),

  resolveSecurityEvent: (id: string, note?: string) =>
    api.post<{ ok: boolean }>(`/v1/admin/security/${id}/resolve`, note ? { note } : {}),
}

/** Заголовок Authorization для просмотра файла верификации (img/iframe). */
export function adminAuthHeaders(): HeadersInit {
  const token = isStaffHost() ? getStaffAccessSync() : getTokenSync()
  return token ? { Authorization: `Bearer ${token}` } : {}
}

export function fetchStaffMe(): Promise<StaffMe> {
  return api.get<StaffMe>('/v1/staff/auth/me')
}

/** На staff-хосте роль и разделы берутся из /staff/auth/me; пользовательская роль там не действует. */
export async function fetchCurrentRole(): Promise<AdminRole> {
  if (isStaffHost()) {
    const me = await fetchStaffMe()
    return me?.role ?? 'USER'
  }
  const me = await api.get<{ role?: string }>('/v1/users/me')
  return me?.role ?? 'USER'
}

export async function fetchStaffSections(): Promise<string[]> {
  if (!isStaffHost()) return []
  const me = await fetchStaffMe()
  return me?.sections ?? []
}

export function moderationStatusLabel(status: string | undefined): string {
  switch (status) {
    case 'pending':
      return 'На модерации'
    case 'approved':
      return 'Одобрено'
    case 'rejected':
      return 'Отклонено'
    case 'hidden':
      return 'Скрыто'
    default:
      return status ?? '—'
  }
}

export function accountStatusLabel(status: string | undefined): string {
  switch (status) {
    case 'active':
      return 'Активен'
    case 'suspended':
      return 'Заблокирован'
    case 'deleted':
      return 'Удалён'
    default:
      return status ?? '—'
  }
}
