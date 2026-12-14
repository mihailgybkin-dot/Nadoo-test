import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { adminApi, type PassportRequisitesBody } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { GradientButton } from '../../ui/GradientButton'
import { Spinner } from '../../ui/Spinner'
import { Modal } from '../../ui/Modal'
import { AdminVerificationDocPreview } from './AdminVerificationDocPreview'

function digitsOnly(value: string): string {
  return value.replace(/\D/g, '')
}

function formatMoscow(iso: unknown): string {
  if (typeof iso !== 'string' || !iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  return d.toLocaleString('ru-RU', { timeZone: 'Europe/Moscow' })
}

type QueueItem = {
  id: string
  user_id: string
  display_name?: string
  phone?: string
  created_at?: string
  reviewed_at?: string
  status?: string
  reject_reason?: string
  file_count?: number
}

type StatusFilter = 'pending' | 'rejected' | 'verified' | 'all'

function statusBadgeClass(status: string | undefined): string {
  switch (status) {
    case 'pending':
      return 'bg-amber-500/20 text-amber-200'
    case 'verified':
      return 'bg-green-500/20 text-green-200'
    case 'rejected':
      return 'bg-red-500/20 text-red-300'
    default:
      return 'bg-surface-container-high text-on-surface-variant'
  }
}

export default function AdminVerification() {
  const { t } = useTranslation()
  const [statusFilter, setStatusFilter] = useState<StatusFilter>('pending')
  const [queue, setQueue] = useState<QueueItem[]>([])
  const [loading, setLoading] = useState(true)
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [detail, setDetail] = useState<Record<string, unknown> | null>(null)
  const [rejectOpen, setRejectOpen] = useState(false)
  const [rejectReason, setRejectReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [previewIndex, setPreviewIndex] = useState(0)
  const [fixLastName, setFixLastName] = useState('')
  const [fixFirstName, setFixFirstName] = useState('')
  const [fixMiddleName, setFixMiddleName] = useState('')
  const [passportSeries, setPassportSeries] = useState('')
  const [passportNumber, setPassportNumber] = useState('')
  const [confirmStep, setConfirmStep] = useState(false)

  const loadQueue = useCallback(() => {
    setLoading(true)
    adminApi
      .getVerificationQueue(statusFilter)
      .then((rows) => setQueue(rows as unknown as QueueItem[]))
      .catch((e: Error) => setMessage(e.message))
      .finally(() => setLoading(false))
  }, [statusFilter])

  useEffect(() => {
    loadQueue()
    setSelectedId(null)
    setDetail(null)
  }, [loadQueue])

  useEffect(() => {
    setPreviewIndex(0)
  }, [selectedId])

  const resetForm = () => {
    setConfirmStep(false)
    setFixLastName('')
    setFixFirstName('')
    setFixMiddleName('')
    setPassportSeries('')
    setPassportNumber('')
  }

  const fillForm = (d: Record<string, unknown>) => {
    setConfirmStep(false)
    setFixLastName(String(d.confirmed_last_name ?? ''))
    setFixFirstName(String(d.confirmed_first_name ?? ''))
    setFixMiddleName(String(d.confirmed_middle_name ?? ''))
    setPassportSeries(String(d.passport_series ?? ''))
    setPassportNumber(String(d.passport_number ?? ''))
  }

  const requisitesBody = (): PassportRequisitesBody => ({
    last_name: fixLastName.trim(),
    first_name: fixFirstName.trim(),
    middle_name: fixMiddleName.trim(),
    passport_series: digitsOnly(passportSeries),
    passport_number: digitsOnly(passportNumber),
  })

  const formReady = () =>
    fixLastName.trim().length > 0 &&
    fixFirstName.trim().length > 0 &&
    fixLastName.trim().length <= 100 &&
    fixFirstName.trim().length <= 100 &&
    fixMiddleName.trim().length <= 100 &&
    digitsOnly(passportSeries).length === 4 &&
    digitsOnly(passportNumber).length === 6

  const openDetail = (id: string) => {
    setSelectedId(id)
    setDetail(null)
    resetForm()
    adminApi
      .getVerificationDetail(id)
      .then((d) => {
        setDetail(d)
        if (String(d.status ?? '') === 'verified') fillForm(d)
      })
      .catch((e: Error) => setMessage(e.message))
  }

  const reloadOpenCard = async (id: string) => {
    const d = await adminApi.getVerificationDetail(id)
    setDetail(d)
    fillForm(d)
    loadQueue()
  }

  const approve = async () => {
    if (!selectedId || !formReady()) return
    if (!confirmStep) {
      setConfirmStep(true)
      return
    }
    setBusy(true)
    try {
      await adminApi.approveVerification(selectedId, requisitesBody())
      await reloadOpenCard(selectedId)
      setMessage(t('admin.verificationApproved'))
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.error'))
    } finally {
      setBusy(false)
    }
  }

  const correct = async () => {
    if (!selectedId || !formReady()) return
    setBusy(true)
    try {
      await adminApi.correctVerification(selectedId, requisitesBody())
      await reloadOpenCard(selectedId)
      setMessage(t('admin.passportCorrected'))
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.error'))
    } finally {
      setBusy(false)
    }
  }

  const reject = async () => {
    if (!selectedId || !rejectReason.trim()) return
    setBusy(true)
    try {
      await adminApi.rejectVerification(selectedId, rejectReason.trim())
      setRejectOpen(false)
      setRejectReason('')
      setSelectedId(null)
      setDetail(null)
      loadQueue()
      setMessage(t('admin.verificationRejected'))
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.error'))
    } finally {
      setBusy(false)
    }
  }

  const filesMeta = Array.isArray(detail?.files)
    ? (detail.files as Array<{ index?: number; name?: string }>)
    : []
  const fileCount = Number(detail?.file_count ?? filesMeta.length ?? 0) || 0
  const detailStatus = String(detail?.status ?? 'pending')
  const isPending = detailStatus === 'pending'
  const filesPurged = Boolean(detail?.files_purged_at) || detail?.files_remain === false
  const filesRemain = Boolean(detail) && !filesPurged && fileCount > 0
  const seriesDigits = digitsOnly(passportSeries)
  const numberDigits = digitsOnly(passportNumber)
  const canConfirm = formReady()
  const typedLine = [fixLastName.trim(), fixFirstName.trim(), fixMiddleName.trim()].filter(Boolean).join(' ')
  const savedLine = [detail?.confirmed_last_name, detail?.confirmed_first_name, detail?.confirmed_middle_name]
    .map((v) => String(v ?? '').trim())
    .filter(Boolean)
    .join(' ')
  const savedPassport = [detail?.passport_series, detail?.passport_number]
    .map((v) => String(v ?? '').trim())
    .filter(Boolean)
    .join(' ')
  const fieldClass =
    'w-full rounded-lg bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-sm text-on-surface'

  const statusLabel = (status: string | undefined) => {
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

  const tabs: { key: StatusFilter; label: string }[] = [
    { key: 'pending', label: t('admin.verificationStatusPending') },
    { key: 'rejected', label: t('admin.verificationStatusRejected') },
    { key: 'verified', label: t('admin.verificationStatusVerified') },
    { key: 'all', label: t('admin.verificationStatusAll') },
  ]

  return (
    <div className="space-y-md">
      <div className="flex flex-wrap gap-2">
        {tabs.map((tab) => (
          <button
            key={tab.key}
            type="button"
            onClick={() => setStatusFilter(tab.key)}
            className={`px-3 py-1.5 rounded-lg text-xs font-semibold border transition-colors ${
              statusFilter === tab.key
                ? 'border-primary bg-primary/20 text-primary'
                : 'border-outline-variant/40 text-on-surface-variant hover:bg-surface-container-high'
            }`}
          >
            {tab.label}
          </button>
        ))}
      </div>

      {message && (
        <p className="text-sm text-on-surface-variant rounded-lg bg-surface-container-high px-3 py-2">{message}</p>
      )}
      {loading ? (
        <div className="flex justify-center py-8">
          <Spinner />
        </div>
      ) : queue.length === 0 ? (
        <p className="text-on-surface-variant text-sm">{t('admin.queueEmpty')}</p>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {queue.map((row) => (
            <button
              key={row.id}
              type="button"
              onClick={() => openDetail(row.id)}
              className={`w-full text-left px-4 py-3 hover:bg-surface-container-high transition-colors ${
                selectedId === row.id ? 'bg-surface-container-high' : ''
              }`}
            >
              <div className="flex items-start justify-between gap-2">
                <div>
                  <p className="font-semibold text-on-surface">{row.display_name || row.user_id}</p>
                  <p className="text-xs text-on-surface-variant">{row.phone}</p>
                  <p className="text-xs text-on-surface-variant">
                    {t('admin.verificationSubmitted')}: {row.created_at}
                  </p>
                  {row.reviewed_at && (
                    <p className="text-xs text-on-surface-variant">
                      {t('admin.verificationReviewed')}: {row.reviewed_at}
                    </p>
                  )}
                  {row.reject_reason && (
                    <p className="text-xs text-red-300 mt-1">
                      {t('admin.labelReason')} {row.reject_reason}
                    </p>
                  )}
                </div>
                <span className={`shrink-0 px-2 py-0.5 rounded text-xs font-semibold ${statusBadgeClass(row.status)}`}>
                  {statusLabel(row.status)}
                </span>
              </div>
            </button>
          ))}
        </div>
      )}

      {selectedId && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <div className="flex items-center justify-between gap-2">
            <h2 className="headline text-lg font-bold">{t('admin.application')}</h2>
            <span className={`px-2 py-0.5 rounded text-xs font-semibold ${statusBadgeClass(detailStatus)}`}>
              {statusLabel(detailStatus)}
            </span>
          </div>
          {!detail ? (
            <Spinner />
          ) : (
            <>
              <p className="text-sm">
                <span className="text-on-surface-variant">{t('admin.labelName')} </span>
                {String(detail.display_name ?? '')}
              </p>
              <p className="text-sm">
                <span className="text-on-surface-variant">{t('admin.labelPhone')} </span>
                {String(detail.phone ?? '')}
              </p>
              <p className="text-sm">
                <Link to={adminPath(`/users/${String(detail.user_id ?? '')}`)} className="text-primary text-sm">
                  {t('admin.viewUserProfile')}
                </Link>
              </p>
              <p className="text-sm">
                <span className="text-on-surface-variant">{t('admin.labelEmailVerified')} </span>
                {detail.email_verified ? t('admin.yes') : t('admin.no')}
              </p>
              <p className="text-sm">
                <span className="text-on-surface-variant">{t('admin.labelPdConsent')} </span>
                {detail.pd_consent ? t('admin.yes') : t('admin.no')}
              </p>
              {detail.reject_reason ? (
                <p className="text-sm text-red-300">
                  <span className="text-on-surface-variant">{t('admin.labelReason')} </span>
                  {String(detail.reject_reason)}
                </p>
              ) : null}
              {detail.reviewed_at ? (
                <p className="text-sm">
                  <span className="text-on-surface-variant">{t('admin.verificationReviewed')}: </span>
                  {String(detail.reviewed_at)}
                </p>
              ) : null}
              {filesRemain && fileCount > 1 && (
                <div className="flex flex-wrap gap-2">
                  {Array.from({ length: fileCount }, (_, i) => (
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
                      {filesMeta[i]?.name ? filesMeta[i].name : t('admin.fileN', { n: i + 1 })}
                    </button>
                  ))}
                </div>
              )}
              {filesRemain && (
                <div className="rounded-lg border border-outline-variant/30 overflow-hidden bg-black/20 min-h-[200px]">
                  <AdminVerificationDocPreview docId={selectedId} index={previewIndex} />
                </div>
              )}
              {detailStatus === 'verified' && !filesRemain && (
                <div className="space-y-1">
                  <p className="text-sm text-on-surface-variant">{t('admin.passportScanDeleted')}</p>
                  <p className="text-lg font-bold text-on-surface">
                    {savedLine}
                    {savedPassport ? `, ${savedPassport}` : ''}
                  </p>
                </div>
              )}
              {(isPending || (detailStatus === 'verified' && filesRemain)) && (
                <div className="rounded-lg border border-outline-variant/30 bg-surface-container-high/50 p-3 space-y-2">
                  {isPending && confirmStep ? null : detailStatus === 'verified' && filesRemain && detail.files_purge_at ? (
                    <p className="text-sm text-on-surface">
                      {t('admin.passportScanDeletesAt', { when: formatMoscow(detail.files_purge_at) })}
                    </p>
                  ) : (
                    <p className="text-xs text-on-surface-variant">{t('admin.fioFixHint')}</p>
                  )}
                  {isPending && confirmStep ? (
                    <>
                      <p className="text-xs uppercase tracking-wide text-on-surface-variant">
                        {t('admin.passportConfirmTitle')}
                      </p>
                      <p className="text-xl font-bold text-on-surface">
                        {typedLine}, {seriesDigits} {numberDigits}
                      </p>
                      <p className="text-sm text-on-surface">{t('admin.passportConfirmNote')}</p>
                    </>
                  ) : (
                    <div className="grid grid-cols-2 gap-2">
                      <input
                        value={fixLastName}
                        onChange={(e) => setFixLastName(e.target.value)}
                        placeholder={t('admin.fioFixLastName')}
                        className={fieldClass}
                      />
                      <input
                        value={fixFirstName}
                        onChange={(e) => setFixFirstName(e.target.value)}
                        placeholder={t('admin.fioFixFirstName')}
                        className={fieldClass}
                      />
                      <input
                        value={fixMiddleName}
                        onChange={(e) => setFixMiddleName(e.target.value)}
                        placeholder={t('admin.passportMiddleName')}
                        className={`${fieldClass} col-span-2`}
                      />
                      <input
                        value={passportSeries}
                        onChange={(e) => setPassportSeries(e.target.value)}
                        placeholder={t('admin.passportSeries')}
                        inputMode="numeric"
                        className={fieldClass}
                      />
                      <input
                        value={passportNumber}
                        onChange={(e) => setPassportNumber(e.target.value)}
                        placeholder={t('admin.passportNumber')}
                        inputMode="numeric"
                        className={fieldClass}
                      />
                    </div>
                  )}
                  <div className="flex flex-wrap gap-2">
                    {isPending && confirmStep ? (
                      <>
                        <GradientButton type="button" disabled={busy} onClick={() => void approve()}>
                          {t('admin.passportConfirmDelete')}
                        </GradientButton>
                        <button
                          type="button"
                          className="px-4 py-2 rounded-xl border border-outline-variant/40 text-sm font-semibold text-on-surface"
                          onClick={() => setConfirmStep(false)}
                        >
                          {t('admin.passportBackToEdit')}
                        </button>
                      </>
                    ) : isPending ? (
                      <GradientButton type="button" disabled={busy || !canConfirm} onClick={() => void approve()}>
                        {t('admin.approve')}
                      </GradientButton>
                    ) : (
                      <GradientButton type="button" disabled={busy || !canConfirm} onClick={() => void correct()}>
                        {t('admin.passportSaveCorrection')}
                      </GradientButton>
                    )}
                    {isPending && (
                      <button
                        type="button"
                        className="px-4 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm font-semibold"
                        onClick={() => setRejectOpen(true)}
                      >
                        {t('admin.reject')}
                      </button>
                    )}
                  </div>
                </div>
              )}
            </>
          )}
        </div>
      )}

      <Modal open={rejectOpen} onClose={() => setRejectOpen(false)} title={t('admin.rejectReasonTitle')}>
        <textarea
          className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm text-on-surface min-h-[100px]"
          value={rejectReason}
          onChange={(e) => setRejectReason(e.target.value)}
          placeholder={t('admin.rejectReasonPlaceholder')}
        />
        <div className="mt-3 flex justify-end gap-2">
          <GradientButton type="button" disabled={busy || !rejectReason.trim()} onClick={() => void reject()}>
            {t('admin.reject')}
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}
