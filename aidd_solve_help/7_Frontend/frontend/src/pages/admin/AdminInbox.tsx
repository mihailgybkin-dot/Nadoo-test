import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { adminApi } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { Spinner } from '../../ui/Spinner'

type InboxRow = {
  id: string
  incident_type?: string | null
  status?: string | null
  title?: string | null
  headline?: string | null
  story?: string | null
  listing_title?: string | null
  deal_status_label?: string | null
  keep_rub?: string | null
  refund_rub?: string | null
  deposit_rub?: string | null
  tenant_name?: string | null
  landlord_name?: string | null
  deal_id?: string | null
  amount_rub?: string | null
  created_at?: string | null
  opened_by_user_id?: string | null
  parties_brief?: string | null
  resolution_note?: string | null
}

type SlaLevel = 'ok' | 'warn' | 'crit'

function slaFromCreatedAt(createdAt: string | null | undefined): { level: SlaLevel; ageLabel: string } {
  if (!createdAt) return { level: 'ok', ageLabel: '—' }
  const created = Date.parse(createdAt)
  if (Number.isNaN(created)) return { level: 'ok', ageLabel: createdAt }
  const ageMs = Date.now() - created
  const hours = ageMs / 3_600_000
  let level: SlaLevel = 'ok'
  if (hours > 24) level = 'crit'
  else if (hours > 2) level = 'warn'

  const totalMin = Math.max(0, Math.floor(ageMs / 60_000))
  const d = Math.floor(totalMin / (60 * 24))
  const h = Math.floor((totalMin % (60 * 24)) / 60)
  const m = totalMin % 60
  const ageLabel = d > 0 ? `${d}д ${h}ч` : h > 0 ? `${h}ч ${m}м` : `${m}м`
  return { level, ageLabel }
}

function slaBorder(level: SlaLevel): string {
  if (level === 'crit') return 'border-l-4 border-l-red-500'
  if (level === 'warn') return 'border-l-4 border-l-amber-400'
  return 'border-l-4 border-l-emerald-500/70'
}

function slaDot(level: SlaLevel): string {
  if (level === 'crit') return 'bg-red-500'
  if (level === 'warn') return 'bg-amber-400'
  return 'bg-emerald-500'
}

function typeLabel(type: string | null | undefined): string {
  switch (type) {
    case 'deal_dispute':
      return 'Спор по сделке'
    case 'deposit_claim_support':
      return 'Претензия по залогу'
    case 'payment_stuck':
      return 'Зависшая оплата'
    case 'support_thread_open':
      return 'Обращение в поддержку'
    default:
      return type || '—'
  }
}

function statusLabel(status: string | null | undefined): string {
  switch (status) {
    case 'open':
      return 'Открыт'
    case 'in_progress':
      return 'В работе'
    case 'resolved':
      return 'Решён'
    default:
      return status || '—'
  }
}

export default function AdminInbox() {
  const { t } = useTranslation()
  const [status, setStatus] = useState('all')
  const [type, setType] = useState('all')
  const [page, setPage] = useState(0)
  const [items, setItems] = useState<InboxRow[]>([])
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    setLoading(true)
    adminApi
      .listInbox(status, type, page)
      .then((res) => {
        setItems((res.items ?? []) as InboxRow[])
        setTotal(Number(res.total ?? 0))
      })
      .catch(() => {
        setItems([])
        setTotal(0)
      })
      .finally(() => setLoading(false))
  }, [status, type, page])

  return (
    <div className="space-y-md">
      <div className="staff-toolbar staff-toolbar--stack">
        <div className="staff-chip-row">
          <span className="staff-chip-row__label">Статус</span>
          {(
            [
              ['all', 'Все'],
              ['open', 'Открыт'],
              ['in_progress', 'В работе'],
              ['resolved', 'Решён'],
            ] as const
          ).map(([value, label]) => (
            <button
              key={value}
              type="button"
              className={`staff-chip${status === value ? ' is-active' : ''}`}
              onClick={() => {
                setPage(0)
                setStatus(value)
              }}
            >
              {label}
            </button>
          ))}
        </div>
        <div className="staff-chip-row">
          <span className="staff-chip-row__label">Тип</span>
          {(
            [
              ['all', 'Все'],
              ['deal_dispute', 'Спор по сделке'],
              ['deposit_claim_support', 'Претензия по залогу'],
              ['payment_stuck', 'Зависшая оплата'],
              ['support_thread_open', 'Обращение в поддержку'],
            ] as const
          ).map(([value, label]) => (
            <button
              key={value}
              type="button"
              className={`staff-chip${type === value ? ' is-active' : ''}`}
              onClick={() => {
                setPage(0)
                setType(value)
              }}
            >
              {label}
            </button>
          ))}
        </div>
      </div>

      {loading ? (
        <div className="flex justify-center py-8">
          <Spinner />
        </div>
      ) : items.length === 0 ? (
        <p className="text-sm text-on-surface-variant text-center py-8">Нет обращений</p>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((row) => {
            const sla = slaFromCreatedAt(row.created_at)
            return (
              <Link
                key={row.id}
                to={adminPath(`/inbox/${row.id}`)}
                className={`block px-4 py-3 hover:bg-surface-container-high ${slaBorder(sla.level)}`}
              >
                <div className="flex items-start gap-2">
                  <span className={`mt-1.5 h-2.5 w-2.5 rounded-full shrink-0 ${slaDot(sla.level)}`} />
                  <div className="min-w-0 flex-1">
                    <p className="font-semibold text-on-surface">
                      {row.headline || `${typeLabel(row.incident_type)} · ${row.title || '—'}`}
                    </p>
                    {row.story ? (
                      <p className="text-sm text-on-surface mt-1 leading-relaxed">{row.story}</p>
                    ) : null}
                    <p className="text-xs text-on-surface-variant mt-1">
                      {row.keep_rub && row.refund_rub
                        ? `Удержать ${row.keep_rub} ₽ · вернуть ${row.refund_rub} ₽`
                        : row.amount_rub
                          ? `${row.amount_rub} ₽`
                          : '—'}
                      {row.listing_title ? ` · ${row.listing_title}` : ''}
                      {row.parties_brief ? ` · ${row.parties_brief}` : ''}
                    </p>
                    <p className="text-xs text-on-surface-variant mt-0.5">
                      {statusLabel(row.status)} · возраст {sla.ageLabel}
                      {row.status !== 'resolved' && (row.resolution_note ?? '').startsWith('[Передано администратору]') && (
                        <span className="ml-2 inline-flex rounded-full bg-amber-400/15 px-2 py-0.5 font-semibold text-amber-300">
                          Передано администратору
                        </span>
                      )}
                    </p>
                  </div>
                </div>
              </Link>
            )
          })}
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
        <span className="text-on-surface-variant">{page + 1}</span>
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
