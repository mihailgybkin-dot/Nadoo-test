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

function pillClass(status: string | undefined): string {
  switch (status) {
    case 'pending':
      return 'staff-pill staff-pill--wait'
    case 'verified':
      return 'staff-pill staff-pill--ok'
    case 'rejected':
      return 'staff-pill staff-pill--bad'
    default:
      return 'staff-pill staff-pill--muted'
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

  const openDetail = useCallback((id: string) => {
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
  }, [])

  const loadQueue = useCallback(() => {
    setLoading(true)
    adminApi
      .getVerificationQueue(statusFilter)
      .then((rows) => setQueue(rows as unknown as QueueItem[]))
      .catch((e: Error) => setMessage(e.message))
      .finally(() => setLoading(false))
  }, [statusFilter])

  useEffect(() => {
    setSelectedId(null)
    setDetail(null)
    loadQueue()
  }, [loadQueue])

  useEffect(() => {
    if (loading || selectedId || queue.length === 0) return
    openDetail(queue[0].id)
  }, [loading, queue, selectedId, openDetail])

  useEffect(() => {
    setPreviewIndex(0)
  }, [selectedId])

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
    'w-full rounded-xl bg-[rgb(var(--c-surface-container-high))] border border-[var(--staff-border)] px-3 py-2.5 text-sm text-on-surface'

  const statusLabel = (status: string | undefined) => {
    switch (status) {
      case 'pending':
        return 'ожидает'
      case 'verified':
        return 'одобрена'
      case 'rejected':
        return 'отклонена'
      default:
        return status ?? '—'
    }
  }

  const tabs: { key: StatusFilter; label: string }[] = [
    { key: 'pending', label: 'На проверке' },
    { key: 'rejected', label: 'Отклонённые' },
    { key: 'verified', label: 'Одобренные' },
    { key: 'all', label: 'Все' },
  ]

  return (
    <div>
      <p className="staff-page-lead">Сверить ФИО и паспорт с документом, затем одобрить или отклонить</p>
      {message && (
        <p className="mb-3 text-sm text-on-surface-variant rounded-xl bg-[rgb(var(--c-surface-container))] px-3 py-2 border border-[var(--staff-border)]">
          {message}
        </p>
      )}

      <div className="staff-desk">
        <section className="staff-panel">
          <div className="staff-panel__head" style={{ flexWrap: 'wrap', gap: 10 }}>
            <h2 className="staff-panel__title">Очередь</h2>
            <div className="staff-chip-row">
              {tabs.map((tab) => (
                <button
                  key={tab.key}
                  type="button"
                  className={`staff-chip${statusFilter === tab.key ? ' is-active' : ''}`}
                  onClick={() => setStatusFilter(tab.key)}
                >
                  {tab.label}
                </button>
              ))}
            </div>
          </div>
          <div className="staff-panel__body">
            {loading ? (
              <div className="flex justify-center py-10">
                <Spinner />
              </div>
            ) : queue.length === 0 ? (
              <p className="px-3 py-8 text-sm text-on-surface-variant text-center">{t('admin.queueEmpty')}</p>
            ) : (
              queue.map((row) => (
                <button
                  key={row.id}
                  type="button"
                  onClick={() => openDetail(row.id)}
                  className={`staff-row${selectedId === row.id ? ' is-active' : ''}`}
                >
                  <div className="staff-row__top">
                    <div>
                      <div className="staff-row__name">{row.display_name || row.user_id}</div>
                      <div className="staff-row__sub">{row.phone || '—'}</div>
                    </div>
                    <span className={pillClass(row.status)}>{statusLabel(row.status)}</span>
                  </div>
                </button>
              ))
            )}
          </div>
        </section>

        <section className="staff-panel">
          <div className="staff-panel__head">
            <h2 className="staff-panel__title">Карточка проверки</h2>
            {selectedId && detail && (
              <span className={pillClass(detailStatus)}>{statusLabel(detailStatus)}</span>
            )}
          </div>
          <div className="staff-panel__body staff-panel__body--pad">
            {!selectedId ? (
              <p className="text-sm text-on-surface-variant py-10 text-center">Выберите заявку слева</p>
            ) : !detail ? (
              <div className="flex justify-center py-10">
                <Spinner />
              </div>
            ) : (
              <>
                <p className="text-sm text-on-surface-variant mb-3">
                  Сверить ФИО, серию и номер с документом ·{' '}
                  <Link to={adminPath(`/users/${String(detail.user_id ?? '')}`)} className="text-primary font-semibold">
                    профиль пользователя
                  </Link>
                </p>

                <div className="staff-verify-grid">
                  <div>
                    {filesRemain && fileCount > 1 && (
                      <div className="flex flex-wrap gap-2 mb-2">
                        {Array.from({ length: fileCount }, (_, i) => (
                          <button
                            key={i}
                            type="button"
                            onClick={() => setPreviewIndex(i)}
                            className={`px-3 py-1.5 rounded-lg text-xs font-semibold border ${
                              previewIndex === i
                                ? 'border-primary bg-primary/20 text-primary'
                                : 'border-[var(--staff-border)] text-on-surface-variant'
                            }`}
                          >
                            {filesMeta[i]?.name ? filesMeta[i].name : t('admin.fileN', { n: i + 1 })}
                          </button>
                        ))}
                      </div>
                    )}
                    {filesRemain ? (
                      <div className="staff-verify-preview">
                        <AdminVerificationDocPreview docId={selectedId} index={previewIndex} />
                      </div>
                    ) : (
                      <div className="staff-verify-preview flex items-center justify-center p-6 text-center text-sm text-on-surface-variant">
                        {detailStatus === 'verified'
                          ? t('admin.passportScanDeleted')
                          : 'Фото паспорта, только для модератора'}
                      </div>
                    )}
                  </div>

                  <div className="staff-verify-fields">
                    {detailStatus === 'verified' && !filesRemain && (
                      <p className="text-lg font-bold text-on-surface mb-2">
                        {savedLine}
                        {savedPassport ? `, ${savedPassport}` : ''}
                      </p>
                    )}
                    {(isPending || (detailStatus === 'verified' && filesRemain)) && (
                      <>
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
                          <>
                            {detailStatus === 'verified' && filesRemain && detail.files_purge_at ? (
                              <p className="text-sm text-on-surface">
                                {t('admin.passportScanDeletesAt', { when: formatMoscow(detail.files_purge_at) })}
                              </p>
                            ) : (
                              <p className="text-xs text-on-surface-variant">{t('admin.fioFixHint')}</p>
                            )}
                            <input
                              value={fixLastName}
                              onChange={(e) => setFixLastName(e.target.value)}
                              placeholder="Фамилия"
                              className={fieldClass}
                            />
                            <input
                              value={fixFirstName}
                              onChange={(e) => setFixFirstName(e.target.value)}
                              placeholder="Имя"
                              className={fieldClass}
                            />
                            <input
                              value={fixMiddleName}
                              onChange={(e) => setFixMiddleName(e.target.value)}
                              placeholder="Отчество"
                              className={fieldClass}
                            />
                            <input
                              value={passportSeries}
                              onChange={(e) => setPassportSeries(e.target.value)}
                              placeholder="Серия"
                              inputMode="numeric"
                              className={fieldClass}
                            />
                            <input
                              value={passportNumber}
                              onChange={(e) => setPassportNumber(e.target.value)}
                              placeholder="Номер"
                              inputMode="numeric"
                              className={fieldClass}
                            />
                          </>
                        )}
                        <div className="staff-verify-actions">
                          {isPending && confirmStep ? (
                            <>
                              <GradientButton type="button" disabled={busy} onClick={() => void approve()}>
                                {t('admin.passportConfirmDelete')}
                              </GradientButton>
                              <button
                                type="button"
                                className="staff-btn staff-btn--ghost"
                                onClick={() => setConfirmStep(false)}
                              >
                                {t('admin.passportBackToEdit')}
                              </button>
                            </>
                          ) : isPending ? (
                            <GradientButton type="button" disabled={busy || !canConfirm} onClick={() => void approve()}>
                              Одобрить
                            </GradientButton>
                          ) : (
                            <GradientButton type="button" disabled={busy || !canConfirm} onClick={() => void correct()}>
                              {t('admin.passportSaveCorrection')}
                            </GradientButton>
                          )}
                          {isPending && (
                            <button
                              type="button"
                              className="staff-btn staff-btn--danger-outline"
                              onClick={() => setRejectOpen(true)}
                            >
                              Отклонить
                            </button>
                          )}
                        </div>
                      </>
                    )}
                    <p className="text-xs text-on-surface-variant mt-2">
                      После решения заявка уходит из очереди. Это ежедневная работа модератора.
                    </p>
                  </div>
                </div>
              </>
            )}
          </div>
        </section>
      </div>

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
