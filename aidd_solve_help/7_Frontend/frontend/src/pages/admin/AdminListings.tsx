import { useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { adminApi, moderationStatusLabel, type AdminListingRow } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { Spinner } from '../../ui/Spinner'

export default function AdminListings() {
  const { t } = useTranslation()
  const [searchParams, setSearchParams] = useSearchParams()
  const [listingType, setListingType] = useState<'rental' | 'task'>(
    searchParams.get('type') === 'task' ? 'task' : 'rental',
  )
  const [moderationStatus, setModerationStatus] = useState(searchParams.get('status') ?? 'pending')
  const [page, setPage] = useState(0)
  const [items, setItems] = useState<AdminListingRow[]>([])
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    setLoading(true)
    adminApi
      .listListings(listingType, moderationStatus, page)
      .then((res) => {
        setItems(res.items)
        setTotal(res.total)
      })
      .finally(() => setLoading(false))
  }, [listingType, moderationStatus, page])

  useEffect(() => {
    const params: Record<string, string> = { type: listingType }
    if (moderationStatus) params.status = moderationStatus
    setSearchParams(params, { replace: true })
  }, [listingType, moderationStatus, setSearchParams])

  return (
    <div className="space-y-md">
      <div className="staff-toolbar staff-toolbar--stack">
        <div className="staff-chip-row">
          <span className="staff-chip-row__label">Тип</span>
          <button
            type="button"
            className={`staff-chip${listingType === 'rental' ? ' is-active' : ''}`}
            onClick={() => {
              setPage(0)
              setListingType('rental')
            }}
          >
            {t('admin.typeRental')}
          </button>
          <button
            type="button"
            className={`staff-chip${listingType === 'task' ? ' is-active' : ''}`}
            onClick={() => {
              setPage(0)
              setListingType('task')
            }}
          >
            {t('admin.typeTask')}
          </button>
        </div>
        <div className="staff-chip-row">
          <span className="staff-chip-row__label">Модерация</span>
          {(
            [
              ['', t('admin.moderationAll')],
              ['pending', t('admin.moderationPending')],
              ['approved', t('admin.moderationApproved')],
              ['rejected', t('admin.moderationRejected')],
              ['hidden', t('admin.moderationHidden')],
            ] as const
          ).map(([value, label]) => (
            <button
              key={value || 'all'}
              type="button"
              className={`staff-chip${moderationStatus === value ? ' is-active' : ''}`}
              onClick={() => {
                setPage(0)
                setModerationStatus(value)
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
        <p className="text-sm text-on-surface-variant">{t('admin.listingsEmpty')}</p>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((row) => (
            <Link
              key={row.id}
              to={adminPath(`/listings/${row.listing_type}/${row.id}`)}
              className="flex gap-3 px-4 py-3 hover:bg-surface-container-high"
            >
              {row.primary_image_url ? (
                <img
                  src={row.primary_image_url}
                  alt=""
                  className="w-14 h-14 rounded-lg object-cover shrink-0 bg-surface-container-high"
                />
              ) : (
                <div className="w-14 h-14 rounded-lg bg-surface-container-high shrink-0" />
              )}
              <div className="min-w-0 flex-1">
                <p className="font-semibold text-on-surface truncate">{row.title || row.id}</p>
                <p className="text-xs text-on-surface-variant">
                  {row.owner_display_name || row.owner_id} · {row.price} ₽
                </p>
                <p className="text-xs text-on-surface-variant">
                  {moderationStatusLabel(row.moderation_status)} · {row.listing_status} · {row.created_at}
                </p>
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
