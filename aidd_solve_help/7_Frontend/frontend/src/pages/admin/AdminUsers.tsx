import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { accountStatusLabel, adminApi } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { Spinner } from '../../ui/Spinner'
import { resolveSignupChannel, signupChannelBadgeClass, signupChannelLabel } from './signupChannel'

type UserRow = {
  id: string
  display_name?: string
  phone?: string
  email?: string
  vk_user_id?: string
  signup_channel?: string
  has_parent?: boolean
  registered_at?: string
  verification_level?: number
  balance_rub?: string
  role?: string
  account_status?: string
  online?: boolean
  last_seen_at?: string
}

function contactLine(u: UserRow): string {
  if (u.phone) return u.phone
  if (u.email) return u.email
  if (u.vk_user_id) return `VK ${u.vk_user_id}`
  return ''
}

function formatLastSeen(iso: string | undefined, t: (key: string, opts?: Record<string, string>) => string): string {
  if (!iso) return t('admin.neverSeen')
  const ts = Date.parse(iso)
  if (Number.isNaN(ts)) return iso
  const diffSec = Math.max(0, Math.floor((Date.now() - ts) / 1000))
  if (diffSec < 60) return t('admin.seenJustNow')
  if (diffSec < 3600) return t('admin.seenMinutesAgo', { n: String(Math.floor(diffSec / 60)) })
  if (diffSec < 86400) return t('admin.seenHoursAgo', { n: String(Math.floor(diffSec / 3600)) })
  return t('admin.seenDaysAgo', { n: String(Math.floor(diffSec / 86400)) })
}

export default function AdminUsers() {
  const { t } = useTranslation()
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const [items, setItems] = useState<UserRow[]>([])
  const [total, setTotal] = useState(0)
  const [onlineCount, setOnlineCount] = useState(0)
  const [loading, setLoading] = useState(false)

  const load = useCallback(
    (silent = false) => {
      if (!silent) setLoading(true)
      adminApi
        .listUsers(query, page)
        .then((res) => {
          setItems(res.items as unknown as UserRow[])
          setTotal(res.total)
          setOnlineCount(Number(res.online_count ?? 0))
        })
        .finally(() => {
          if (!silent) setLoading(false)
        })
    },
    [query, page],
  )

  useEffect(() => {
    load(false)
  }, [load])

  useEffect(() => {
    const id = window.setInterval(() => load(true), 30000)
    return () => window.clearInterval(id)
  }, [load])

  return (
    <div className="space-y-md">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="text-sm text-on-surface-variant">
          <span className="inline-flex items-center gap-1.5">
            <span className="inline-block h-2 w-2 rounded-full bg-green-400" aria-hidden />
            {t('admin.onlineNow', { count: String(onlineCount) })}
          </span>
        </p>
      </div>
      <input
        type="search"
        placeholder={t('admin.searchUsersPlaceholder')}
        value={query}
        onChange={(e) => {
          setPage(0)
          setQuery(e.target.value)
        }}
        className="w-full rounded-xl border border-outline-variant/40 bg-surface-container-high px-4 py-2.5 text-sm text-on-surface"
      />
      {loading ? (
        <div className="flex justify-center py-8">
          <Spinner />
        </div>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((u) => (
            <Link
              key={u.id}
              to={adminPath(`/users/${u.id}`)}
              className="block px-4 py-3 hover:bg-surface-container-high"
            >
              <div className="flex items-start justify-between gap-2">
                <div>
                  <p className="font-semibold text-on-surface flex flex-wrap items-center gap-1.5">
                    <span>{u.display_name || u.id}</span>
                    <span
                      className={`inline-flex items-center rounded-full px-2 py-0.5 text-[11px] font-semibold ${signupChannelBadgeClass(resolveSignupChannel(u))}`}
                    >
                      {signupChannelLabel(resolveSignupChannel(u), t)}
                    </span>
                    {u.has_parent ? (
                      <span className="inline-flex items-center rounded-full bg-amber-400/15 px-2 py-0.5 text-[11px] font-semibold text-amber-300">
                        {t('admin.signupChildLinked')}
                      </span>
                    ) : null}
                  </p>
                  <p className="text-xs text-on-surface-variant">{contactLine(u)}</p>
                  <p className="text-xs text-on-surface-variant">
                    {t('admin.verificationLevel', { level: String(u.verification_level ?? 1) })} · {u.balance_rub} ₽ ·{' '}
                    {u.role} · {accountStatusLabel(u.account_status)}
                  </p>
                </div>
                <span
                  className={`shrink-0 inline-flex items-center gap-1.5 text-xs font-semibold ${
                    u.online ? 'text-green-300' : 'text-on-surface-variant'
                  }`}
                >
                  <span
                    className={`inline-block h-2 w-2 rounded-full ${u.online ? 'bg-green-400' : 'bg-outline-variant'}`}
                    aria-hidden
                  />
                  {u.online ? t('admin.online') : formatLastSeen(u.last_seen_at, t)}
                </span>
              </div>
            </Link>
          ))}
        </div>
      )}
      <div className="flex items-center justify-between text-sm">
        <button
          type="button"
          disabled={page <= 0}
          className="text-primary disabled:opacity-40"
          onClick={() => setPage((p) => p - 1)}
        >
          {t('admin.prev')}
        </button>
        <span className="text-on-surface-variant">
          {page + 1} / {Math.max(1, Math.ceil(total / 20))}
        </span>
        <button
          type="button"
          disabled={(page + 1) * 20 >= total}
          className="text-primary disabled:opacity-40"
          onClick={() => setPage((p) => p + 1)}
        >
          {t('admin.next')}
        </button>
      </div>
    </div>
  )
}
