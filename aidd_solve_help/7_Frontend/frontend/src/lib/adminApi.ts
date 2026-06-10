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
  total_turnover?: number
  total_platform_commission?: number
}

export const adminApi = {
  getDashboard: () => api.get<AdminDashboard>('/v1/admin/dashboard'),

  getVerificationQueue: (status = 'pending') =>
    api.get<Array<Record<string, string>>>(`/v1/admin/verification/queue?status=${encodeURIComponent(status)}`),

  getVerificationDetail: (id: string) =>
    api.get<Record<string, unknown>>(`/v1/admin/verification/${id}`),

  verificationFileUrl: (id: string) =>
    `${resolveApiBaseUrl()}/v1/admin/verification/${id}/file`,

  approveVerification: (id: string) => api.post(`/v1/admin/verification/${id}/approve`),

  rejectVerification: (id: string, reason: string) =>
    api.post(`/v1/admin/verification/${id}/reject`, { reason }),

  listUsers: (query: string, page: number) =>
    api.get<{ items: Array<Record<string, string>>; total: number; page: number }>(
      `/v1/admin/users?query=${encodeURIComponent(query)}&page=${page}&size=20`
    ),

  getUser: (id: string) => api.get<Record<string, unknown>>(`/v1/admin/users/${id}`),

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
