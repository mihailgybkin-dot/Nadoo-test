import { useCallback, useEffect, useState } from 'react'
import { adminApi, adminAuthHeaders } from '../../lib/adminApi'
import { GradientButton } from '../../ui/GradientButton'
import { Spinner } from '../../ui/Spinner'
import { Modal } from '../../ui/Modal'

type QueueItem = {
  id: string
  user_id: string
  display_name?: string
  phone?: string
  created_at?: string
  status?: string
}

export default function AdminVerification() {
  const [queue, setQueue] = useState<QueueItem[]>([])
  const [loading, setLoading] = useState(true)
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [detail, setDetail] = useState<Record<string, unknown> | null>(null)
  const [rejectOpen, setRejectOpen] = useState(false)
  const [rejectReason, setRejectReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [previewIndex, setPreviewIndex] = useState(0)

  const loadQueue = useCallback(() => {
    setLoading(true)
    adminApi
      .getVerificationQueue('pending')
      .then((rows) => setQueue(rows as unknown as QueueItem[]))
      .catch((e: Error) => setMessage(e.message))
      .finally(() => setLoading(false))
  }, [])

  useEffect(() => {
    loadQueue()
  }, [loadQueue])

  useEffect(() => {
    setPreviewIndex(0)
  }, [selectedId])

  const openDetail = (id: string) => {
    setSelectedId(id)
    setDetail(null)
    adminApi
      .getVerificationDetail(id)
      .then(setDetail)
      .catch((e: Error) => setMessage(e.message))
  }

  const approve = async () => {
    if (!selectedId) return
    setBusy(true)
    try {
      await adminApi.approveVerification(selectedId)
      setSelectedId(null)
      setDetail(null)
      loadQueue()
      setMessage('Документ одобрен')
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'Ошибка')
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
      setMessage('Документ отклонён')
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setBusy(false)
    }
  }

  const filesMeta = Array.isArray(detail?.files)
    ? (detail.files as Array<{ index?: number; name?: string }>)
    : []
  const fileCount = Number(detail?.file_count ?? filesMeta.length ?? 1) || 1
  const fileUrl = selectedId ? adminApi.verificationFileUrl(selectedId, previewIndex) : ''

  return (
    <div className="space-y-md">
      {message && (
        <p className="text-sm text-on-surface-variant rounded-lg bg-surface-container-high px-3 py-2">{message}</p>
      )}
      {loading ? (
        <div className="flex justify-center py-8">
          <Spinner />
        </div>
      ) : queue.length === 0 ? (
        <p className="text-on-surface-variant text-sm">Очередь пуста</p>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {queue.map((row) => (
            <button
              key={row.id}
              type="button"
              onClick={() => openDetail(row.id)}
              className="w-full text-left px-4 py-3 hover:bg-surface-container-high transition-colors"
            >
              <p className="font-semibold text-on-surface">{row.display_name || row.user_id}</p>
              <p className="text-xs text-on-surface-variant">{row.phone}</p>
              <p className="text-xs text-on-surface-variant">{row.created_at}</p>
            </button>
          ))}
        </div>
      )}

      {selectedId && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <h2 className="headline text-lg font-bold">Заявка</h2>
          {!detail ? (
            <Spinner />
          ) : (
            <>
              <p className="text-sm">
                <span className="text-on-surface-variant">Имя: </span>
                {String(detail.display_name ?? '')}
              </p>
              <p className="text-sm">
                <span className="text-on-surface-variant">Телефон: </span>
                {String(detail.phone ?? '')}
              </p>
              <p className="text-sm">
                <span className="text-on-surface-variant">Email подтверждён: </span>
                {detail.email_verified ? 'да' : 'нет'}
              </p>
              <p className="text-sm">
                <span className="text-on-surface-variant">ИНН и реквизиты выплат: </span>
                {detail.beneficiary_ok ? (
                  <span className="text-green-400 font-semibold">указаны</span>
                ) : (
                  <span className="text-amber-300 font-semibold">нет — уровень 2 нельзя подтвердить</span>
                )}
              </p>
              {!detail.beneficiary_ok && (
                <p className="text-xs text-amber-200/90 rounded-lg bg-amber-500/10 border border-amber-500/30 p-2">
                  Пользователь должен заполнить ИНН и реквизиты (карта / СБП / счёт) в верификации. Без этого одобрение документа недоступно.
                </p>
              )}
              <p className="text-sm">
                <span className="text-on-surface-variant">Согласие ПДн: </span>
                {detail.pd_consent ? 'да' : 'нет'}
              </p>
              {fileCount > 1 && (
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
                      {filesMeta[i]?.name ? `Файл ${i + 1}` : `Файл ${i + 1}`}
                    </button>
                  ))}
                </div>
              )}
              <div className="rounded-lg border border-outline-variant/30 overflow-hidden bg-black/20 min-h-[200px]">
                <AdminDocPreview url={fileUrl} />
              </div>
              <div className="flex flex-wrap gap-2">
                <GradientButton type="button" disabled={busy || !detail.beneficiary_ok} onClick={() => void approve()}>
                  Одобрить
                </GradientButton>
                <button
                  type="button"
                  className="px-4 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm font-semibold"
                  onClick={() => setRejectOpen(true)}
                >
                  Отклонить
                </button>
              </div>
            </>
          )}
        </div>
      )}

      <Modal open={rejectOpen} onClose={() => setRejectOpen(false)} title="Причина отклонения">
        <textarea
          className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm text-on-surface min-h-[100px]"
          value={rejectReason}
          onChange={(e) => setRejectReason(e.target.value)}
          placeholder="Укажите причину"
        />
        <div className="mt-3 flex justify-end gap-2">
          <GradientButton type="button" disabled={busy || !rejectReason.trim()} onClick={() => void reject()}>
            Отклонить
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}

function AdminDocPreview({ url }: { url: string }) {
  const [blobUrl, setBlobUrl] = useState<string | null>(null)
  const [isPdf, setIsPdf] = useState(false)

  useEffect(() => {
    let revoked: string | null = null
    void (async () => {
      try {
        const res = await fetch(url, { headers: adminAuthHeaders() })
        if (!res.ok) return
        const ct = res.headers.get('content-type') ?? ''
        setIsPdf(ct.includes('pdf'))
        const blob = await res.blob()
        revoked = URL.createObjectURL(blob)
        setBlobUrl(revoked)
      } catch {
        setBlobUrl(null)
      }
    })()
    return () => {
      if (revoked) URL.revokeObjectURL(revoked)
    }
  }, [url])

  if (!blobUrl) {
    return <p className="p-4 text-sm text-on-surface-variant">Загрузка документа…</p>
  }
  if (isPdf) {
    return <iframe title="Документ" src={blobUrl} className="w-full h-[320px]" />
  }
  return <img src={blobUrl} alt="Документ" className="max-w-full mx-auto" />
}
