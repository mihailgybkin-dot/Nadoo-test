import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { adminApi } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { useStaffAuthOptional } from '../../staff/StaffAuthContext'
import { mediaSrcForDisplay } from '../../lib/rentalPreviewUrl'
import { GradientButton } from '../../ui/GradientButton'
import { Spinner } from '../../ui/Spinner'
import { Modal } from '../../ui/Modal'

type Party = {
  role?: string
  user_id?: string
  display_name?: string
  payout_paused?: boolean
  account_status?: string
}

type ChatMessage = {
  id?: string
  sender_id?: string
  sender_role?: string
  body?: string
  sent_at?: string
  display_as?: string
}

type DepositClaim = {
  id: string
  status?: string
  claimed_amount_rub?: string
  approved_amount_rub?: string
  reason?: string
  offer_comment?: string
  evidence_urls?: string[]
  resolution_comment?: string
}

type PlaybookAction =
  | 'resolve'
  | 'dispute_refund_tenant'
  | 'dispute_payout_landlord'
  | 'dispute_reject'
  | 'deposit_resolve'
  | 'deposit_full_return'
  | 'cancel_deal_full'
  | 'cancel_deal_deposit_only'
  | 'cancel_deal_none'
  | 'pause_payouts_both'
  | 'resume_payouts'
  | 'suspend_user'
  | 'force_payout_landlord'
  | 'force_refund_tenant'
  | 'message_template'
  | 'confirm_exec_noshow'
  | 'confirm_exec_cancel_after_travel'
  | 'confirm_cust_noshow'
  | 'confirm_cust_cancel_after_travel'
  | 'confirm_mismatch'
  | 'reject_mismatch'
  | 'confirm_rental_damage_cash'
  | 'needs_info'
  | 'overturn_discipline'
  | 'set_money_status'
  | 'reconcile_money_status'
  | 'escalate_to_admin'
  | null

const MESSAGE_TEMPLATE_OPTIONS = [
  { key: 'greeting', label: 'Приветствие' },
  { key: 'need_photos', label: 'Нужны фото повреждений' },
  { key: 'reply_24h', label: 'Ответьте в течение 24 часов' },
  { key: 'decision', label: 'Решение поддержки' },
  { key: 'chat_only', label: 'Только чат + email крайний' },
  { key: 'need_info', label: 'Нужны детали' },
  { key: 'looking', label: 'Разбираемся' },
  { key: 'resolved', label: 'Закрыто' },
  { key: 'refund_done', label: 'Возврат выполнен' },
  { key: '', label: 'Свободный текст' },
] as const

const FINANCIAL_ACTIONS = new Set<string>([
  'dispute_refund_tenant',
  'dispute_payout_landlord',
  'dispute_reject',
  'deposit_resolve',
  'deposit_full_return',
  'cancel_deal_full',
  'cancel_deal_deposit_only',
  'cancel_deal_none',
  'pause_payouts_both',
  'suspend_user',
  'force_payout_landlord',
  'force_refund_tenant',
  'confirm_exec_noshow',
  'confirm_exec_cancel_after_travel',
  'confirm_cust_noshow',
  'confirm_cust_cancel_after_travel',
  'confirm_mismatch',
  'reject_mismatch',
  'confirm_rental_damage_cash',
  'needs_info',
  'overturn_discipline',
  'set_money_status',
])

const COMMENT_REQUIRED_ACTIONS = new Set<string>([...FINANCIAL_ACTIONS, 'escalate_to_admin'])

function asString(v: unknown): string {
  if (v == null) return ''
  if (typeof v === 'string') return v
  if (typeof v === 'number' || typeof v === 'boolean') return String(v)
  return ''
}

function asStringList(v: unknown): string[] {
  if (!Array.isArray(v)) return []
  return v.map((x) => String(x)).filter(Boolean)
}

function asRecord(v: unknown): Record<string, unknown> | null {
  if (v && typeof v === 'object' && !Array.isArray(v)) return v as Record<string, unknown>
  return null
}

function PhotoGrid({ title, urls }: { title: string; urls: string[] }) {
  if (urls.length === 0) return null
  return (
    <div className="space-y-2">
      <p className="text-xs font-bold uppercase tracking-wider text-on-surface-variant">{title}</p>
      <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
        {urls.map((u) => {
          const src = mediaSrcForDisplay(u) ?? u
          return (
            <a
              key={u}
              href={src}
              target="_blank"
              rel="noreferrer"
              className="block aspect-square overflow-hidden rounded-lg border border-white/10 bg-surface-container-highest"
            >
              <img src={src} alt="" className="w-full h-full object-cover" />
            </a>
          )
        })}
      </div>
    </div>
  )
}

function typeLabel(type: string): string {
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

function statusLabel(status: string): string {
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

function roleLabel(role: string): string {
  switch (role) {
    case 'tenant':
      return 'Арендатор'
    case 'landlord':
      return 'Арендодатель'
    case 'customer':
      return 'Заказчик'
    case 'executor':
      return 'Исполнитель'
    default:
      return role
  }
}

function slaInfo(createdAt: string): { level: 'ok' | 'warn' | 'crit'; ageLabel: string; className: string } {
  const created = Date.parse(createdAt)
  if (Number.isNaN(created)) {
    return { level: 'ok', ageLabel: createdAt || '—', className: 'text-on-surface-variant' }
  }
  const ageMs = Date.now() - created
  const hours = ageMs / 3_600_000
  const totalMin = Math.max(0, Math.floor(ageMs / 60_000))
  const d = Math.floor(totalMin / (60 * 24))
  const h = Math.floor((totalMin % (60 * 24)) / 60)
  const m = totalMin % 60
  const ageLabel = d > 0 ? `${d}д ${h}ч` : h > 0 ? `${h}ч ${m}м` : `${m}м`
  if (hours > 24) return { level: 'crit', ageLabel, className: 'text-red-400' }
  if (hours > 2) return { level: 'warn', ageLabel, className: 'text-amber-400' }
  return { level: 'ok', ageLabel, className: 'text-emerald-400' }
}

function actionTitle(action: PlaybookAction): string {
  switch (action) {
    case 'resolve':
      return 'Закрыть обращение'
    case 'dispute_refund_tenant':
      return 'Спор: возврат арендатору/заказчику'
    case 'dispute_payout_landlord':
      return 'Спор: выплата арендодателю/исполнителю'
    case 'dispute_reject':
      return 'Спор: отклонить'
    case 'deposit_resolve':
      return 'Залог: утвердить сумму'
    case 'deposit_full_return':
      return 'Залог: полный возврат'
    case 'cancel_deal_full':
      return 'Отмена сделки: полный возврат'
    case 'cancel_deal_deposit_only':
      return 'Отмена сделки: только залог'
    case 'cancel_deal_none':
      return 'Отмена сделки: без возврата'
    case 'pause_payouts_both':
      return 'Приостановить выплаты сторон'
    case 'resume_payouts':
      return 'Возобновить выплаты'
    case 'suspend_user':
      return 'Заблокировать пользователя'
    case 'force_payout_landlord':
      return 'Приоритет: выплата арендодателю'
    case 'force_refund_tenant':
      return 'Приоритет: остаток аренды арендатору'
    case 'message_template':
      return 'Шаблонное сообщение'
    case 'confirm_exec_noshow':
      return 'Подтвердить неявку исполнителя'
    case 'confirm_exec_cancel_after_travel':
      return 'Подтвердить вину исполнителя (отмена после дороги)'
    case 'confirm_cust_noshow':
      return 'Подтвердить: заказчик не встретил'
    case 'confirm_cust_cancel_after_travel':
      return 'Подтвердить вину заказчика (отмена после дороги)'
    case 'confirm_mismatch':
      return 'Подтвердить несоответствие описания'
    case 'reject_mismatch':
      return 'Отклонить обращение о несоответствии'
    case 'confirm_rental_damage_cash':
      return 'Подтвердить повреждение (наличный залог)'
    case 'needs_info':
      return 'Запросить дополнительные сведения'
    case 'overturn_discipline':
      return 'Отменить подтверждённое нарушение'
    case 'set_money_status':
      return 'Вручную обновить статус денег'
    case 'reconcile_money_status':
      return 'Сверить статус денег с escrow'
    case 'escalate_to_admin':
      return 'Передать администратору'
    default:
      return 'Действие'
  }
}

export default function AdminInboxDetail() {
  const { incidentId } = useParams<{ incidentId: string }>()
  const staff = useStaffAuthOptional()
  /** Блокировка и ручные статусы денег (StaffPermissions.PRIVILEGED_INBOX_ACTIONS) — не для поддержки. */
  const privileged = staff ? staff.hasPermission('INBOX_ACT_PRIVILEGED') : true
  const [data, setData] = useState<Record<string, unknown> | null>(null)
  const [loadError, setLoadError] = useState('')
  const [reply, setReply] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')

  const [confirm, setConfirm] = useState<PlaybookAction>(null)
  const [comment, setComment] = useState('')
  const [amount, setAmount] = useState('')
  const [suspendUserId, setSuspendUserId] = useState('')
  const [templateKey, setTemplateKey] = useState('greeting')
  const [templateBody, setTemplateBody] = useState('')
  const [overturnEventId, setOverturnEventId] = useState('')
  const [moneyStatusDraft, setMoneyStatusDraft] = useState('succeeded')

  const reload = () => {
    if (!incidentId) return
    adminApi
      .getInboxDetail(incidentId)
      .then((d) => {
        setData(d)
        setLoadError('')
        const parties = (d.parties as Party[] | undefined) ?? []
        if (parties[0]?.user_id && !suspendUserId) {
          setSuspendUserId(parties[0].user_id)
        }
      })
      .catch((e) => {
        setData(null)
        setLoadError(e instanceof Error ? e.message : 'Не удалось загрузить инцидент')
      })
  }

  useEffect(() => {
    reload()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [incidentId])

  const openAction = (action: PlaybookAction) => {
    setConfirm(action)
    setComment('')
    setAmount('')
    setTemplateKey('greeting')
    setTemplateBody('')
    setMessage('')
    if (action === 'deposit_resolve') {
      const claims = (data?.deposit_claims as DepositClaim[] | undefined) ?? []
      const open = claims.find((c) => c.status === 'open' || c.status === 'countered')
      if (open?.claimed_amount_rub) setAmount(open.claimed_amount_rub)
    }
    if (action === 'overturn_discipline') {
      const inc = asRecord(data?.incident)
      const fromInc = asString(inc?.discipline_event_id)
      const events = (data?.discipline_events as Array<{ id?: string; status?: string }> | undefined) ?? []
      const confirmed = events.find((e) => e.status === 'confirmed')
      setOverturnEventId(fromInc || confirmed?.id || '')
    } else {
      setOverturnEventId('')
    }
  }

  const runAction = async () => {
    if (!incidentId || !confirm) return
    const needsComment = COMMENT_REQUIRED_ACTIONS.has(confirm)
    if (needsComment && !comment.trim()) {
      setMessage('Укажите комментарий / причину')
      return
    }
    if (confirm === 'deposit_resolve' && !amount.trim()) {
      setMessage('Укажите сумму удержания')
      return
    }
    if (confirm === 'suspend_user' && !suspendUserId) {
      setMessage('Выберите пользователя')
      return
    }
    if (confirm === 'message_template' && !templateKey && !templateBody.trim()) {
      setMessage('Выберите шаблон или введите текст')
      return
    }
    if (confirm === 'overturn_discipline' && !overturnEventId.trim()) {
      setMessage('Укажите event_id страйка для отмены')
      return
    }

    setBusy(true)
    setMessage('')
    try {
      const payload: Parameters<typeof adminApi.inboxAction>[1] = {
        action: confirm,
        comment: comment.trim() || undefined,
      }
      if (confirm === 'deposit_resolve') {
        payload.amount = amount.replace(',', '.')
        payload.approved_amount_rub = amount.replace(',', '.')
      }
      if (confirm === 'suspend_user') {
        payload.user_id = suspendUserId
      }
      if (confirm === 'message_template') {
        payload.template_key = templateKey
        if (!templateKey) payload.body = templateBody.trim()
      }
      if (confirm === 'overturn_discipline') {
        payload.event_id = overturnEventId.trim()
      }
      if (confirm === 'set_money_status') {
        payload.money_status = moneyStatusDraft
      }
      if (confirm === 'escalate_to_admin') {
        payload.reason = comment.trim()
      }
      const res = await adminApi.inboxAction(incidentId, payload)
      setMessage(asString(res.summary) || asString(res.message) || 'Готово')
      setConfirm(null)
      setComment('')
      reload()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'Ошибка действия')
    } finally {
      setBusy(false)
    }
  }

  const sendReply = async () => {
    if (!incidentId || !reply.trim()) return
    setBusy(true)
    setMessage('')
    try {
      await adminApi.replyInbox(incidentId, reply.trim())
      setReply('')
      setMessage('Ответ отправлен')
      reload()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'Не удалось отправить')
    } finally {
      setBusy(false)
    }
  }

  if (loadError && !data) {
    return (
      <div className="space-y-md">
        <Link to={adminPath('/inbox')} className="text-sm text-primary">
          ← Обращения в поддержку
        </Link>
        <p className="text-sm text-red-300">{loadError}</p>
      </div>
    )
  }

  if (!data) {
    return (
      <div className="flex justify-center py-8">
        <Spinner />
      </div>
    )
  }

  const incident = asRecord(data.incident) ?? {}
  const deal = asRecord(data.deal)
  const parties = (data.parties as Party[] | undefined) ?? []
  const claims = (data.deposit_claims as DepositClaim[] | undefined) ?? []
  const messages = (data.messages as ChatMessage[] | undefined) ?? []
  const openedBy = asRecord(data.opened_by)
  const incidentType = asString(incident.incident_type)
  const incidentStatus = asString(incident.status)
  const createdAt = asString(incident.created_at)
  const sla = slaInfo(createdAt)
  const dealType = deal ? asString(deal.deal_type) : ''
  const dealId = asString(incident.deal_id) || (deal ? asString(deal.id) : '')

  const paymentIds: Array<[string, string]> = deal
    ? (
        [
          ['yookassa_payment_id', asString(deal.yookassa_payment_id)],
          ['rent_payment_id', asString(deal.rent_payment_id)],
          ['deposit_hold_payment_id', asString(deal.deposit_hold_payment_id)],
          ['deposit_hold_fee_payment_id', asString(deal.deposit_hold_fee_payment_id)],
          ['rental_last_renewal_payment_id', asString(deal.rental_last_renewal_payment_id)],
          ['rental_pending_renewal_payment_id', asString(deal.rental_pending_renewal_payment_id)],
        ] as Array<[string, string]>
      ).filter(([, v]) => Boolean(v))
    : []

  return (
    <div className="space-y-md pb-10">
      <Link to={adminPath('/inbox')} className="text-sm text-primary">
        ← Обращения в поддержку
      </Link>
      {message && <p className="text-sm text-secondary">{message}</p>}

      {/* Header */}
      <div className="glass-panel rounded-xl p-md space-y-2 text-sm">
        <p className="font-bold text-on-surface text-base">
          {asString(incident.headline) || `${typeLabel(incidentType)} · ${statusLabel(incidentStatus)}`}
        </p>
        <p className="text-xs text-on-surface-variant">
          {typeLabel(incidentType)} · {statusLabel(incidentStatus)}
        </p>
        {asString(incident.story) ? (
          <p className="text-on-surface leading-relaxed">{asString(incident.story)}</p>
        ) : (
          <p className="text-on-surface">{asString(incident.title) || '—'}</p>
        )}
        {(asString(incident.keep_rub) || asString(incident.refund_rub)) && (
          <div className="rounded-lg bg-surface-container-high/60 p-3 space-y-1">
            <p className="font-semibold text-on-surface">Кто сколько хочет</p>
            {asString(incident.landlord_name) && (
              <p>
                Арендодатель {asString(incident.landlord_name)} хочет удержать{' '}
                <span className="font-bold">{asString(incident.keep_rub)} ₽</span>
              </p>
            )}
            {asString(incident.tenant_name) && (
              <p>
                Арендатору {asString(incident.tenant_name)} вернуть{' '}
                <span className="font-bold">{asString(incident.refund_rub)} ₽</span>
              </p>
            )}
            {asString(incident.deposit_rub) && (
              <p className="text-on-surface-variant">Залог всего: {asString(incident.deposit_rub)} ₽</p>
            )}
          </div>
        )}
        {asString(incident.listing_title) && (
          <p>
            <span className="text-on-surface-variant">Объявление: </span>
            {asString(incident.listing_title)}
          </p>
        )}
        {asString(incident.deal_status_label) && (
          <p>
            <span className="text-on-surface-variant">Сделка: </span>
            {asString(incident.deal_status_label)}
          </p>
        )}
        <p>
          <span className="text-on-surface-variant">SLA / возраст: </span>
          <span className={sla.className}>{sla.ageLabel}</span>
          {createdAt && (
            <span className="text-on-surface-variant text-xs ml-2">({createdAt})</span>
          )}
        </p>
        {asString(incident.amount_rub) && (
          <p>
            <span className="text-on-surface-variant">Сумма: </span>
            {asString(incident.amount_rub)} ₽
          </p>
        )}
        {asString(incident.resolution_note) && (
          <p>
            <span className="text-on-surface-variant">Резолюция: </span>
            {asString(incident.resolution_note)}
          </p>
        )}
        {openedBy && (
          <p>
            <span className="text-on-surface-variant">Открыл: </span>
            <Link to={adminPath(`/users/${asString(openedBy.id)}`)} className="text-primary">
              {asString(openedBy.display_name) || asString(openedBy.id)}
            </Link>
            {asString(openedBy.phone) ? ` · ${asString(openedBy.phone)}` : ''}
          </p>
        )}
        {incidentStatus !== 'resolved' && (
          <div className="pt-2 flex flex-wrap gap-2">
            <GradientButton
              type="button"
              variant="cta"
              disabled={busy}
              onClick={() => openAction('resolve')}
            >
              Закрыть обращение
            </GradientButton>
            {!privileged && (
              <button
                type="button"
                className="px-4 py-2 rounded-xl border border-amber-500/40 text-amber-300 text-sm font-semibold"
                disabled={busy}
                onClick={() => openAction('escalate_to_admin')}
              >
                Передать администратору
              </button>
            )}
          </div>
        )}
      </div>

      {/* Parties */}
      {parties.length > 0 && (
        <div className="glass-panel rounded-xl p-md space-y-2 text-sm">
          <p className="font-bold text-on-surface">Стороны</p>
          <ul className="space-y-2">
            {parties.map((p) => (
              <li key={`${p.role}-${p.user_id}`} className="flex flex-wrap items-baseline gap-x-2">
                <span className="text-on-surface-variant">{roleLabel(p.role || '')}:</span>
                <Link to={adminPath(`/users/${p.user_id}`)} className="text-primary font-semibold">
                  {p.display_name || p.user_id}
                </Link>
                <span className="text-xs text-on-surface-variant font-mono">{p.user_id}</span>
                {p.payout_paused && <span className="text-xs text-amber-300">выплаты на паузе</span>}
                {p.account_status && p.account_status !== 'active' && (
                  <span className="text-xs text-red-300">{p.account_status}</span>
                )}
              </li>
            ))}
          </ul>
        </div>
      )}

      {/* Deal */}
      {deal && dealId && (
        <div className="glass-panel rounded-xl p-md space-y-2 text-sm">
          <p className="font-bold text-on-surface">
            Сделка{' '}
            <Link to={adminPath(`/deals/${dealId}`)} className="text-primary">
              {dealId.slice(0, 8)}…
            </Link>
          </p>
          <p>
            <span className="text-on-surface-variant">Тип / статус: </span>
            {dealType === 'rental' ? 'аренда' : dealType === 'task' ? 'задание' : dealType || '—'} ·{' '}
            {asString(incident.deal_status_label) || asString(deal.status)}
          </p>
          <p>
            <span className="text-on-surface-variant">Сумма: </span>
            {asString(deal.total_amount)} ₽
          </p>
          <p>
            <span className="text-on-surface-variant">Залог / 1-й период: </span>
            {asString(deal.escrow_deposit_rub)} / {asString(deal.escrow_first_period_rub)} ₽
          </p>
          <p>
            <span className="text-on-surface-variant">Способ оплаты: </span>
            {asString(deal.payment_rail) === 'paygine' || asString(deal.payment_rail) === 'paygine_sbp'
              ? 'карта / СБП (Best2Pay)'
              : asString(deal.payment_rail) === 'card_hold'
                ? 'резерв на карте'
                : asString(deal.payment_rail) || '—'}
          </p>
          <p>
            <span className="text-on-surface-variant">Залог: </span>
            {asString(deal.deposit_method) === 'cash'
              ? 'наличными вне платформы'
              : asString(deal.deposit_method) === 'none'
                ? 'без залога'
                : asString(deal.deposit_method) || 'через платформу'}
          </p>
          <p>
            <span className="text-on-surface-variant">rent_payment_status: </span>
            {asString(deal.rent_payment_status) || '—'}
          </p>
          <p>
            <span className="text-on-surface-variant">1-й период выплачен: </span>
            {deal.first_period_paid_to_landlord ? 'да' : 'нет'}
          </p>
          {dealType === 'rental' && (
          <div className="flex flex-wrap gap-2 pt-2">
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm"
              onClick={() => openAction('force_payout_landlord')}
            >
              Приоритет: выплатить арендодателю
            </button>
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-amber-500/40 text-amber-200 text-sm"
              onClick={() => openAction('force_refund_tenant')}
            >
              Приоритет: вернуть остаток аренды
            </button>
          </div>
          )}

          {dealType === 'rental' && (
            <div className="space-y-3 pt-2 border-t border-white/10">
              <p className="text-xs font-bold uppercase tracking-wider text-on-surface-variant">Фото</p>
              <PhotoGrid title="Выдача (арендодатель)" urls={asStringList(deal.pickup_photo_urls)} />
              <PhotoGrid title="Приёмка (арендатор)" urls={asStringList(deal.tenant_handover_photo_urls)} />
              <PhotoGrid title="Осмотр" urls={asStringList(deal.inspection_photo_urls)} />
              <PhotoGrid title="Возврат (арендатор)" urls={asStringList(deal.return_photo_urls)} />
              <PhotoGrid title="Возврат (арендодатель)" urls={asStringList(deal.landlord_return_photo_urls)} />
            </div>
          )}
          {dealType === 'task' && (
            <PhotoGrid title="Фото выполнения" urls={asStringList(deal.task_completion_photo_urls)} />
          )}
        </div>
      )}

      {/* Payment IDs */}
      <details className="glass-panel rounded-xl p-md text-sm">
        <summary className="font-bold text-on-surface cursor-pointer">Технические ID платежей</summary>
        <div className="mt-2 space-y-2">
        {paymentIds.length === 0 ? (
          <p className="text-xs text-on-surface-variant">
            Нет ID платежей в ответе.
          </p>
        ) : (
          <ul className="space-y-1 font-mono text-xs break-all">
            {paymentIds.map(([k, v]) => (
              <li key={k}>
                <span className="text-on-surface-variant">{k}: </span>
                {v}
              </li>
            ))}
          </ul>
        )}
        </div>
      </details>

      {/* Deposit claims */}
      <div className="glass-panel rounded-xl p-md space-y-3 border border-secondary/30">
        <p className="text-sm font-bold text-on-surface">Претензии по залогу</p>
        {claims.length === 0 ? (
          <p className="text-xs text-on-surface-variant">Нет претензий</p>
        ) : (
          <ul className="space-y-3">
            {claims.map((c) => (
              <li key={c.id} className="rounded-lg border border-white/10 p-3 space-y-1 text-sm">
                <p className="font-semibold">
                  {c.claimed_amount_rub ? `${Number(c.claimed_amount_rub).toLocaleString('ru-RU')} ₽` : '—'} ·{' '}
                  {c.status || '—'}
                </p>
                {c.reason && <p className="text-xs text-on-surface-variant">{c.reason}</p>}
                {c.approved_amount_rub && (
                  <p className="text-xs text-secondary">
                    Утверждено: {Number(c.approved_amount_rub).toLocaleString('ru-RU')} ₽
                  </p>
                )}
                {c.resolution_comment && (
                  <p className="text-xs text-on-surface-variant">Решение: {c.resolution_comment}</p>
                )}
                <PhotoGrid title="Доказательства" urls={c.evidence_urls ?? []} />
              </li>
            ))}
          </ul>
        )}
      </div>

      {/* Chat */}
      <div className="glass-panel rounded-xl p-md space-y-3">
        <p className="text-sm font-bold text-on-surface">Чат сделки</p>
        <p className="text-xs text-on-surface-variant leading-relaxed">
          Пишите здесь от имени «Поддержка Nadoo». Сообщение увидят обе стороны
          {parties.length > 0
            ? ` (${parties.map((p) => p.display_name || roleLabel(p.role || '')).join(' и ')})`
            : ''}
          .
        </p>
        <div className="max-h-80 overflow-y-auto space-y-2 rounded-lg bg-surface-container-high/50 p-3">
          {messages.length === 0 ? (
            <p className="text-xs text-on-surface-variant">Пока нет сообщений — напишите первое.</p>
          ) : (
            messages.map((m) => {
              const isSupport = m.sender_role === 'support' || Boolean(m.display_as)
              return (
                <div
                  key={m.id || `${m.sent_at}-${m.body}`}
                  className={`text-sm rounded-lg px-3 py-2 ${
                    isSupport ? 'bg-primary/15 border border-primary/20' : 'bg-white/5'
                  }`}
                >
                  <p className="text-[10px] uppercase tracking-wide text-on-surface-variant mb-0.5">
                    {m.display_as || (isSupport ? 'Поддержка Nadoo' : m.sender_role || 'user')}
                    {m.sent_at ? ` · ${new Date(m.sent_at).toLocaleString('ru-RU')}` : ''}
                  </p>
                  <p className="whitespace-pre-wrap text-on-surface">{m.body}</p>
                </div>
              )
            })
          )}
        </div>
        <div className="space-y-2">
          <textarea
            value={reply}
            onChange={(e) => setReply(e.target.value)}
            rows={3}
            placeholder="Напишите сторонам от имени поддержки…"
            className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-sm"
          />
          <GradientButton type="button" disabled={busy || !reply.trim()} onClick={() => void sendReply()}>
            Отправить в чат сделки
          </GradientButton>
        </div>
      </div>

      {/* Payout pause */}
      <div className="glass-panel rounded-xl p-md space-y-2">
        <p className="text-sm font-bold text-on-surface">Выплаты сторон</p>
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            className="px-3 py-2 rounded-xl border border-amber-500/40 text-amber-300 text-sm"
            onClick={() => openAction('pause_payouts_both')}
          >
            Приостановить выплаты
          </button>
          <button
            type="button"
            className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm"
            onClick={() => openAction('resume_payouts')}
          >
            Возобновить выплаты
          </button>
        </div>
      </div>

      {/* Discipline / money status */}
      {(asString(incident.subject_role)
        || asString(incident.money_status)
        || asString(incident.reason_code)
        || ((data.discipline_events as unknown[]) ?? []).length > 0) && (
        <div className="glass-panel rounded-xl p-md space-y-2 text-sm">
          <p className="font-bold text-on-surface">Дисциплина и деньги</p>
          {asString(incident.subject_role) && (
            <p>
              <span className="text-on-surface-variant">Роль субъекта: </span>
              {asString(incident.subject_role)}
            </p>
          )}
          {asString(incident.reason_code) && (
            <p>
              <span className="text-on-surface-variant">Код причины: </span>
              {asString(incident.reason_code)}
            </p>
          )}
          {asString(incident.money_status) && (
            <p>
              <span className="text-on-surface-variant">Деньги: </span>
              <span className="font-semibold">{asString(incident.money_status)}</span>
              {asString(incident.money_detail) ? ` — ${asString(incident.money_detail)}` : ''}
            </p>
          )}
          {asString(incident.money_status) === 'blocked_hold_state' && (
            <p className="text-amber-300 text-xs leading-relaxed">
              Частичная компенсация 50% из текущего холда недоступна. Сделка остаётся в споре; авто-SDReverse
              не запускался. Используйте существующие действия спора/отмены или вручную обновите статус денег
              после проверки.
            </p>
          )}
          {privileged && (
            <div className="flex flex-wrap gap-2 pt-1">
              <button
                type="button"
                className="px-3 py-1.5 rounded-lg border border-outline-variant/40 text-xs"
                onClick={() => openAction('reconcile_money_status')}
              >
                Сверить с escrow
              </button>
              <button
                type="button"
                className="px-3 py-1.5 rounded-lg border border-primary/40 text-primary text-xs"
                onClick={() => {
                  setMoneyStatusDraft(asString(incident.money_status) || 'succeeded')
                  openAction('set_money_status')
                }}
              >
                Вручную статус денег
              </button>
            </div>
          )}
          {asString(incident.evidence_json) && (
            <p className="text-xs text-on-surface-variant break-all">
              Доказательства: {asString(incident.evidence_json)}
            </p>
          )}
          {((data.discipline_events as Array<Record<string, unknown>> | undefined) ?? []).map((ev) => (
            <p key={asString(ev.id)} className="text-xs text-on-surface-variant">
              {asString(ev.event_type)} · {asString(ev.reason_code)} · {asString(ev.status)}
              {asString(ev.id) ? ` · ${asString(ev.id)}` : ''}
            </p>
          ))}
        </div>
      )}

      {/* Playbook */}
      <details className="glass-panel rounded-xl p-md space-y-3">
        <summary className="text-sm font-bold text-on-surface cursor-pointer">Действия поддержки</summary>
        <div className="pt-3 space-y-3">

        <div className="space-y-1">
          <p className="text-xs text-on-surface-variant">Дисциплина / задания</p>
          <div className="flex flex-wrap gap-2">
            <button type="button" className="px-3 py-2 rounded-xl border border-amber-500/40 text-amber-300 text-sm" onClick={() => openAction('confirm_exec_noshow')}>
              Неявка исполнителя
            </button>
            <button type="button" className="px-3 py-2 rounded-xl border border-amber-500/40 text-amber-300 text-sm" onClick={() => openAction('confirm_exec_cancel_after_travel')}>
              Отмена исполнителя после дороги
            </button>
            <button type="button" className="px-3 py-2 rounded-xl border border-amber-500/40 text-amber-300 text-sm" onClick={() => openAction('confirm_cust_noshow')}>
              Заказчик не встретил
            </button>
            <button type="button" className="px-3 py-2 rounded-xl border border-amber-500/40 text-amber-300 text-sm" onClick={() => openAction('confirm_cust_cancel_after_travel')}>
              Отмена заказчика после дороги
            </button>
            <button type="button" className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm" onClick={() => openAction('confirm_mismatch')}>
              Подтвердить mismatch
            </button>
            <button type="button" className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm" onClick={() => openAction('reject_mismatch')}>
              Отклонить mismatch
            </button>
            <button type="button" className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm" onClick={() => openAction('needs_info')}>
              Нужны сведения
            </button>
            <button type="button" className="px-3 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm" onClick={() => openAction('overturn_discipline')}>
              Отменить отметку
            </button>
            {privileged && (
              <>
                <button type="button" className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm" onClick={() => openAction('reconcile_money_status')}>
                  Сверить деньги
                </button>
                <button type="button" className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm" onClick={() => openAction('set_money_status')}>
                  Статус денег вручную
                </button>
              </>
            )}
          </div>
        </div>

        <div className="space-y-1">
          <p className="text-xs text-on-surface-variant">Спор</p>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm"
              onClick={() => openAction('dispute_refund_tenant')}
            >
              Возврат арендатору
            </button>
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm"
              onClick={() => openAction('dispute_payout_landlord')}
            >
              Выплата арендодателю
            </button>
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm"
              onClick={() => openAction('dispute_reject')}
            >
              Отклонить спор
            </button>
          </div>
        </div>

        <div className="space-y-1">
          <p className="text-xs text-on-surface-variant">Залог</p>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm"
              onClick={() => openAction('deposit_resolve')}
            >
              Утвердить сумму
            </button>
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm"
              onClick={() => openAction('deposit_full_return')}
            >
              Полный возврат залога
            </button>
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-warning/40 text-warning text-sm"
              onClick={() => openAction('confirm_rental_damage_cash')}
            >
              Повреждение (наличный залог)
            </button>
          </div>
        </div>

        <div className="space-y-1">
          <p className="text-xs text-on-surface-variant">Отмена сделки</p>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm"
              onClick={() => openAction('cancel_deal_full')}
            >
              Полный возврат
            </button>
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm"
              onClick={() => openAction('cancel_deal_deposit_only')}
            >
              Только залог
            </button>
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm"
              onClick={() => openAction('cancel_deal_none')}
            >
              Без возврата
            </button>
          </div>
        </div>

        <div className="space-y-1">
          <p className="text-xs text-on-surface-variant">Пользователь / шаблон</p>
          <div className="flex flex-wrap gap-2">
            {privileged && (
              <button
                type="button"
                className="px-3 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm"
                onClick={() => openAction('suspend_user')}
              >
                Заблокировать
              </button>
            )}
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm"
              onClick={() => openAction('message_template')}
            >
              Шаблон сообщения
            </button>
          </div>
        </div>
        </div>
      </details>

      <Modal open={confirm !== null} onClose={() => setConfirm(null)} title={actionTitle(confirm)} size="md">
        {confirm === 'deposit_resolve' && (
          <div className="mb-3 space-y-1">
            <p className="text-sm text-on-surface-variant">Сумма удержания (₽)</p>
            <input
              value={amount}
              onChange={(e) => setAmount(e.target.value)}
              inputMode="decimal"
              className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-sm"
              placeholder="0.00"
            />
          </div>
        )}

        {confirm === 'suspend_user' && (
          <div className="mb-3 space-y-1">
            <p className="text-sm text-on-surface-variant">Пользователь</p>
            <select
              value={suspendUserId}
              onChange={(e) => setSuspendUserId(e.target.value)}
              className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-sm"
            >
              {parties.length === 0 && <option value="">Нет сторон в ответе</option>}
              {parties.map((p) => (
                <option key={p.user_id} value={p.user_id}>
                  {roleLabel(p.role || '')}: {p.display_name || p.user_id}
                </option>
              ))}
              {openedBy && asString(openedBy.id) && !parties.some((p) => p.user_id === asString(openedBy.id)) && (
                <option value={asString(openedBy.id)}>
                  Открыл: {asString(openedBy.display_name) || asString(openedBy.id)}
                </option>
              )}
            </select>
          </div>
        )}

        {confirm === 'overturn_discipline' && (
          <div className="mb-3 space-y-1">
            <p className="text-sm text-on-surface-variant">event_id страйка</p>
            <input
              value={overturnEventId}
              onChange={(e) => setOverturnEventId(e.target.value)}
              className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-sm"
              placeholder="UUID события"
            />
          </div>
        )}
        {confirm === 'set_money_status' && (
          <div className="mb-3 space-y-1">
            <p className="text-sm text-on-surface-variant">money_status</p>
            <select
              value={moneyStatusDraft}
              onChange={(e) => setMoneyStatusDraft(e.target.value)}
              className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-sm"
            >
              <option value="pending">pending</option>
              <option value="succeeded">succeeded</option>
              <option value="failed">failed</option>
              <option value="blocked_hold_state">blocked_hold_state</option>
              <option value="not_applicable">not_applicable</option>
              <option value="none">none</option>
            </select>
          </div>
        )}
        {confirm === 'message_template' && (
          <div className="mb-3 space-y-2">
            <select
              value={templateKey}
              onChange={(e) => setTemplateKey(e.target.value)}
              className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-sm"
            >
              {MESSAGE_TEMPLATE_OPTIONS.map((o) => (
                <option key={o.key || 'custom'} value={o.key}>
                  {o.label}
                </option>
              ))}
            </select>
            {!templateKey && (
              <textarea
                value={templateBody}
                onChange={(e) => setTemplateBody(e.target.value)}
                rows={3}
                className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-sm"
                placeholder="Текст сообщения…"
              />
            )}
          </div>
        )}

        {confirm !== 'message_template' && (
          <>
            <p className="text-sm text-on-surface-variant mb-2">
              {confirm === 'resolve'
                ? 'Комментарий к закрытию (необязательно)'
                : confirm === 'escalate_to_admin'
                  ? 'Причина передачи (обязательно). Сторонам сделки не показывается.'
                  : confirm && FINANCIAL_ACTIONS.has(confirm)
                  ? 'Комментарий обязателен (финансовое действие)'
                  : 'Комментарий (необязательно)'}
            </p>
            <textarea
              className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm min-h-[80px]"
              value={comment}
              onChange={(e) => setComment(e.target.value)}
              placeholder={confirm === 'resolve' ? 'Например: вопрос решён, клиент подтвердил' : undefined}
            />
          </>
        )}

        <div className="mt-3">
          <GradientButton
            type="button"
            disabled={
              busy ||
              (confirm !== null && COMMENT_REQUIRED_ACTIONS.has(confirm) && !comment.trim()) ||
              (confirm === 'deposit_resolve' && !amount.trim()) ||
              (confirm === 'message_template' && !templateKey && !templateBody.trim())
            }
            onClick={() => void runAction()}
          >
            Подтвердить
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}
