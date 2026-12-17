import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { accountStatusLabel, adminApi } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { Spinner } from '../../ui/Spinner'
import { Icon } from '../../ui/Icon'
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

function levelLabel(level: number | undefined): string {
  if (level == null) return '—'
  if (level >= 3) return 'сделки'
  if (level >= 2) return 'проверка'
  if (level >= 1) return 'телефон'
  return 'старт'
}

function initialOf(name: string | undefined): string {
  const s = (name || '?').trim()
  return s ? s[0]!.toUpperCase() : '?'
}

export default function AdminUsers() {
  const { t } = useTranslation()
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const [items, setItems] = useState<UserRow[]>([])
  const [total, setTotal] = useState(0)
  const [onlineCount, setOnlineCount] = useState(0)
  const [loading, setLoading] = useState(false)
  const [selectedId, setSelectedId] = useState<string | null>(null)

  const load = useCallback(
    (silent = false) => {
      if (!silent) setLoading(true)
      adminApi
        .listUsers(query, page)
        .then((res) => {
          const rows = res.items as unknown as UserRow[]
          setItems(rows)
          setTotal(res.total)
          setOnlineCount(Number(res.online_count ?? 0))
          setSelectedId((prev) => {
            if (prev && rows.some((u) => u.id === prev)) return prev
            return rows[0]?.id ?? null
          })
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

  const selected = items.find((u) => u.id === selectedId) ?? null
  const status = selected ? accountStatusLabel(selected.account_status) : ''
  const blocked = selected?.account_status === 'suspended' || selected?.account_status === 'blocked'

  return (
    <div>
      <p className="staff-page-lead">
        Список людей и карточка · онлайн сейчас: {onlineCount.toLocaleString('ru-RU')}
      </p>

      <div className="staff-desk staff-desk--users">
        <section className="staff-panel">
          <div className="staff-panel__head">
            <h2 className="staff-panel__title">Пользователи</h2>
            <span className="text-xs text-on-surface-variant">{total.toLocaleString('ru-RU')}</span>
          </div>
          <div className="px-3 pt-3">
            <input
              type="search"
              placeholder="Телефон, имя, email"
              value={query}
              onChange={(e) => {
                setPage(0)
                setQuery(e.target.value)
              }}
              className="w-full rounded-xl border border-[var(--staff-border)] bg-[rgb(var(--c-surface-container-high))] px-3 py-2.5 text-sm text-on-surface"
            />
          </div>
          <div className="staff-panel__body">
            {loading ? (
              <div className="flex justify-center py-10">
                <Spinner />
              </div>
            ) : items.length === 0 ? (
              <p className="px-3 py-8 text-sm text-on-surface-variant text-center">Никого не найдено</p>
            ) : (
              items.map((u) => {
                const st = accountStatusLabel(u.account_status)
                const isBlocked = u.account_status === 'suspended' || u.account_status === 'blocked'
                return (
                  <button
                    key={u.id}
                    type="button"
                    onClick={() => setSelectedId(u.id)}
                    className={`staff-row${selectedId === u.id ? ' is-active' : ''}`}
                  >
                    <div className="staff-row__top">
                      <div>
                        <div className="staff-row__name flex flex-wrap items-center gap-1.5">
                          <span>{u.display_name || u.id}</span>
                          <span
                            className={`inline-flex items-center rounded-full px-2 py-0.5 text-[11px] font-semibold ${signupChannelBadgeClass(resolveSignupChannel(u))}`}
                          >
                            {signupChannelLabel(resolveSignupChannel(u), t)}
                          </span>
                        </div>
                        <div className="staff-row__sub">{contactLine(u) || '—'}</div>
                      </div>
                      <div className="flex flex-col items-end gap-1">
                        <span className={`staff-pill ${isBlocked ? 'staff-pill--bad' : 'staff-pill--ok'}`}>
                          {isBlocked ? 'заблокирован' : 'активен'}
                        </span>
                        <span className="staff-pill staff-pill--muted">{levelLabel(u.verification_level)}</span>
                      </div>
                    </div>
                    <div className="staff-row__sub mt-1">{st}</div>
                  </button>
                )
              })
            )}
          </div>
          {(page > 0 || items.length >= 20) && (
            <div className="flex justify-between gap-2 px-3 py-3 border-t border-[var(--staff-border)]">
              <button
                type="button"
                className="staff-btn staff-btn--ghost"
                disabled={page === 0}
                onClick={() => setPage((p) => Math.max(0, p - 1))}
              >
                Назад
              </button>
              <button
                type="button"
                className="staff-btn staff-btn--ghost"
                disabled={items.length < 20}
                onClick={() => setPage((p) => p + 1)}
              >
                Ещё
              </button>
            </div>
          )}
        </section>

        <section className="staff-panel">
          <div className="staff-panel__head">
            <h2 className="staff-panel__title">Карточка пользователя</h2>
          </div>
          <div className="staff-panel__body staff-panel__body--pad">
            {!selected ? (
              <p className="text-sm text-on-surface-variant py-10 text-center">Выберите человека слева</p>
            ) : (
              <>
                <div className="staff-card-hero">
                  <span className="staff-card-avatar">{initialOf(selected.display_name)}</span>
                  <div>
                    <h3 className="staff-card-hero__name">{selected.display_name || selected.id}</h3>
                    <p className="staff-card-hero__meta">
                      {blocked ? 'заблокирован' : 'активен'}
                      {!blocked && selected.verification_level != null && selected.verification_level >= 3
                        ? ' · может совершать сделки'
                        : ''}
                      {status ? ` · ${status}` : ''}
                    </p>
                  </div>
                </div>

                <div className="staff-link-stack">
                  <Link to={adminPath(`/users/${selected.id}`)} className="staff-link-tile">
                    <div>
                      <div className="staff-link-tile__title">Верификация</div>
                      <div className="staff-link-tile__sub">
                        уровень {selected.verification_level ?? 0} · {levelLabel(selected.verification_level)}
                      </div>
                    </div>
                    <Icon name="chevron_right" size={20} />
                  </Link>
                  <Link to={adminPath(`/deals?user=${selected.id}`)} className="staff-link-tile">
                    <div>
                      <div className="staff-link-tile__title">Сделки</div>
                      <div className="staff-link-tile__sub">аренда и задания</div>
                    </div>
                    <Icon name="chevron_right" size={20} />
                  </Link>
                  <Link to={adminPath(`/listings?user=${selected.id}`)} className="staff-link-tile">
                    <div>
                      <div className="staff-link-tile__title">Объявления</div>
                      <div className="staff-link-tile__sub">его публикации</div>
                    </div>
                    <Icon name="chevron_right" size={20} />
                  </Link>
                  <Link to={adminPath(`/payouts?user=${selected.id}`)} className="staff-link-tile">
                    <div>
                      <div className="staff-link-tile__title">Выплаты</div>
                      <div className="staff-link-tile__sub">история выводов</div>
                    </div>
                    <Icon name="chevron_right" size={20} />
                  </Link>
                  <Link to={adminPath(`/inbox?user=${selected.id}`)} className="staff-link-tile">
                    <div>
                      <div className="staff-link-tile__title">Обращения</div>
                      <div className="staff-link-tile__sub">переписка с поддержкой</div>
                    </div>
                    <Icon name="chevron_right" size={20} />
                  </Link>
                  <Link to={adminPath(`/users/${selected.id}`)} className="staff-link-tile">
                    <div>
                      <div className="staff-link-tile__title">Полная карточка</div>
                      <div className="staff-link-tile__sub">блокировка, досье, детали</div>
                    </div>
                    <Icon name="chevron_right" size={20} />
                  </Link>
                </div>
              </>
            )}
          </div>
        </section>
      </div>
    </div>
  )
}
