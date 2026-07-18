import { useEffect, useRef, useState } from 'react'
import { Alert, Box, Button, Checkbox, Modal, Text, Textarea } from '@mantine/core'
import { api } from '../auth'
import { useAppTheme } from '../hooks/useAppTheme'
import { usePoll } from '../hooks/usePoll'

const IDENTITY_CONFIRM_TEXT =
  'Подтверждаю, что приступает к выполнению зарегистрированный исполнитель (владелец аккаунта NADOO), достигший 18 лет. Иное лицо, в том числе несовершеннолетний, без моего явного согласия в переписке на платформе не допускается.'

const EXECUTOR_IDENTITY_TEXT =
  'Я лично выполняю задание, являюсь владельцем аккаунта, мне исполнилось 18 лет. Не передаю выполнение третьим лицам.'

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
    | null
  >(null)
  const [nowTick, setNowTick] = useState(() => Date.now())
  const [mismatchOpen, setMismatchOpen] = useState(false)
  const [mismatchComment, setMismatchComment] = useState('')
  const [mismatchMediaUrls, setMismatchMediaUrls] = useState<string[]>([])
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

  const isCard = variant === 'card'
  const wrapBtnLabels = variant === 'card' || variant === 'page'
  const btnSize = isCard ? 'sm' : 'sm'
  const cardBtnStyles = wrapBtnLabels
    ? {
        root: { height: 'auto' as const, minHeight: 36 },
        label: {
          whiteSpace: 'normal' as const,
          textAlign: 'center' as const,
          lineHeight: 1.25,
          fontSize: 12,
          fontWeight: 700,
        },
      }
    : undefined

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
      setErr(e instanceof Error ? e.message : 'Не удалось активировать время на дорогу')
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
      setErr(e instanceof Error ? e.message : 'Не удалось сообщить о прибытии')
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
      setErr(e instanceof Error ? e.message : 'Не удалось подтвердить прибытие')
    } finally {
      setBusy(null)
    }
  }

  const doPayEscrow = async () => {
    setErr('')
    setBusy('pay')
    try {
      const res = await api.post<{ confirmation_url?: string }>(`/v1/deals/${deal.id}/escrow/pay`, {})
      if (res.confirmation_url) {
        window.location.href = res.confirmation_url
        return
      }
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось оплатить через номинальный счёт')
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
      setErr(e instanceof Error ? e.message : 'Не удалось запросить продление')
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
      setErr(e instanceof Error ? e.message : 'Не удалось продлить')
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
    let msg = 'Отменить задание и снять с публикации?'
    if (travelStarted && !executionStarted) {
      msg =
        'Отменить задание? Исполнитель уже в пути — с эскроу удержится до 50% вознаграждения в пользу исполнителя, остаток вернётся вам.'
    } else if (!travelStarted) {
      msg =
        'Отменить задание? Пока исполнитель не начал поездку, штраф не удерживается, заморозка вернётся на баланс.'
    } else {
      msg =
        'Отменить задание? Возможен штраф исполнителю до 50% вознаграждения, остаток эскроу вернётся вам.'
    }
    if (!window.confirm(msg)) return
    setErr('')
    setBusy('custCancel')
    try {
      await api.post(`/v1/task-listings/${lid}/unpublish`, {})
      await onRefresh()
      await promptReviewAfterTerminal()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось отменить задание')
    } finally {
      setBusy(null)
    }
  }

  const canCustomerCancel = iAmCustomer && inProgress && deal.status !== 'pending_confirmation' && deal.status !== 'pending_payment'

  const doMismatchCancel = async () => {
    const comment = mismatchComment.trim()
    if (!comment) {
      setErr('Добавьте комментарий: что не соответствует описанию задания.')
      return
    }
    if (
      !window.confirm(
        'Отменить задание по несоответствию описанию? Штраф не удерживается. Сделка закроется после отправки комментария.',
      )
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
      setErr(e instanceof Error ? e.message : 'Не удалось отменить задание')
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
        setErr('Не удалось загрузить файлы')
        return
      }
      setMismatchMediaUrls((prev) => [...prev, ...urls])
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось загрузить файлы')
    } finally {
      setBusy(null)
    }
  }

  const doCancel = async () => {
    const graceEnd = Number.isFinite(graceEndsAtMs) ? graceEndsAtMs : NaN
    const inFreeCancel =
      travelBootstrapPending && Number.isFinite(graceEnd) && Date.now() < graceEnd

    let msg = 'Отменить задание?'
    if (inFreeCancel) {
      msg =
        'Отменить задание? Сейчас действует бесплатная отмена (10 минут после назначения): штраф с вас не удерживается.'
    } else if (travelStarted && !executionStarted) {
      msg =
        'Отменить задание? Удержится до 50% вознаграждения за задание в пользу заказчика (отмена по вашей вине).'
    } else if (executionStarted) {
      msg =
        'Отменить задание после начала выполнения? Удержится до 50% вознаграждения в пользу заказчика.'
    } else if (travelBootstrapPending) {
      msg =
        'Отменить задание? Льготные 10 минут истекли, таймер «дорога» ещё не открыт или уже не действует: может удержаться до 50% вознаграждения в пользу заказчика.'
    }
    if (!window.confirm(msg)) return
    setErr('')
    setBusy('cancel')
    try {
      await api.post(`/v1/deals/${deal.id}/task-cancel-by-executor`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось отменить')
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
        setErr('Не удалось загрузить фото')
        return
      }
      await api.post(`/v1/deals/${deal.id}/task-completion-photos`, { photo_urls: urls })
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось сохранить фото')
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
      setErr(e instanceof Error ? e.message : 'Не удалось отправить отметку')
    } finally {
      setBusy(null)
    }
  }

  const doCustomerAck = async () => {
    setErr('')
    setBusy('ack')
    try {
      await api.post(`/v1/deals/${deal.id}/customer-acknowledge`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось подтвердить выполнение')
    } finally {
      setBusy(null)
    }
  }

  const doPay = async () => {
    setErr('')
    setBusy('pay')
    try {
      await api.post(`/v1/deals/${deal.id}/complete`, {})
      await onRefresh()
      await promptReviewAfterTerminal()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось оплатить')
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
              ? 'Первые 10 минут после назначения — бесплатная отмена без штрафа. Затем автоматически откроется этап «время на дорогу»; после этого отмена по вашей вине — до 50% вознаграждения заказчику. Можно открыть «дорогу» раньше кнопкой ниже.'
            : awaitTravelAfterGrace
              ? 'Льготные 10 минут закончились: таймер «время на дорогу» открывается на сервере автоматически. После старта дороги отмена — до 50% вознаграждения заказчику.'
              : preTravelNoStartedAt
                ? 'Сделка оформляется… Если этап «дорога» не появился в течение минуты, откройте карточку задания или список сделок.'
                : 'Ожидайте следующего этапа сделки.'
          : onRoadPhase
            ? 'Шаг 1: едете к заказчику. Время на дорогу уже идёт. По прибытии нажмите «Приступить к выполнению» (можно раньше таймера — «Я уже у заказчика»). Заказчик должен подтвердить прибытие — только после этого откроется «Задание выполнено».'
            : awaitingCustomerArrivalConfirm
              ? 'Исполнитель: вы сообщили о прибытии. Ждите, пока заказчик нажмёт «Подтвердить прибытие» — затем можно будет отметить выполнение.'
              : workPhase
                ? 'Шаг 2: выполните задание у заказчика и отметьте завершение. Отмена после начала работы — до 50% вознаграждения заказчику.'
                : 'Сделка в работе.'
        : iAmCustomer
          ? travelBootstrapPending
            ? inGracePhase
              ? 'Исполнитель назначен: у него 10 минут на бесплатную отмену; затем начнётся «время на дорогу». Таймер ниже.'
              : awaitTravelAfterGrace
                ? 'Исполнитель назначен: льгота истекла, скоро откроется «время на дорогу».'
                : preTravelNoStartedAt
                  ? 'Исполнитель назначен. Дождитесь появления этапа «время на дорогу» у исполнителя.'
                  : 'Исполнитель назначен.'
            : onRoadPhase
              ? 'Исполнитель в пути к вам. Таймер «время на дорогу» виден исполнителю; при необходимости продлите окно.'
              : awaitingCustomerArrivalConfirm
                ? 'Исполнитель сообщил, что прибыл к вам. Подтвердите прибытие — после этого он сможет отметить «Задание выполнено».'
                : workPhase
                  ? 'Исполнитель выполняет задание у вас.'
                  : 'Сделка в работе.'
          : 'Сделка в работе.'
      : deal.status === 'pending_confirmation'
        ? 'Шаг 2: заказчик подтверждает приёмку.'
        : deal.status === 'pending_payment'
          ? 'Шаг 3: заказчик подтверждает выплату исполнителю, сделка завершится.'
          : deal.status === 'pending_escrow'
            ? 'Оплатите сделку через номинальный счёт — после зачисления эскроу исполнитель сможет приступить.'
            : 'Статус сделки.'

  return (
    <Box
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
        title="Отмена по несоответствию описанию"
        centered
        size="md"
      >
        <Text size="xs" style={{ color: th.textMuted, marginBottom: 10, lineHeight: 1.45 }}>
          Опишите, чем задание на месте не совпадает с объявлением. Можно приложить фото или видео. Без комментария
          отмена не выполняется; штраф с исполнителя не удерживается.
        </Text>
        <Textarea
          label="Комментарий"
          required
          minRows={3}
          value={mismatchComment}
          onChange={(e) => setMismatchComment(e.currentTarget.value)}
          placeholder="Например: указан другой объём работ, нет доступа к помещению…"
        />
        <Box mt="sm">
          <Button
            variant="light"
            size="sm"
            disabled={busy != null}
            onClick={() => mismatchMediaRef.current?.click()}
          >
            Прикрепить фото или видео
          </Button>
          {mismatchMediaUrls.length > 0 && (
            <Box mt={8} style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
              {mismatchMediaUrls.map((u, i) => (
                <a key={`${u}-${i}`} href={u} target="_blank" rel="noreferrer">
                  <img
                    src={u}
                    alt={`вложение ${i + 1}`}
                    style={{ width: 56, height: 56, objectFit: 'cover', borderRadius: 10 }}
                  />
                </a>
              ))}
            </Box>
          )}
        </Box>
        <Button
          mt="md"
          fullWidth
          color="red"
          loading={busy === 'mismatch'}
          disabled={!mismatchComment.trim()}
          onClick={() => void doMismatchCancel()}
        >
          Отменить задание без штрафа
        </Button>
      </Modal>
      {err ? (
        <Alert color="red" mb="sm" title="Ошибка">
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
              Бесплатная отмена
            </Text>
            <Text size="sm" fw={900} style={{ color: graceLeftMs > 0 ? '#2f9e44' : '#c92a2a' }}>
              {graceLeftMs > 0 ? formatLeft(graceLeftMs) : '0:00:00'}
            </Text>
            <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
              Осталось из 10 минут после назначения. Дальше включится «время на дорогу»; отмена после этого — до 50%
              вознаграждения заказчику.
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
              Бесплатная отмена у исполнителя
            </Text>
            <Text size="sm" fw={900} style={{ color: graceLeftMs > 0 ? '#2f9e44' : '#c92a2a' }}>
              {graceLeftMs > 0 ? formatLeft(graceLeftMs) : '0:00:00'}
            </Text>
            <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
              Первые 10 минут исполнитель может отказаться без штрафа; затем начнётся «время на дорогу».
            </Text>
          </Box>
        )}

        {iAmExecutor && inGracePhase && (
          <>
            <Button styles={cardBtnStyles}
              variant="filled"
              color="teal"
              size={btnSize}
              radius="md"
              loading={busy === 'travel'}
              disabled={busy != null && busy !== 'travel'}
              onClick={(e) => {
                e.stopPropagation()
                void doActivateTravel()
              }}
              style={{ fontWeight: 800 }}
            >
              Активировать время на дорогу
            </Button>
            <Button styles={cardBtnStyles}
              variant="outline"
              color="red"
              size={btnSize}
              radius="md"
              loading={busy === 'cancel'}
              onClick={(e) => {
                e.stopPropagation()
                void doCancel()
              }}
              style={{ fontWeight: 700 }}
            >
              Отменить без штрафа
            </Button>
          </>
        )}

        {iAmExecutor && (awaitTravelAfterGrace || preTravelNoStartedAt) && (
          <>
            <Text size="sm" style={{ color: th.textMuted }}>
              {awaitTravelAfterGrace
                ? 'Ожидайте автоматический старт «времени на дорогу» (до минуты после окончания льготы) или обновите статус.'
                : 'Ожидайте старт окна «время на дорогу». Если прошло больше минуты — обновите статус.'}
            </Text>
            <Button styles={cardBtnStyles}
              variant="light"
              size={btnSize}
              radius="md"
              disabled={busy != null}
              onClick={(e) => {
                e.stopPropagation()
                void onRefresh()
              }}
              style={{ fontWeight: 700 }}
            >
              Обновить статус
            </Button>
          </>
        )}

        {iAmExecutor && awaitTravelAfterGrace && (
          <Button styles={cardBtnStyles}
            variant="outline"
            color="red"
            size={btnSize}
            radius="md"
            loading={busy === 'cancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCancel()
            }}
            style={{ fontWeight: 700 }}
          >
            Отменить задание
          </Button>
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
            <Text size="xs" style={{ color: th.textMuted }}>Время на дорогу</Text>
            <Text size="sm" fw={900} style={{ color: travelLeftMs > 0 ? '#e67700' : '#c92a2a' }}>
              {travelLeftMs > 0 ? formatLeft(travelLeftMs) : '0:00:00'}
            </Text>
            <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
              {extensionLimitReached
                ? `Продление исчерпано (максимум ${MAX_TRAVEL_EXTENSION_MINUTES} мин суммарно).`
                : 'Можно попросить продлить у заказчика (до 180 минут суммарно).'}
            </Text>
          </Box>
        )}

        {iAmExecutor && onRoadPhase && (
          <Button styles={cardBtnStyles}
            variant="light"
            color="blue"
            size={btnSize}
            radius="md"
            disabled={busy != null || extRequested || extensionLimitReached}
            onClick={(e) => {
              e.stopPropagation()
              void doRequestExtension()
            }}
            style={{ fontWeight: 700 }}
          >
            {extensionLimitReached
              ? 'Лимит продления (180 мин)'
              : extRequested
                ? 'Запрос на продление отправлен'
                : 'Попросить увеличить время на дорогу'}
          </Button>
        )}

        {iAmExecutor && onRoadPhase && extensionLimitReached && (
          <Text size="xs" style={{ color: th.textMuted, lineHeight: 1.45 }}>
            Максимально можно увеличить время на дорогу до {MAX_TRAVEL_EXTENSION_MINUTES} минут — лимит исчерпан.
          </Text>
        )}

        {iAmExecutor && onRoadPhase && (
          <Button styles={cardBtnStyles}
            variant="outline"
            color="red"
            size={btnSize}
            radius="md"
            loading={busy === 'cancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCancel()
            }}
            style={{ fontWeight: 700 }}
          >
            Отменить задание
          </Button>
        )}

        {iAmExecutor && canEarlyArrive && (
          <Button styles={cardBtnStyles}
            variant="light"
            color="teal"
            size={btnSize}
            radius="md"
            loading={busy === 'start'}
            onClick={(e) => {
              e.stopPropagation()
              openExecutorIdentityModal(true)
            }}
            style={{ fontWeight: 700 }}
          >
            Я уже у заказчика
          </Button>
        )}

        {iAmExecutor && onRoadPhase && travelTimerDone && (
          <Button styles={cardBtnStyles}
            color="green"
            size={btnSize}
            radius="md"
            loading={busy === 'start'}
            onClick={(e) => {
              e.stopPropagation()
              openExecutorIdentityModal(false)
            }}
            style={{ fontWeight: 900 }}
          >
            Приступить к выполнению
          </Button>
        )}

        {iAmExecutor && awaitingCustomerArrivalConfirm && (
          <Text size="xs" style={{ color: th.textMuted, lineHeight: 1.45, textAlign: 'center' }}>
            Ожидайте подтверждения прибытия заказчиком.
          </Text>
        )}

        {iAmExecutor && awaitingCustomerArrivalConfirm && (
          <Button styles={cardBtnStyles}
            variant="outline"
            color="red"
            size={btnSize}
            radius="md"
            loading={busy === 'cancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCancel()
            }}
            style={{ fontWeight: 700 }}
          >
            Отменить задание
          </Button>
        )}

        {canMismatchCancel && (
          <Button
            styles={cardBtnStyles}
            variant="outline"
            color="orange"
            size={btnSize}
            radius="md"
            disabled={busy != null && busy !== 'mismatch'}
            onClick={(e) => {
              e.stopPropagation()
              setMismatchOpen(true)
            }}
            style={{ fontWeight: 700 }}
          >
            Отмена задания по несоответствию описанию
          </Button>
        )}

        {iAmExecutor && workPhase && (
          <Button styles={cardBtnStyles}
            color="green"
            size={btnSize}
            radius="md"
            loading={busy === 'markDone'}
            onClick={(e) => {
              e.stopPropagation()
              void doMarkDone()
            }}
            style={{ fontWeight: 800 }}
          >
            Задание выполнено
          </Button>
        )}

        {iAmExecutor && workPhase && (
          <Button styles={cardBtnStyles}
            variant="outline"
            color="red"
            size={btnSize}
            radius="md"
            loading={busy === 'cancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCancel()
            }}
            style={{ fontWeight: 700 }}
          >
            Отменить задание
          </Button>
        )}

        {iAmExecutor &&
          (workPhase || deal.status === 'pending_confirmation' || deal.status === 'pending_payment') && (
          <Button styles={cardBtnStyles}
            variant="light"
            color="blue"
            size={btnSize}
            radius="md"
            disabled={busy != null}
            onClick={(e) => {
              e.stopPropagation()
              photoRef.current?.click()
            }}
            style={{ fontWeight: 700 }}
          >
            Прикрепить фото выполнения
          </Button>
        )}

        {(deal.task_completion_photo_urls ?? []).length > 0 && (
          <Box mt={2} style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            {(deal.task_completion_photo_urls ?? []).slice(0, 6).map((u, i) => (
              <a key={`${u}-${i}`} href={u} target="_blank" rel="noreferrer">
                <img
                  src={u}
                  alt={`фото выполнения ${i + 1}`}
                  style={{ width: 56, height: 56, objectFit: 'cover', borderRadius: 10, border: '1px solid rgba(255,255,255,0.15)' }}
                />
              </a>
            ))}
          </Box>
        )}

        {iAmExecutor && (deal.status === 'pending_confirmation' || deal.status === 'pending_payment') && (
          <Text size="xs" style={{ color: th.textMuted, lineHeight: 1.45, textAlign: 'center' }}>
            Ожидайте действий заказчика.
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
            <Text size="xs" style={{ color: th.textMuted }}>Время на дорогу</Text>
            <Text size="sm" fw={900} style={{ color: travelLeftMs != null && travelLeftMs > 0 ? '#e67700' : '#c92a2a' }}>
              {travelLeftMs != null && travelLeftMs > 0 ? formatLeft(travelLeftMs) : '0:00:00'}
            </Text>
            <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
              При необходимости продлите окно кнопками выше.
            </Text>
          </Box>
        )}

        {iAmCustomer && (deal.status === 'draft' || deal.status === 'active') && extRequested && onRoadPhase && (
          <Box style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            <Alert color="yellow" variant="light" title="Запрос от исполнителя">
              Исполнитель просит увеличить время на дорогу. Выберите, на сколько минут продлить окно (суммарно не больше {MAX_TRAVEL_EXTENSION_MINUTES} мин).
            </Alert>
            <Box style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            <Button styles={cardBtnStyles} size="xs" variant="light" disabled={busy != null || remainingExt < 30} onClick={(e) => { e.stopPropagation(); void doGrant(30) }}>
              +30 мин
            </Button>
            <Button styles={cardBtnStyles} size="xs" variant="light" disabled={busy != null || remainingExt < 60} onClick={(e) => { e.stopPropagation(); void doGrant(60) }}>
              +60 мин
            </Button>
            <Button styles={cardBtnStyles} size="xs" variant="light" disabled={busy != null || remainingExt < 90} onClick={(e) => { e.stopPropagation(); void doGrant(90) }}>
              +90 мин
            </Button>
            <Text size="xs" style={{ color: th.textMuted, width: '100%', marginTop: 2 }}>
              Лимит продлений: осталось {remainingExt} мин из {MAX_TRAVEL_EXTENSION_MINUTES}
            </Text>
            </Box>
          </Box>
        )}

        {iAmCustomer && awaitingCustomerArrivalConfirm && (
          <Button styles={cardBtnStyles}
            color="green"
            size={btnSize}
            radius="md"
            loading={busy === 'arrival'}
            disabled={busy != null && busy !== 'arrival'}
            onClick={(e) => {
              e.stopPropagation()
              void doCustomerConfirmArrival()
            }}
            style={{ fontWeight: 800 }}
          >
            Подтвердить прибытие
          </Button>
        )}

        {iAmCustomer && deal.status === 'pending_confirmation' && (
          <Button styles={cardBtnStyles}
            color="green"
            size={btnSize}
            radius="md"
            loading={busy === 'ack'}
            onClick={(e) => {
              e.stopPropagation()
              void doCustomerAck()
            }}
            style={{ fontWeight: 800 }}
          >
            Задание выполнено (принять)
          </Button>
        )}

        {iAmCustomer && deal.status === 'pending_escrow' && (
          <Button styles={cardBtnStyles}
            color="green"
            size={btnSize}
            radius="md"
            loading={busy === 'pay'}
            onClick={(e) => {
              e.stopPropagation()
              void doPayEscrow()
            }}
            style={{ fontWeight: 900 }}
          >
            Оплатить через ЮKassa
          </Button>
        )}

        {iAmCustomer && deal.status === 'pending_payment' && (
          <Button styles={cardBtnStyles}
            color="green"
            size={btnSize}
            radius="md"
            loading={busy === 'pay'}
            onClick={(e) => {
              e.stopPropagation()
              void doPay()
            }}
            style={{ fontWeight: 900 }}
          >
            Оплатить задание
          </Button>
        )}

        {canCustomerCancel && (
          <Button
            styles={cardBtnStyles}
            variant="outline"
            color="red"
            size={btnSize}
            radius="md"
            loading={busy === 'custCancel'}
            disabled={busy != null && busy !== 'custCancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCustomerCancelTask()
            }}
            style={{ fontWeight: 700 }}
          >
            {travelStarted || onRoadPhase
              ? 'Отменить задание (штраф до 50% исполнителю)'
              : 'Отменить задание'}
          </Button>
        )}

        {iAmCustomer && (deal.status === 'draft' || deal.status === 'active') && (
          <Text size="xs" style={{ color: th.textMuted, lineHeight: 1.45, textAlign: 'center' }}>
            {workPhase
              ? 'Исполнитель выполняет задание. После завершения он отправит отметку на проверку.'
              : awaitingCustomerArrivalConfirm
                ? 'Исполнитель у вас. Подтвердите прибытие кнопкой выше — затем он сможет отметить «Задание выполнено».'
                : onRoadPhase
                  ? 'Исполнитель едет к вам. После прибытия он сообщит о прибытии; затем нажмите «Подтвердить прибытие», и только после этого откроется отправка «выполнено».'
                  : travelBootstrapPending
                    ? inGracePhase
                      ? 'Исполнитель назначен: первые 10 минут он может отменить без штрафа, затем начнётся «время на дорогу».'
                      : awaitTravelAfterGrace
                        ? 'Исполнитель назначен: льгота закончилась, скоро начнётся «время на дорогу».'
                        : 'Исполнитель назначен: сначала у него откроется «время на дорогу», затем он сможет приступить к работе у вас.'
                    : 'Ожидайте действий исполнителя.'}
          </Text>
        )}
      </Box>

      <Modal opened={customerIdentityOpen} onClose={() => setCustomerIdentityOpen(false)} title="Подтверждение личности исполнителя" centered>
        <Checkbox
          checked={customerIdentityOk}
          onChange={(e) => setCustomerIdentityOk(e.currentTarget.checked)}
          label={IDENTITY_CONFIRM_TEXT}
          mb="md"
        />
        <Button
          fullWidth
          color="green"
          disabled={!customerIdentityOk}
          loading={busy === 'arrival'}
          onClick={() => void doCustomerConfirmArrival()}
        >
          Подтвердить прибытие
        </Button>
      </Modal>

      <Modal opened={executorIdentityOpen} onClose={() => setExecutorIdentityOpen(false)} title="Подтверждение личного выполнения" centered>
        <Checkbox
          checked={executorIdentityOk}
          onChange={(e) => setExecutorIdentityOk(e.currentTarget.checked)}
          label={EXECUTOR_IDENTITY_TEXT}
          mb="md"
        />
        <Button
          fullWidth
          color="green"
          disabled={!executorIdentityOk}
          loading={busy === 'start'}
          onClick={() => void doBeginExecution(executorEarlyArrival)}
        >
          {executorEarlyArrival ? 'Подтвердить: я у заказчика' : 'Приступить к выполнению'}
        </Button>
      </Modal>
    </Box>
  )
}
