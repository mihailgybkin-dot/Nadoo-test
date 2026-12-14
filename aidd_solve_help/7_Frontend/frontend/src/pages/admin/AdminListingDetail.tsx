import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { adminApi, moderationStatusLabel } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { GradientButton } from '../../ui/GradientButton'
import { Modal } from '../../ui/Modal'
import { Spinner } from '../../ui/Spinner'

export default function AdminListingDetail() {
  const { t } = useTranslation()
  const { listingType, listingId } = useParams<{ listingType: 'rental' | 'task'; listingId: string }>()
  const type = listingType === 'task' ? 'task' : 'rental'
  const [data, setData] = useState<Record<string, unknown> | null>(null)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [rejectOpen, setRejectOpen] = useState(false)
  const [hideOpen, setHideOpen] = useState(false)
  const [reason, setReason] = useState('')

  const load = () => {
    if (!listingId) return
    const fetcher = type === 'task' ? adminApi.getTaskListing : adminApi.getRentalListing
    fetcher(listingId).then(setData).catch(() => setData(null))
  }

  useEffect(() => {
    load()
  }, [listingId, type])

  const act = async (action: 'approve' | 'reject' | 'hide') => {
    if (!listingId) return
    setBusy(true)
    setMessage('')
    try {
      if (action === 'approve') {
        await adminApi.approveListing(type, listingId)
        setMessage(t('admin.listingApproved'))
      } else if (action === 'reject') {
        await adminApi.rejectListing(type, listingId, reason.trim())
        setRejectOpen(false)
        setReason('')
        setMessage(t('admin.listingRejected'))
      } else {
        await adminApi.hideListing(type, listingId, reason.trim())
        setHideOpen(false)
        setReason('')
        setMessage(t('admin.listingHidden'))
      }
      load()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.error'))
    } finally {
      setBusy(false)
    }
  }

  if (!data) {
    return (
      <div className="flex justify-center py-8">
        <Spinner />
      </div>
    )
  }

  const ownerId = String(data.owner_id ?? data.customer_id ?? '')
  const imageUrl = String(data.primary_image_url ?? '')

  return (
    <div className="space-y-md">
      <Link to={adminPath('/listings')} className="text-sm text-primary">
        ← {t('admin.tabListings')}
      </Link>

      {message && (
        <p className="text-sm text-on-surface-variant rounded-lg bg-surface-container-high px-3 py-2">{message}</p>
      )}

      <div className="glass-panel rounded-xl p-md space-y-3">
        {imageUrl && (
          <img src={imageUrl} alt="" className="w-full max-h-64 object-cover rounded-lg" />
        )}
        <p className="headline text-lg font-bold">
          {type === 'rental' ? String(data.title ?? '') : t('admin.typeTaskSingular')}
        </p>
        <p className="text-sm">
          <span className="text-on-surface-variant">{t('admin.labelType')} </span>
          {type === 'rental' ? t('admin.typeRental') : t('admin.typeTaskSingular')}
        </p>
        <p className="text-sm">
          <span className="text-on-surface-variant">{t('admin.labelModeration')} </span>
          {moderationStatusLabel(String(data.moderation_status ?? ''))}
        </p>
        {data.moderation_note ? (
          <p className="text-sm text-red-300">
            <span className="text-on-surface-variant">{t('admin.labelNote')} </span>
            {String(data.moderation_note)}
          </p>
        ) : null}
        <p className="text-sm">
          <span className="text-on-surface-variant">{t('admin.labelStatus')} </span>
          {String(data.listing_status ?? '')}
        </p>
        <p className="text-sm">
          <span className="text-on-surface-variant">{t('admin.labelAuthor')} </span>
          {String(data.owner_display_name ?? '')}
          {ownerId && (
            <>
              {' '}
              <Link to={adminPath(`/users/${ownerId}`)} className="text-primary">
                {t('admin.profileLink')}
              </Link>
            </>
          )}
        </p>
        {data.description ? (
          <p className="text-sm whitespace-pre-wrap">{String(data.description)}</p>
        ) : null}
        {data.address ? (
          <p className="text-sm">
            <span className="text-on-surface-variant">{t('admin.labelAddress')} </span>
            {String(data.address)}
          </p>
        ) : null}
        <p className="text-sm">
          <span className="text-on-surface-variant">{t('admin.labelPrice')} </span>
          {String(data.price_per_period ?? data.reward_amount ?? '0')} ₽
        </p>
        <p className="text-xs text-on-surface-variant">{t('admin.labelCreated')} {String(data.created_at ?? '')}</p>

        <div className="flex flex-wrap gap-2 pt-2">
          <GradientButton type="button" disabled={busy} onClick={() => void act('approve')}>
            {t('admin.approve')}
          </GradientButton>
          <button
            type="button"
            className="px-4 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm font-semibold"
            onClick={() => setRejectOpen(true)}
          >
            {t('admin.reject')}
          </button>
          <button
            type="button"
            className="px-4 py-2 rounded-xl border border-amber-500/40 text-amber-300 text-sm font-semibold"
            onClick={() => setHideOpen(true)}
          >
            {t('admin.hide')}
          </button>
        </div>
      </div>

      <Modal open={rejectOpen} onClose={() => setRejectOpen(false)} title={t('admin.rejectReasonTitle')}>
        <textarea
          className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm text-on-surface min-h-[100px]"
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          placeholder={t('admin.rejectReasonPlaceholder')}
        />
        <div className="mt-3 flex justify-end">
          <GradientButton type="button" disabled={busy || !reason.trim()} onClick={() => void act('reject')}>
            {t('admin.reject')}
          </GradientButton>
        </div>
      </Modal>

      <Modal open={hideOpen} onClose={() => setHideOpen(false)} title={t('admin.hideReasonTitle')}>
        <textarea
          className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm text-on-surface min-h-[100px]"
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          placeholder={t('admin.hideReasonPlaceholder')}
        />
        <div className="mt-3 flex justify-end">
          <GradientButton type="button" disabled={busy} onClick={() => void act('hide')}>
            {t('admin.hide')}
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}
