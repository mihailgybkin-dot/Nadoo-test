import { useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Alert, Box, Checkbox, Modal, Text, Textarea } from '@mantine/core'
import { DealActionButton } from './DealActionButton'
import { api } from '../auth'
import { submitPaygineAutoPost, type PaygineAutoPost } from '../lib/paygineAutoPost'
import { useAppTheme } from '../hooks/useAppTheme'
import { usePoll } from '../hooks/usePoll'

const TASK_EXECUTOR_GRACE_MS = 10 * 60 * 1000
const MAX_TRAVEL_EXTENSION_MINUTES = 180

export type TaskDeal = {
  id: string
  deal_type?: string
  status: string
  /** ISO: момент назначения исполнителя (начало 10 мин льготы до «дороги»). */
  started_at?: string
  task_listing_id?: string
  customer_id?: string
  executor_id?: string
  task_completion_photo_urls?: string[]
  task_travel_started_at?: string
  task_travel_free_until_at?: string
  /** Исполнитель нажал «приступить» у заказчика; ждём подтверждения заказчиком. */
  task_executor_reported_arrival_at?: string
  /** Заказчик подтвердил прибытие — можно отмечать «Задание выполнено». */
  task_execution_started_at?: string
  task_travel_extension_requested_at?: string
  task_travel_extension_total_minutes?: number
  task_cancel_penalty_rub?: string
  task_mismatch_cancel_comment?: string
  task_mismatch_cancel_media_urls?: string[]
  review_pending?: boolean
  review_target_user_id?: string
}

type Props = {
  deal: TaskDeal
  meId: string | null
  onRefresh: () => void
  variant?: 'card' | 'page'
  /** После завершения/отмены сделки — показать окно отзыва. */
  onDealClosed?: (payload: { dealId: string; targetUserId: string }) => void
}

function normUuid(s: string | null | undefined): string {
  return (s ?? '').trim().toLowerCase().replace(/-/g, '')
}

function sameUser(a: string | null | undefined, b: string | null | undefined): boolean {
  const x = normUuid(a)
  const y = normUuid(b)
  return x.length >= 32 && y.length >= 32 && x === y
}

/** Сделка по заданию: в ответе API иногда важен только task_listing_id. */
export function isTaskDeal(deal: TaskDeal): boolean {
  const dt = (deal.deal_type ?? '').trim().toLowerCase()
  if (dt === 'task') return true
  return !!(deal.task_listing_id && String(deal.task_listing_id).trim())
}

export function TaskDealPanel({ deal, meId, onRefresh, variant = 'card', onDealClosed }: Props) {
  const { t } = useTranslation()
  const reviewPromptedRef = useRef<string | null>(null)
  const th = useAppTheme()
  const [err, setErr] = useState('')
  const [busy, setBusy] = useState<
    | 'start'
    | 'markDone'
    | 'ack'
    | 'pay'
    | 'cancel'
    | 'custCancel'
    | 'ext'
    | 'travel'
    | 'arrival'
    | 'mismatch'
    | 'custNoshow'
    | null
  >(null)
  const [nowTick, setNowTick] = useState(() => Date.now())
  const [mismatchOpen, setMismatchOpen] = useState(false)
  const [mismatchComment, setMismatchComment] = useState('')
  const [mismatchMediaUrls, setMismatchMediaUrls] = useState<string[]>([])
  const [custNoshowOpen, setCustNoshowOpen] = useState(false)
  const [custNoshowComment, setCustNoshowComment] = useState('')
  const [okMsg, setOkMsg] = useState('')
  const [customerIdentityOpen, setCustomerIdentityOpen] = useState(false)
  const [executorIdentityOpen, setExecutorIdentityOpen] = useState(false)
  const [executorEarlyArrival, setExecutorEarlyArrival] = useState(false)
  const [customerIdentityOk, setCustomerIdentityOk] = useState(false)
  const [executorIdentityOk, setExecutorIdentityOk] = useState(false)
  const photoRef = useRef<HTMLInputElement | null>(null)
  const mismatchMediaRef = useRef<HTMLInputElement | null>(null)

  const isTask = isTaskDeal(deal)
  const travelStarted = !!(deal.task_travel_started_at && String(deal.task_travel_started_at).trim())
  const inProgress = deal.status === 'draft' || deal.status === 'active'
  const travelBootstrapPending = isTask && inProgress && !travelStarted
  const startedAtMs = (() => {
    const s = deal.started_at?.trim()
    if (!s) return NaN
    const t = Date.parse(s)
    return Number.isFinite(t) ? t : NaN
  })()
  const graceEndsAtMs = Number.isFinite(startedAtMs) ? startedAtMs + TASK_EXECUTOR_GRACE_MS : NaN
  const graceLeftMs = Number.isFinite(graceEndsAtMs) ? Math.max(0, graceEndsAtMs - nowTick) : 0
  const inGracePhase = travelBootstrapPending && Number.isFinite(graceEndsAtMs) && graceLeftMs > 0
  const awaitTravelAfterGrace = travelBootstrapPending && Number.isFinite(graceEndsAtMs) && graceLeftMs <= 0
  const preTravelNoStartedAt = travelBootstrapPending && !Number.isFinite(graceEndsAtMs)

  useEffect(() => {
    if (!inProgress) return
    const id = window.setInterval(() => setNowTick(Date.now()), 1000)
    return () => clearInterval(id)
  }, [inProgress, deal.id])

  useEffect(() => {
    if (!travelBootstrapPending) return
    const tid = window.setInterval(() => {
      void onRefresh()
    }, 4000)
    return () => clearInterval(tid)
  }, [travelBootstrapPending, deal.id, onRefresh])

  usePoll(() => {
    void onRefresh()
  }, 4000, inProgress)

  if (!isTask) return null

  const iAmExecutor = sameUser(meId, deal.executor_id)
  const iAmCustomer = sameUser(meId, deal.customer_id)


  const executorReportedArrival = !!(deal.task_executor_reported_arrival_at && String(deal.task_executor_reported_arrival_at).trim())
  const executionStarted = !!(deal.task_execution_started_at && String(deal.task_execution_started_at).trim())
  const extRequested = !!(deal.task_travel_extension_requested_at && String(deal.task_travel_extension_requested_at).trim())
  const totalExt = Number(deal.task_travel_extension_total_minutes ?? 0) || 0
  const remainingExt = Math.max(0, MAX_TRAVEL_EXTENSION_MINUTES - totalExt)
  const extensionLimitReached = remainingExt <= 0

  const travelLeftMs = (() => {
    const s = deal.task_travel_free_until_at?.trim()
    if (!s) return null
    const t = Date.parse(s)
    if (!Number.isFinite(t)) return null
    return Math.max(0, t - nowTick)
  })()

  const onRoadPhase = inProgress && travelStarted && !executorReportedArrival
  const awaitingCustomerArrivalConfirm = inProgress && executorReportedArrival && !executionStarted
  const workPhase = inProgress && executionStarted
  const canMismatchCancel =
    iAmExecutor && inProgress && (executorReportedArrival || executionStarted)

  const formatLeft = (ms: number) => {
    const sec = Math.ceil(ms / 1000)
    const h = Math.floor(sec / 3600)
    const m = Math.floor((sec % 3600) / 60)
    const s = sec % 60
    const pad = (n: number) => String(n).padStart(2, '0')
    return `${h}:${pad(m)}:${pad(s)}`
  }

  const doActivateTravel = async () => {
    setErr('')
    setBusy('travel')
    try {
      await api.post(`/v1/deals/${deal.id}/task-travel-start`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.travelActivateFail'))
    } finally {
      setBusy(null)
    }
  }

  const openExecutorIdentityModal = (earlyArrival: boolean) => {
    setExecutorEarlyArrival(earlyArrival)
    setExecutorIdentityOpen(true)
  }

  const doBeginExecution = async (earlyArrival: boolean) => {
    if (!executorIdentityOk) {
      openExecutorIdentityModal(earlyArrival)
      return
    }
    setErr('')
    setBusy('start')
    try {
      await api.post(`/v1/deals/${deal.id}/task-start`, {
        early_arrival: earlyArrival,
        identity_confirmed: true,
      })
      setExecutorIdentityOpen(false)
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.arriveFail'))
    } finally {
      setBusy(null)
    }
  }

  const doCustomerConfirmArrival = async () => {
    if (!customerIdentityOk) {
      setCustomerIdentityOpen(true)
      return
    }
    setErr('')
    setBusy('arrival')
    try {
      await api.post(`/v1/deals/${deal.id}/task-customer-confirm-arrival`, { identity_confirmed: true })
      setCustomerIdentityOpen(false)
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.confirmArriveFail'))
    } finally {
      setBusy(null)
    }
  }

  const doPayEscrow = async () => {
    setErr('')
    setBusy('pay')
    try {
      const res = await api.post<{ confirmation_url?: string; charged?: boolean; paygine_auto_post?: PaygineAutoPost }>(`/v1/deals/${deal.id}/escrow/pay`, {})
      if (res.charged) {
        await onRefresh()
        return
      }
      if (submitPaygineAutoPost(res.paygine_auto_post)) {
        return
      }
      if (res.confirmation_url) {
        window.location.href = res.confirmation_url
        return
      }
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.payNominalFail'))
    } finally {
      setBusy(null)
    }
  }

  const doRequestExtension = async () => {
    setErr('')
    setBusy('ext')
    try {
      await api.post(`/v1/deals/${deal.id}/task-travel-extension/request`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.extendTravelFail'))
    } finally {
      setBusy(null)
    }
  }

  const doGrant = async (minutes: 30 | 60 | 90) => {
    setErr('')
    setBusy('ext')
    try {
      await api.post(`/v1/deals/${deal.id}/task-travel-extension/grant`, { minutes })
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.extendOkFail'))
    } finally {
      setBusy(null)
    }
  }

  const promptReviewAfterTerminal = async () => {
    if (!onDealClosed) return
    try {
      const d = await api.get<{
        review_pending?: boolean
        review_target_user_id?: string
      }>(`/v1/deals/${deal.id}`)
      const target = d.review_target_user_id?.trim()
      if (d.review_pending && target) {
        const key = `${deal.id}:${target}`
        if (reviewPromptedRef.current !== key) {
          reviewPromptedRef.current = key
          onDealClosed({ dealId: deal.id, targetUserId: target })
        }
      }
    } catch {
      /* ignore */
    }
  }

  /** Исполнитель (и заказчик) — окно отзыва после завершения сделки при обновлении данных. */
  useEffect(() => {
    if (!onDealClosed) return
    const st = (deal.status ?? '').trim().toLowerCase()
    if (st !== 'completed' && st !== 'cancelled') return
    const target = deal.review_target_user_id?.trim()
    if (!deal.review_pending || !target) return
    const key = `${deal.id}:${target}`
    if (reviewPromptedRef.current === key) return
    reviewPromptedRef.current = key
    onDealClosed({ dealId: deal.id, targetUserId: target })
  }, [deal.id, deal.status, deal.review_pending, deal.review_target_user_id, onDealClosed])

  const doCustomerCancelTask = async () => {
    const lid = deal.task_listing_id?.trim()
    if (!lid || !iAmCustomer) return
    let msg = t('handover.cancelTaskUnpublish')
    if (travelStarted && !executionStarted) {
      msg = t('handover.cancelTaskTravel50')
    } else if (!travelStarted) {
      msg = t('handover.cancelTaskNoPenalty')
    } else {
      msg = t('handover.cancelTaskMaybe50')
    }
    if (!window.confirm(msg)) return
    setErr('')
    setBusy('custCancel')
    try {
      await api.post(`/v1/task-listings/${lid}/unpublish`, {})
      await onRefresh()
      await promptReviewAfterTerminal()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.cancelTaskFail'))
    } finally {
      setBusy(null)
    }
  }

  const canCustomerCancel =
    iAmCustomer &&
    (inProgress || deal.status === 'guaranteed') &&
    deal.status !== 'pending_confirmation' &&
    deal.status !== 'pending_payment'

  const canReportCustomerNoshow =
    iAmExecutor && awaitingCustomerArrivalConfirm

  const doReportCustomerNoshow = async () => {
    const comment = custNoshowComment.trim()
    if (!comment) {
      setErr(t('handover.custNoshowNeedComment'))
      return
    }
    if (!window.confirm(t('handover.custNoshowConfirm'))) return
    setErr('')
    setOkMsg('')
    setBusy('custNoshow')
    try {
      const res = await api.post<{
        incident_created?: boolean
        message?: string
      }>(`/v1/deals/${deal.id}/task-report-customer-noshow`, { comment })
      setCustNoshowOpen(false)
      setCustNoshowComment('')
      setOkMsg(
        res?.incident_created === false
          ? t('handover.custNoshowExists')
          : res?.message?.trim()
            ? res.message
            : t('handover.custNoshowOk'),
      )
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.custNoshowFail'))
    } finally {
      setBusy(null)
    }
  }

  const doMismatchCancel = async () => {
    const comment = mismatchComment.trim()
    if (!comment) {
      setErr(t('handover.mismatchNeedComment'))
      return
    }
    if (
      !window.confirm(t('handover.mismatchConfirm'))
    ) {
      return
    }
    setErr('')
    setBusy('mismatch')
    try {
      await api.post(`/v1/deals/${deal.id}/task-cancel-description-mismatch`, {
        comment,
        photo_urls: mismatchMediaUrls,
      })
      setMismatchOpen(false)
      setMismatchComment('')
      setMismatchMediaUrls([])
      await onRefresh()
      await promptReviewAfterTerminal()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.cancelTaskFail'))
    } finally {
      setBusy(null)
    }
  }

  const doAddMismatchMedia = async (files: File[]) => {
    if (!files.length) return
    setErr('')
    setBusy('mismatch')
    try {
      const urls: string[] = []
      for (const f of files) {
        const fd = new FormData()
        fd.append('file', f)
        const up = await api.postForm<{ url?: string }>('/v1/upload', fd)
        if (up?.url) urls.push(up.url)
      }
      if (urls.length === 0) {
        setErr(t('handover.uploadFilesFail'))
        return
      }
      setMismatchMediaUrls((prev) => [...prev, ...urls])
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.uploadFilesFail'))
    } finally {
      setBusy(null)
    }
  }

  const doCancel = async () => {
    const graceEnd = Number.isFinite(graceEndsAtMs) ? graceEndsAtMs : NaN
    const inFreeCancel =
      travelBootstrapPending && Number.isFinite(graceEnd) && Date.now() < graceEnd

    let msg = t('handover.cancelTask')
    if (inFreeCancel) {
      msg = t('handover.cancelFree10')
    } else if (travelStarted && !executionStarted) {
      msg = t('handover.cancelExecutor50')
    } else if (executionStarted) {
      msg = t('handover.cancelAfterWork50')
    } else if (travelBootstrapPending) {
      msg = t('handover.cancelAfterGrace')
    }
    if (!window.confirm(msg)) return
    setErr('')
    setBusy('cancel')
    try {
      await api.post(`/v1/deals/${deal.id}/task-cancel-by-executor`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.cancelFailShort'))
    } finally {
      setBusy(null)
    }
  }

  const doAddCompletionPhotos = async (files: File[]) => {
    if (!iAmExecutor) return
    if (!files.length) return
    setErr('')
    setBusy('markDone')
    try {
      const urls: string[] = []
      for (const f of files) {
        const fd = new FormData()
        fd.append('file', f)
        const up = await api.postForm<{ url?: string }>('/v1/upload', fd)
        if (up?.url) urls.push(up.url)
      }
      if (urls.length === 0) {
        setErr(t('handover.uploadPhotoFail'))
        return
      }
      await api.post(`/v1/deals/${deal.id}/task-completion-photos`, { photo_urls: urls })
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.savePhotoFail'))
    } finally {
      setBusy(null)
    }
  }

  const doMarkDone = async () => {
    setErr('')
    setBusy('markDone')
    try {
      await api.post(`/v1/deals/${deal.id}/mark-done`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.markDoneFail'))
    } finally {
      setBusy(null)
    }
  }

  /** Одна кнопка: принять работу и сразу оплатить (или только оплатить). */
  const doAcceptAndPay = async () => {
    setErr('')
    setBusy('pay')
    try {
      if (deal.status === 'pending_confirmation') {
        await api.post(`/v1/deals/${deal.id}/customer-acknowledge`, {})
      }
      await api.post(`/v1/deals/${deal.id}/complete`, {})
      await onRefresh()
      await promptReviewAfterTerminal()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.payFail'))
      await onRefresh()
    } finally {
      setBusy(null)
    }
  }

  const panelBg = th.isDark ? 'rgba(255,255,255,0.04)' : '#ffffff'
  const panelBorder = th.isDark ? 'rgba(255,255,255,0.08)' : '#e9ecef'

  const canShowTravelCountdown = onRoadPhase && travelLeftMs != null
  const travelTimerDone = onRoadPhase && (travelLeftMs === null || travelLeftMs <= 0)
  const canEarlyArrive = onRoadPhase && travelLeftMs != null && travelLeftMs > 0

  const stepHint =
    deal.status === 'active' || deal.status === 'draft'
      ? iAmExecutor
        ? travelBootstrapPending
            ? inGracePhase
              ? t('handover.hintExecGrace')
              : awaitTravelAfterGrace
                ? t('handover.hintExecGraceEnded')
                : preTravelNoStartedAt
                  ? t('handover.hintDealForming')
                  : t('handover.hintWaitNext')
            : onRoadPhase
              ? t('handover.hintTravelStep')
              : awaitingCustomerArrivalConfirm
                ? t('handover.hintArrivedWait')
                : workPhase
                  ? t('handover.hintWorkStep')
                  : t('handover.hintInProgress')
        : iAmCustomer
          ? travelBootstrapPending
            ? inGracePhase
              ? t('handover.hintCustGrace')
              : awaitTravelAfterGrace
                ? t('handover.hintCustGraceEnded')
                : preTravelNoStartedAt
                  ? t('handover.hintCustWaitTravel')
                  : t('handover.hintCustAssigned')
            : onRoadPhase
              ? t('handover.hintCustTravel')
              : awaitingCustomerArrivalConfirm
                ? t('handover.hintCustArrived')
                : workPhase
                  ? t('handover.hintCustWorking')
                  : t('handover.hintInProgress')
          : t('handover.hintInProgress')
      : deal.status === 'pending_confirmation'
        ? t('handover.hintPendingConfirm')
        : deal.status === 'pending_payment'
          ? t('handover.hintPendingPay')
          : deal.status === 'pending_escrow'
            ? t('handover.hintPayEscrow')
            : t('handover.hintDealStatus')

  return (
    <Box
      data-layout={variant}
      style={{
        background: panelBg,
        borderRadius: 14,
        padding: '12px 12px',
        border: `1px solid ${panelBorder}`,
      }}
      onClick={(e) => e.stopPropagation()}
    >
      <input
        ref={photoRef}
        type="file"
        accept="image/*"
        multiple
        className="hidden"
        onChange={(e) => {
          const list = e.currentTarget.files
          if (!list) return
          const files = Array.from(list)
          e.currentTarget.value = ''
          void doAddCompletionPhotos(files)
        }}
      />
      <input
        ref={mismatchMediaRef}
        type="file"
        accept="image/*,video/*"
        multiple
        className="hidden"
        onChange={(e) => {
          const list = e.currentTarget.files
          if (!list) return
          const files = Array.from(list)
          e.currentTarget.value = ''
          void doAddMismatchMedia(files)
        }}
      />
      <Modal
        opened={mismatchOpen}
        onClose={() => {
          if (busy === 'mismatch') return
          setMismatchOpen(false)
        }}
        title={t('handover.mismatchTitle')}
        centered
        size="md"
      >
        <Text size="xs" style={{ color: th.textMuted, marginBottom: 10, lineHeight: 1.45 }}>
          {t('handover.mismatchBody')}
        </Text>
        <Textarea
          label={t('handover.commentLabel')}
          required
          minRows={3}
          value={mismatchComment}
          onChange={(e) => setMismatchComment(e.currentTarget.value)}
          placeholder={t('handover.mismatchPlaceholder')}
        />
        <Box mt="sm">
          <DealActionButton tone="ghost"
            disabled={busy != null}
            onClick={() => mismatchMediaRef.current?.click()}
          >
            {t('handover.attachMedia')}
          </DealActionButton>
          {mismatchMediaUrls.length > 0 && (
            <Box mt={8} style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
              {mismatchMediaUrls.map((u, i) => (
                <a key={`${u}-${i}`} href={u} target="_blank" rel="noreferrer">
                  <img
                    src={u}
                    alt={t('handover.attachmentAlt', { n: i + 1 })}
                    style={{ width: 56, height: 56, objectFit: 'cover', borderRadius: 10 }}
                  />
                </a>
              ))}
            </Box>
          )}
        </Box>
        <DealActionButton tone="danger"
          loading={busy === 'mismatch'}
          disabled={!mismatchComment.trim()}
          onClick={() => void doMismatchCancel()}
        >
          {t('handover.cancelNoPenaltyBtn')}
        </DealActionButton>
      </Modal>
      <Modal
        opened={custNoshowOpen}
        onClose={() => {
          if (busy === 'custNoshow') return
          setCustNoshowOpen(false)
        }}
        title={t('handover.custNoshowTitle')}
        centered
        size="md"
      >
        <Text size="xs" style={{ color: th.textMuted, marginBottom: 10, lineHeight: 1.45 }}>
          {t('handover.custNoshowHint')}
        </Text>
        <Textarea
          label={t('handover.commentLabel')}
          required
          minRows={3}
          value={custNoshowComment}
          onChange={(e) => setCustNoshowComment(e.currentTarget.value)}
          placeholder={t('handover.custNoshowPlaceholder')}
        />
        <DealActionButton tone="orange"
          loading={busy === 'custNoshow'}
          disabled={!custNoshowComment.trim()}
          onClick={() => void doReportCustomerNoshow()}
        >
          {t('handover.custNoshowSend')}
        </DealActionButton>
      </Modal>
      {okMsg ? (
        <Alert color="teal" mb="sm" title={t('handover.custNoshowOk')} withCloseButton onClose={() => setOkMsg('')}>
          {okMsg}
        </Alert>
      ) : null}
      {err ? (
        <Alert color="red" mb="sm" title={t('handover.errorTitle')}>
          {err}
        </Alert>
      ) : null}

      <Text size="xs" style={{ color: th.textMuted, lineHeight: 1.45 }}>
        {stepHint}
      </Text>

      <Box mt={10} style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
        {iAmExecutor && inGracePhase && (
          <Box
            style={{
              background: th.isDark ? 'rgba(34,197,94,0.12)' : '#ebfbee',
              borderRadius: 10,
              padding: '8px 12px',
              border: `1px solid ${th.isDark ? 'rgba(34,197,94,0.28)' : '#b2f2bb'}`,
            }}
          >
            <Text size="xs" style={{ color: th.textMuted }}>
              {t('rental.freeCancelTitle')}
            </Text>
            <Text size="sm" fw={900} style={{ color: graceLeftMs > 0 ? '#2f9e44' : '#c92a2a' }}>
              {graceLeftMs > 0 ? formatLeft(graceLeftMs) : '0:00:00'}
            </Text>
            <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
              {t('handover.graceLeftExec')}
            </Text>
          </Box>
        )}

        {iAmCustomer && inGracePhase && (
          <Box
            style={{
              background: th.isDark ? 'rgba(34,197,94,0.12)' : '#ebfbee',
              borderRadius: 10,
              padding: '8px 12px',
              border: `1px solid ${th.isDark ? 'rgba(34,197,94,0.28)' : '#b2f2bb'}`,
            }}
          >
            <Text size="xs" style={{ color: th.textMuted }}>
              {t('handover.freeCancelExecTitle')}
            </Text>
            <Text size="sm" fw={900} style={{ color: graceLeftMs > 0 ? '#2f9e44' : '#c92a2a' }}>
              {graceLeftMs > 0 ? formatLeft(graceLeftMs) : '0:00:00'}
            </Text>
            <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
              {t('handover.graceHintCust')}
            </Text>
          </Box>
        )}

        {iAmExecutor && inGracePhase && (
          <>
            <DealActionButton tone="green"
              loading={busy === 'travel'}
              disabled={busy != null && busy !== 'travel'}
              onClick={(e) => {
                e.stopPropagation()
                void doActivateTravel()
              }}
              style={{ fontWeight: 800 }}
            >
              {t('handover.activateTravel')}
            </DealActionButton>
            <DealActionButton tone="danger"
              loading={busy === 'cancel'}
              onClick={(e) => {
                e.stopPropagation()
                void doCancel()
              }}
              style={{ fontWeight: 700 }}
            >
              {t('handover.cancelFreeBtn')}
            </DealActionButton>
          </>
        )}

        {iAmExecutor && (awaitTravelAfterGrace || preTravelNoStartedAt) && (
          <>
            <Text size="sm" style={{ color: th.textMuted }}>
              {awaitTravelAfterGrace ? t('handover.waitAutoTravel') : t('handover.waitTravelStart')}
            </Text>
            <DealActionButton tone="ghost"
              disabled={busy != null}
              onClick={(e) => {
                e.stopPropagation()
                void onRefresh()
              }}
              style={{ fontWeight: 700 }}
            >
              {t('handover.refreshStatus')}
            </DealActionButton>
          </>
        )}

        {iAmExecutor && awaitTravelAfterGrace && (
          <DealActionButton tone="danger"
            loading={busy === 'cancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCancel()
            }}
            style={{ fontWeight: 700 }}
          >
            {t('handover.cancelTaskBtn')}
          </DealActionButton>
        )}

        {iAmExecutor && canShowTravelCountdown && (
          <Box
            style={{
              background: th.isDark ? 'rgba(250,176,5,0.12)' : '#fff9db',
              borderRadius: 10,
              padding: '8px 12px',
              border: `1px solid ${th.isDark ? 'rgba(250,176,5,0.25)' : '#ffec99'}`,
            }}
          >
            <Text size="xs" style={{ color: th.textMuted }}>{t('handover.travelTime')}</Text>
            <Text size="sm" fw={900} style={{ color: travelLeftMs > 0 ? '#e67700' : '#c92a2a' }}>
              {travelLeftMs > 0 ? formatLeft(travelLeftMs) : '0:00:00'}
            </Text>
            <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
              {extensionLimitReached
                ? t('handover.extendExhausted', { max: MAX_TRAVEL_EXTENSION_MINUTES })
                : t('handover.extendHint')}
            </Text>
          </Box>
        )}

        {iAmExecutor && onRoadPhase && (
          <DealActionButton tone="ghost"
            disabled={busy != null || extRequested || extensionLimitReached}
            onClick={(e) => {
              e.stopPropagation()
              void doRequestExtension()
            }}
            style={{ fontWeight: 700 }}
          >
            {extensionLimitReached
              ? t('handover.extendLimit')
              : extRequested
                ? t('handover.extendSent')
                : t('handover.askExtendTravel')}
          </DealActionButton>
        )}

        {iAmExecutor && onRoadPhase && extensionLimitReached && (
          <Text size="xs" style={{ color: th.textMuted, lineHeight: 1.45 }}>
            {t('handover.travelMaxReached', { max: MAX_TRAVEL_EXTENSION_MINUTES })}
          </Text>
        )}

        {iAmExecutor && onRoadPhase && (
          <DealActionButton tone="danger"
            loading={busy === 'cancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCancel()
            }}
            style={{ fontWeight: 700 }}
          >
            {t('handover.cancelTaskBtn')}
          </DealActionButton>
        )}

        {iAmExecutor && canEarlyArrive && (
          <DealActionButton tone="green"
            loading={busy === 'start'}
            onClick={(e) => {
              e.stopPropagation()
              openExecutorIdentityModal(true)
            }}
            style={{ fontWeight: 700 }}
          >
            {t('handover.alreadyAtCustomer')}
          </DealActionButton>
        )}

        {iAmExecutor && onRoadPhase && travelTimerDone && (
          <DealActionButton tone="green"
            loading={busy === 'start'}
            onClick={(e) => {
              e.stopPropagation()
              openExecutorIdentityModal(false)
            }}
            style={{ fontWeight: 900 }}
          >
            {t('handover.startWork')}
          </DealActionButton>
        )}

        {iAmExecutor && awaitingCustomerArrivalConfirm && (
          <Text size="xs" style={{ color: th.textMuted, lineHeight: 1.45, textAlign: 'center' }}>
            {t('handover.hintArrivedWait')}
          </Text>
        )}

        {canReportCustomerNoshow && (
          <DealActionButton tone="orange"
            disabled={busy != null && busy !== 'custNoshow'}
            onClick={(e) => {
              e.stopPropagation()
              setOkMsg('')
              setCustNoshowOpen(true)
            }}
            style={{ fontWeight: 700 }}
          >
            {t('handover.custNoshowTitle')}
          </DealActionButton>
        )}

        {iAmExecutor && awaitingCustomerArrivalConfirm && (
          <DealActionButton tone="danger"
            loading={busy === 'cancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCancel()
            }}
            style={{ fontWeight: 700 }}
          >
            {t('handover.cancelTaskBtn')}
          </DealActionButton>
        )}

        {canMismatchCancel && (
          <DealActionButton tone="orange"
            disabled={busy != null && busy !== 'mismatch'}
            onClick={(e) => {
              e.stopPropagation()
              setMismatchOpen(true)
            }}
            style={{ fontWeight: 700 }}
          >
            {t('handover.mismatchTitle')}
          </DealActionButton>
        )}

        {iAmExecutor && workPhase && (
          <DealActionButton tone="green"
            loading={busy === 'markDone'}
            onClick={(e) => {
              e.stopPropagation()
              void doMarkDone()
            }}
            style={{ fontWeight: 800 }}
          >
            {t('deal.taskDone')}
          </DealActionButton>
        )}

        {iAmExecutor && workPhase && (
          <DealActionButton tone="danger"
            loading={busy === 'cancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCancel()
            }}
            style={{ fontWeight: 700 }}
          >
            {t('handover.cancelTaskBtn')}
          </DealActionButton>
        )}

        {iAmExecutor &&
          (workPhase || deal.status === 'pending_confirmation' || deal.status === 'pending_payment') && (
          <DealActionButton tone="ghost"
            disabled={busy != null}
            onClick={(e) => {
              e.stopPropagation()
              photoRef.current?.click()
            }}
            style={{ fontWeight: 700 }}
          >
            {t('handover.attachDonePhotos')}
          </DealActionButton>
        )}

        {(deal.task_completion_photo_urls ?? []).length > 0 && (
          <Box mt={2} style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            {(deal.task_completion_photo_urls ?? []).slice(0, 6).map((u, i) => (
              <a key={`${u}-${i}`} href={u} target="_blank" rel="noreferrer">
                <img
                  src={u}
                  alt={t('handover.donePhotoAlt', { n: i + 1 })}
                  style={{ width: 56, height: 56, objectFit: 'cover', borderRadius: 10, border: '1px solid rgba(255,255,255,0.15)' }}
                />
              </a>
            ))}
          </Box>
        )}

        {iAmExecutor && (deal.status === 'pending_confirmation' || deal.status === 'pending_payment') && (
          <Text size="xs" style={{ color: th.textMuted, lineHeight: 1.45, textAlign: 'center' }}>
            {t('deal.waitCustomerTitle')}
          </Text>
        )}

        {iAmCustomer && onRoadPhase && canShowTravelCountdown && (
          <Box
            style={{
              background: th.isDark ? 'rgba(250,176,5,0.12)' : '#fff9db',
              borderRadius: 10,
              padding: '8px 12px',
              border: `1px solid ${th.isDark ? 'rgba(250,176,5,0.25)' : '#ffec99'}`,
            }}
          >
            <Text size="xs" style={{ color: th.textMuted }}>{t('handover.travelTime')}</Text>
            <Text size="sm" fw={900} style={{ color: travelLeftMs != null && travelLeftMs > 0 ? '#e67700' : '#c92a2a' }}>
              {travelLeftMs != null && travelLeftMs > 0 ? formatLeft(travelLeftMs) : '0:00:00'}
            </Text>
            <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
              {t('handover.extendHintCust')}
            </Text>
          </Box>
        )}

        {iAmCustomer && (deal.status === 'draft' || deal.status === 'active') && extRequested && onRoadPhase && (
          <Box style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            <Alert color="yellow" variant="light" title={t('handover.executorRequest')}>
              {t('handover.extendRequestBody', { max: MAX_TRAVEL_EXTENSION_MINUTES })}
            </Alert>
            <Box style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            <DealActionButton tone="warn" disabled={busy != null || remainingExt < 30} onClick={(e) => { e.stopPropagation(); void doGrant(30) }}>
              {t('handover.plus30min')}
            </DealActionButton>
            <DealActionButton tone="warn" disabled={busy != null || remainingExt < 60} onClick={(e) => { e.stopPropagation(); void doGrant(60) }}>
              {t('handover.plus60min')}
            </DealActionButton>
            <DealActionButton tone="warn" disabled={busy != null || remainingExt < 90} onClick={(e) => { e.stopPropagation(); void doGrant(90) }}>
              {t('handover.plus90min')}
            </DealActionButton>
            <Text size="xs" style={{ color: th.textMuted, width: '100%', marginTop: 2 }}>
              {t('handover.extendRemaining', { remaining: remainingExt, max: MAX_TRAVEL_EXTENSION_MINUTES })}
            </Text>
            </Box>
          </Box>
        )}

        {iAmCustomer && awaitingCustomerArrivalConfirm && (
          <DealActionButton tone="green"
            loading={busy === 'arrival'}
            disabled={busy != null && busy !== 'arrival'}
            onClick={(e) => {
              e.stopPropagation()
              void doCustomerConfirmArrival()
            }}
            style={{ fontWeight: 800 }}
          >
            {t('handover.confirmArrival')}
          </DealActionButton>
        )}

        {iAmCustomer && (deal.status === 'pending_confirmation' || deal.status === 'pending_payment') && (
          <DealActionButton tone="green"
            loading={busy === 'pay' || busy === 'ack'}
            onClick={(e) => {
              e.stopPropagation()
              void doAcceptAndPay()
            }}
            style={{ fontWeight: 900 }}
          >
            {deal.status === 'pending_confirmation' ? 'Принять и оплатить' : t('deal.payTask')}
          </DealActionButton>
        )}

        {iAmCustomer && deal.status === 'pending_escrow' && (
          <DealActionButton tone="green"
            loading={busy === 'pay'}
            onClick={(e) => {
              e.stopPropagation()
              void doPayEscrow()
            }}
            style={{ fontWeight: 900 }}
          >
            {t('deal.payYooKassa')}
          </DealActionButton>
        )}

        {canCustomerCancel && (
          <DealActionButton tone="danger"
            loading={busy === 'custCancel'}
            disabled={busy != null && busy !== 'custCancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCustomerCancelTask()
            }}
            style={{ fontWeight: 700 }}
          >
            {travelStarted || onRoadPhase
              ? t('handover.cancelWithPenalty')
              : t('handover.cancelTaskBtn')}
          </DealActionButton>
        )}

        {iAmCustomer && (deal.status === 'draft' || deal.status === 'active') && (
          <Text size="xs" style={{ color: th.textMuted, lineHeight: 1.45, textAlign: 'center' }}>
            {workPhase
              ? t('handover.hintCustWorkingLong')
              : awaitingCustomerArrivalConfirm
                ? t('handover.hintCustConfirmArrive')
                : onRoadPhase
                  ? t('handover.hintCustTravelLong')
                  : travelBootstrapPending
                    ? inGracePhase
                      ? t('handover.hintCustGraceLong')
                      : awaitTravelAfterGrace
                        ? t('handover.hintCustGraceEndedLong')
                        : t('handover.hintCustAssignedTravel')
                    : t('handover.hintWaitExecutor')}
          </Text>
        )}
      </Box>

      <Modal opened={customerIdentityOpen} onClose={() => setCustomerIdentityOpen(false)} title={t('handover.identityCustomerTitle')} centered>
        <Checkbox
          checked={customerIdentityOk}
          onChange={(e) => setCustomerIdentityOk(e.currentTarget.checked)}
          label={t('handover.identityCustomerAck')}
          mb="md"
        />
        <DealActionButton tone="green"
          disabled={!customerIdentityOk}
          loading={busy === 'arrival'}
          onClick={() => void doCustomerConfirmArrival()}
        >
          {t('handover.confirmArrival')}
        </DealActionButton>
      </Modal>

      <Modal opened={executorIdentityOpen} onClose={() => setExecutorIdentityOpen(false)} title={t('handover.identityExecutorTitle')} centered>
        <Checkbox
          checked={executorIdentityOk}
          onChange={(e) => setExecutorIdentityOk(e.currentTarget.checked)}
          label={t('handover.identityExecutorAck')}
          mb="md"
        />
        <DealActionButton tone="green"
          disabled={!executorIdentityOk}
          loading={busy === 'start'}
          onClick={() => void doBeginExecution(executorEarlyArrival)}
        >
          {executorEarlyArrival ? t('handover.confirmAtCustomer') : t('handover.startWork')}
        </DealActionButton>
      </Modal>
    </Box>
  )
}
