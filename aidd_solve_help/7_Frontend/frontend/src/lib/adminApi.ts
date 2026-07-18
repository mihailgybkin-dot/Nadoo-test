import { api, resolveApiBaseUrl } from '../auth'

export type AdminRole = 'ADMIN' | 'CEO' | 'USER' | string

export function isAdminRole(role: string | undefined | null): boolean {
  return role === 'ADMIN' || role === 'CEO'
}

export function isFullAdmin(role: string | undefined | null): boolean {
  return role === 'ADMIN'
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

export const adminApi = {
  getDashboard: () => api.get<AdminDashboard>('/v1/admin/dashboard'),

  getVerificationQueue: (status = 'pending') =>
    api.get<Array<Record<string, string>>>(`/v1/admin/verification/queue?status=${encodeURIComponent(status)}`),

  getVerificationDetail: (id: string) =>
    api.get<Record<string, unknown>>(`/v1/admin/verification/${id}`),

  verificationFileUrl: (id: string, index = 0) =>
    `${resolveApiBaseUrl()}/v1/admin/verification/${id}/file?index=${index}`,

  approveVerification: (id: string) => api.post(`/v1/admin/verification/${id}/approve`),

  rejectVerification: (id: string, reason: string) =>
    api.post(`/v1/admin/verification/${id}/reject`, { reason }),

  listUsers: (query: string, page: number) =>
    api.get<{ items: Array<Record<string, string>>; total: number; page: number }>(
      `/v1/admin/users?query=${encodeURIComponent(query)}&page=${page}&size=20`
    ),

  getUser: (id: string) => api.get<Record<string, unknown>>(`/v1/admin/users/${id}`),

  suspendUser: (id: string, reason: string) =>
    api.post(`/v1/admin/users/${id}/suspend`, { reason }),

  reactivateUser: (id: string) => api.post(`/v1/admin/users/${id}/reactivate`),

  listDeals: (status: string, dealType: string, page: number) => {
    const params = new URLSearchParams({ page: String(page), size: '20' })
    if (status) params.set('status', status)
    if (dealType) params.set('deal_type', dealType)
    return api.get<{ items: Array<Record<string, string>>; total: number }>(`/v1/admin/deals?${params}`)
  },

  getDeal: (id: string) => api.get<Record<string, string>>(`/v1/admin/deals/${id}`),

  cancelDeal: (id: string, refund: 'full' | 'deposit_only' | 'none', reason: string) =>
    api.post<Record<string, string>>(`/v1/admin/deals/${id}/cancel`, { refund, reason }),

  completeDeal: (id: string, reason: string) =>
    api.post<Record<string, string>>(`/v1/admin/deals/${id}/complete`, { reason }),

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
}

/** Заголовок Authorization для просмотра файла верификации (img/iframe). */
export function adminAuthHeaders(): HeadersInit {
  const token = localStorage.getItem('solvehelp_token')
  return token ? { Authorization: `Bearer ${token}` } : {}
}

export async function fetchCurrentRole(): Promise<AdminRole> {
  const me = await api.get<{ role?: string }>('/v1/users/me')
  return me?.role ?? 'USER'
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
