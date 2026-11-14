import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../../auth'
import { accountStatusLabel, adminApi, moderationStatusLabel } from '../../lib/adminApi'
import { GradientButton } from '../../ui/GradientButton'
import { Modal } from '../../ui/Modal'
import { Spinner } from '../../ui/Spinner'
import { AdminVerificationDocPreview } from './AdminVerificationDocPreview'
import { resolveSignupChannel, signupChannelBadgeClass, signupChannelLabel, vkIdFromUser } from './signupChannel'

type ListingRow = {
  id: string
  listing_type: 'rental' | 'task'
  title?: string
  listing_status?: string
  moderation_status?: string
}

type VerificationHistoryItem = {
  id: string
  status?: string
  created_at?: string
  reviewed_at?: string
  reject_reason?: string
  file_count?: number
}

type AssignableRole = 'USER' | 'CEO' | 'ADMIN'

function verificationStatusLabel(status: string | undefined, t: (key: string) => string): string {
  switch (status) {
    case 'pending':
      return t('admin.verificationStatusPending')
    case 'verified':
      return t('admin.verificationStatusVerified')
    case 'rejected':
      return t('admin.verificationStatusRejected')
    default:
      return status ?? '—'
  }
}

function roleLabel(role: string | undefined, t: (key: string) => string): string {
  switch (role) {
    case 'ADMIN':
      return t('admin.roleAdmin')
    case 'CEO':
      return t('admin.roleCeo')
    case 'USER':
      return t('admin.roleUser')
    default:
      return role ?? '—'
  }
}

export default function AdminUserDetail() {
  const { t } = useTranslation()
  const { userId } = useParams<{ userId: string }>()
  const [data, setData] = useState<Record<string, unknown> | null>(null)
  const [verificationHistory, setVerificationHistory] = useState<VerificationHistoryItem[]>([])
  const [expandedDocId, setExpandedDocId] = useState<string | null>(null)
  const [previewIndex, setPreviewIndex] = useState(0)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [suspendOpen, setSuspendOpen] = useState(false)
  const [suspendReason, setSuspendReason] = useState('')
  const [dossierKeyOpen, setDossierKeyOpen] = useState(false)
  const [dossierKey, setDossierKey] = useState(() => sessionStorage.getItem('nadoo_dossier_key') || '')
  const [iAmOwner, setIAmOwner] = useState(false)
  const [myUserId, setMyUserId] = useState<string | null>(null)
  const [draftRole, setDraftRole] = useState<AssignableRole>('USER')

  const load = () => {
    if (!userId) return
    adminApi.getUser(userId).then((u) => {
      setData(u)
      const r = String(u.role ?? 'USER').toUpperCase()
      if (r === 'ADMIN' || r === 'CEO' || r === 'USER') {
        setDraftRole(r)
      } else {
        setDraftRole('USER')
      }
    }).catch(() => setData(null))
    adminApi
      .getUserVerificationHistory(userId)
      .then((rows) => setVerificationHistory(rows as VerificationHistoryItem[]))
      .catch(() => setVerificationHistory([]))
  }

  useEffect(() => {
    load()
  }, [userId])

  useEffect(() => {
    api
      .get<{ id?: string; is_platform_owner?: boolean }>('/v1/users/me')
      .then((me) => {
        setIAmOwner(Boolean(me?.is_platform_owner))
        setMyUserId(me?.id ? String(me.id) : null)
      })
      .catch(() => {
        setIAmOwner(false)
        setMyUserId(null)
      })
  }, [])

  const suspend = async () => {
    if (!userId || !suspendReason.trim()) return
    setBusy(true)
    try {
      await adminApi.suspendUser(userId, suspendReason.trim())
      setSuspendOpen(false)
      setSuspendReason('')
      setMessage(t('admin.userSuspended'))
      load()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.error'))
    } finally {
      setBusy(false)
    }
  }

  const reactivate = async () => {
    if (!userId) return
    setBusy(true)
    try {
      await adminApi.reactivateUser(userId)
      setMessage(t('admin.userReactivated'))
      load()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.error'))
    } finally {
      setBusy(false)
    }
  }

  const saveRole = async () => {
    if (!userId) return
    setBusy(true)
    setMessage('')
    try {
      await adminApi.setUserRole(userId, draftRole)
      setMessage(t('admin.roleUpdated'))
      load()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.error'))
    } finally {
      setBusy(false)
    }
  }

  const downloadDossier = async () => {
    if (!userId) return
    setDossierKeyOpen(true)
  }

  const confirmDownloadDossier = async () => {
    if (!userId) return
    setBusy(true)
    setMessage('')
    try {
      const key = dossierKey.trim()
      if (key) {
        sessionStorage.setItem('nadoo_dossier_key', key)
      } else {
        sessionStorage.removeItem('nadoo_dossier_key')
      }
      await adminApi.downloadUserDossier(userId, key)
      setDossierKeyOpen(false)
      setMessage(t('admin.dossierDownloaded'))
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.error'))
    } finally {
      setBusy(false)
    }
  }

  const toggleDocPreview = (docId: string) => {
    if (expandedDocId === docId) {
      setExpandedDocId(null)
    } else {
      setExpandedDocId(docId)
      setPreviewIndex(0)
    }
  }

  if (!data) {
    return (
      <div className="flex justify-center py-8">
        <Spinner />
      </div>
    )
  }

  const deals = (data.deals as Array<Record<string, string>>) ?? []
  const listings = (data.listings as ListingRow[]) ?? []
  const accountStatus = String(data.account_status ?? 'active')
  const currentRole = String(data.role ?? 'USER')
  const targetIsOwner = Boolean(data.is_platform_owner)
  const canManageRole =
    iAmOwner && userId !== myUserId && !targetIsOwner && accountStatus !== 'deleted'
  const roleDirty = draftRole !== currentRole.toUpperCase()
  const signupChannel = resolveSignupChannel(data)
  const vkUserId = vkIdFromUser(data)

  return (
    <div className="space-y-md">
      <Link to="/app/admin/users" className="text-sm text-primary">
        ← {t('admin.tabUsers')}
      </Link>

      {message && (
        <p className="text-sm text-on-surface-variant rounded-lg bg-surface-container-high px-3 py-2">{message}</p>
      )}

      <div className="glass-panel rounded-xl p-md space-y-2 text-sm">
        <p>
          <span className="text-on-surface-variant">{t('admin.labelName')} </span>
          {String(data.display_name ?? '')}
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelPhone')} </span>
          {String(data.phone || '—')}
        </p>
        <p>
          <span className="text-on-surface-variant">Email: </span>
          {String(data.email || '—')}
        </p>
        <p className="flex flex-wrap items-center gap-2">
          <span className="text-on-surface-variant">{t('admin.labelSignupChannel')} </span>
          <span
            className={`inline-flex items-center rounded-full px-2 py-0.5 text-[11px] font-semibold ${signupChannelBadgeClass(signupChannel)}`}
          >
            {signupChannelLabel(signupChannel, t)}
          </span>
          {data.has_parent ? (
            <span className="inline-flex items-center rounded-full bg-amber-400/15 px-2 py-0.5 text-[11px] font-semibold text-amber-300">
              {t('admin.signupChildLinked')}
            </span>
          ) : null}
        </p>
        {vkUserId ? (
          <p>
            <span className="text-on-surface-variant">{t('admin.labelVkId')} </span>
            {vkUserId}
          </p>
        ) : null}
        <p>
          <span className="text-on-surface-variant">{t('admin.labelRole')} </span>
          {roleLabel(currentRole, t)}
          {targetIsOwner ? (
            <span className="ml-2 text-xs text-on-surface-variant">({t('admin.platformOwnerBadge')})</span>
          ) : null}
        </p>
        {canManageRole ? (
          <div className="rounded-lg border border-outline-variant/30 bg-surface-container-high/40 p-3 space-y-2">
            <p className="text-sm font-semibold text-on-surface">{t('admin.assignRoleTitle')}</p>
            <p className="text-xs text-on-surface-variant">{t('admin.assignRoleHint')}</p>
            <div className="flex flex-wrap items-center gap-2">
              <select
                className="rounded-lg bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-sm text-on-surface"
                value={draftRole}
                disabled={busy}
                onChange={(e) => setDraftRole(e.target.value as AssignableRole)}
              >
                <option value="USER">{t('admin.roleUser')}</option>
                <option value="CEO">{t('admin.roleCeo')}</option>
                <option value="ADMIN">{t('admin.roleAdmin')}</option>
              </select>
              <GradientButton type="button" disabled={busy || !roleDirty} onClick={() => void saveRole()}>
                {t('admin.saveRole')}
              </GradientButton>
            </div>
            <ul className="text-xs text-on-surface-variant list-disc pl-4 space-y-0.5">
              <li>{t('admin.roleUserDesc')}</li>
              <li>{t('admin.roleCeoDesc')}</li>
              <li>{t('admin.roleAdminDesc')}</li>
            </ul>
          </div>
        ) : null}
        <p>
          <span className="text-on-surface-variant">{t('admin.labelAccountStatus')} </span>
          {accountStatusLabel(accountStatus)}
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelVerification')} </span>
          {String(data.verification_status ?? '')} {t('admin.verificationLevel', { level: String(data.verification_level ?? '') })}
        </p>
        <p className="flex items-center gap-2">
          <span className="text-on-surface-variant">{t('admin.labelStatus')} </span>
          <span
            className={`inline-flex items-center gap-1.5 text-sm font-semibold ${
              data.online ? 'text-green-300' : 'text-on-surface-variant'
            }`}
          >
            <span
              className={`inline-block h-2 w-2 rounded-full ${data.online ? 'bg-green-400' : 'bg-outline-variant'}`}
              aria-hidden
            />
            {data.online
              ? t('admin.online')
              : data.last_seen_at
                ? String(data.last_seen_at)
                : t('admin.neverSeen')}
          </span>
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelBalance')} </span>
          {String(data.balance_rub ?? '0')} ₽
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelRegistration')} </span>
          {String(data.registered_at ?? '')}
        </p>

        <div className="flex flex-wrap gap-2 pt-2">
          <button
            type="button"
            className="px-4 py-2 rounded-xl border border-primary/40 text-primary text-sm font-semibold hover:bg-primary/10 disabled:opacity-50"
            disabled={busy}
            onClick={() => void downloadDossier()}
          >
            {t('admin.downloadDossier')}
          </button>
          {accountStatus === 'suspended' ? (
            <GradientButton type="button" disabled={busy} onClick={() => void reactivate()}>
              {t('admin.unsuspend')}
            </GradientButton>
          ) : accountStatus === 'active' && data.role !== 'ADMIN' && data.role !== 'CEO' ? (
            <button
              type="button"
              className="px-4 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm font-semibold"
              onClick={() => setSuspendOpen(true)}
            >
              {t('admin.suspend')}
            </button>
          ) : null}
        </div>
      </div>

      <h3 className="headline text-lg font-bold">{t('admin.verificationHistory')}</h3>
      <div className="glass-panel rounded-xl divide-y divide-outline-variant/20">
        {verificationHistory.length === 0 ? (
          <p className="p-4 text-sm text-on-surface-variant">{t('admin.verificationHistoryEmpty')}</p>
        ) : (
          verificationHistory.map((item) => (
            <div key={item.id} className="px-4 py-3 text-sm space-y-2">
              <div className="flex items-start justify-between gap-2">
                <div>
                  <p className="font-semibold text-on-surface">{verificationStatusLabel(item.status, t)}</p>
                  <p className="text-xs text-on-surface-variant">
                    {t('admin.verificationSubmitted')}: {item.created_at}
                  </p>
                  {item.reviewed_at && (
                    <p className="text-xs text-on-surface-variant">
                      {t('admin.verificationReviewed')}: {item.reviewed_at}
                    </p>
                  )}
                  {item.reject_reason && (
                    <p className="text-xs text-red-300">
                      {t('admin.labelReason')} {item.reject_reason}
                    </p>
                  )}
                  {item.file_count && item.file_count > 1 ? (
                    <p className="text-xs text-on-surface-variant">
                      {item.file_count} {t('admin.documentTitle').toLowerCase()}
                    </p>
                  ) : null}
                </div>
                <button
                  type="button"
                  onClick={() => toggleDocPreview(item.id)}
                  className="shrink-0 px-3 py-1.5 rounded-lg text-xs font-semibold border border-primary/40 text-primary hover:bg-primary/10"
                >
                  {expandedDocId === item.id ? t('admin.hide') : t('admin.viewDocuments')}
                </button>
              </div>
              {expandedDocId === item.id && (
                <div className="space-y-2 pt-2">
                  {(item.file_count ?? 1) > 1 && (
                    <div className="flex flex-wrap gap-2">
                      {Array.from({ length: item.file_count ?? 1 }, (_, i) => (
                        <button
                          key={i}
                          type="button"
                          onClick={() => setPreviewIndex(i)}
                          className={`px-3 py-1.5 rounded-lg text-xs font-semibold border ${
                            previewIndex === i
                              ? 'border-primary bg-primary/20 text-primary'
                              : 'border-outline-variant/40 text-on-surface-variant'
                          }`}
                        >
                          {t('admin.fileN', { n: i + 1 })}
                        </button>
                      ))}
                    </div>
                  )}
                  <div className="rounded-lg border border-outline-variant/30 overflow-hidden bg-black/20 min-h-[200px]">
                    <AdminVerificationDocPreview docId={item.id} index={previewIndex} />
                  </div>
                  <Link to={`/app/admin/verification`} className="text-xs text-primary">
                    {t('admin.tabVerification')} →
                  </Link>
                </div>
              )}
            </div>
          ))
        )}
      </div>

      <h3 className="headline text-lg font-bold">{t('admin.userListings')}</h3>
      <div className="glass-panel rounded-xl divide-y divide-outline-variant/20">
        {listings.length === 0 ? (
          <p className="p-4 text-sm text-on-surface-variant">{t('admin.userListingsEmpty')}</p>
        ) : (
          listings.map((l) => (
            <Link
              key={l.id}
              to={`/app/admin/listings/${l.listing_type}/${l.id}`}
              className="block px-4 py-3 hover:bg-surface-container-high text-sm"
            >
              {l.listing_type === 'rental' ? t('admin.typeRental') : t('admin.typeTaskSingular')} · {l.title} ·{' '}
              {moderationStatusLabel(l.moderation_status)} · {l.listing_status}
            </Link>
          ))
        )}
      </div>

      <h3 className="headline text-lg font-bold">{t('admin.userDeals')}</h3>
      <div className="glass-panel rounded-xl divide-y divide-outline-variant/20">
        {deals.length === 0 ? (
          <p className="p-4 text-sm text-on-surface-variant">{t('admin.userDealsEmpty')}</p>
        ) : (
          deals.map((d) => (
            <Link
              key={d.id}
              to={`/app/admin/deals/${d.id}`}
              className="block px-4 py-3 hover:bg-surface-container-high text-sm"
            >
              {d.deal_type} · {d.status} · {d.total_amount} ₽
            </Link>
          ))
        )}
      </div>

      <Modal open={suspendOpen} onClose={() => setSuspendOpen(false)} title={t('admin.suspendTitle')}>
        <textarea
          className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm text-on-surface min-h-[100px]"
          value={suspendReason}
          onChange={(e) => setSuspendReason(e.target.value)}
          placeholder={t('admin.suspendReasonPlaceholder')}
        />
        <div className="mt-3 flex justify-end">
          <GradientButton type="button" disabled={busy || !suspendReason.trim()} onClick={() => void suspend()}>
            {t('admin.suspend')}
          </GradientButton>
        </div>
      </Modal>

      <Modal open={dossierKeyOpen} onClose={() => setDossierKeyOpen(false)} title={t('admin.dossierKeyTitle')}>
        <p className="text-sm text-on-surface-variant mb-3">{t('admin.dossierKeyHint')}</p>
        <input
          type="password"
          autoComplete="off"
          className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm text-on-surface"
          value={dossierKey}
          onChange={(e) => setDossierKey(e.target.value)}
          placeholder={t('admin.dossierKeyPlaceholder')}
        />
        <div className="mt-3 flex justify-end gap-2">
          <button
            type="button"
            className="px-4 py-2 rounded-xl border border-outline-variant/40 text-sm"
            onClick={() => setDossierKeyOpen(false)}
          >
            {t('admin.hide')}
          </button>
          <GradientButton type="button" disabled={busy} onClick={() => void confirmDownloadDossier()}>
            {t('admin.downloadDossier')}
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}
