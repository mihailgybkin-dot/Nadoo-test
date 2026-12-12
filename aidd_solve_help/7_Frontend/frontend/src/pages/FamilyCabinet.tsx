import { useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { FamilyChildChatButton } from '../components/FamilyChildChatButton'
import { api } from '../auth'
import { heroImg } from '../lib/childProfile'
import { Coin3DIcon } from '../components/coin3d/Coin3DIcon'
import { ensureFamilyChatId } from '../lib/familyChatUnread'
import { mediaSrcForDisplay } from '../lib/rentalPreviewUrl'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { Modal } from '../ui/Modal'
import { GradientButton } from '../ui/GradientButton'
import {
  EMPTY_PARENTAL_CONSENTS,
  parentalConsentsRequiredOk,
  type ParentalConsents,
} from '../lib/legalConsents'

type FamilyChild = {
  id: string
  first_name: string
  last_name: string
  date_of_birth: string | null
  age: number | null
  nadlik_balance?: number
  child_mascot?: string | null
  preferred_coin?: string | null
  child_card_link_requested?: boolean
  child_card_parent_approved?: boolean
  child_payout_bound?: boolean
  child_payout_type?: string
  wallet_card_title?: string
  wallet_card_last4?: string
  balance_rub?: string
}

type FamilyTask = {
  id: string
  parent_id: string
  child_id: string
  description: string
  reward_amount: number
  status: string
  created_at?: string
  completed_at?: string
  declined_at?: string
  response_body?: string
  response_media_json?: string
}

function calcAge(dob?: string | null): number | null {
  if (!dob) return null
  const b = new Date(dob)
  const n = new Date()
  let a = n.getFullYear() - b.getFullYear()
  const m = n.getMonth() - b.getMonth()
  if (m < 0 || (m === 0 && n.getDate() < b.getDate())) a--
  return a
}

function parseFamilyMediaJson(json?: string): string[] {
  if (!json?.trim()) return []
  try {
    const v = JSON.parse(json) as unknown
    return Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string' && x.length > 0) : []
  } catch {
    return []
  }
}

export default function FamilyCabinet() {
  const { t } = useTranslation()
  const [searchParams, setSearchParams] = useSearchParams()
  const [children, setChildren] = useState<FamilyChild[]>([])
  const [tasks, setTasks] = useState<FamilyTask[]>([])
  const [loading, setLoading] = useState(true)
  const [addOpen, setAddOpen] = useState(false)
  const [addMode, setAddMode] = useState<'phone' | 'id'>('phone')
  const [invitePhone, setInvitePhone] = useState('')
  const [inviteChildId, setInviteChildId] = useState('')
  const [inviteBusy, setInviteBusy] = useState(false)
  const [inviteMsg, setInviteMsg] = useState<string | null>(null)
  const [parentalConsents, setParentalConsents] = useState<ParentalConsents>(EMPTY_PARENTAL_CONSENTS)
  const [deleteBusy, setDeleteBusy] = useState<string | null>(null)
  const [cardBusy, setCardBusy] = useState<string | null>(null)
  const [bindChildId, setBindChildId] = useState<string | null>(null)
  const [bindType, setBindType] = useState<'card' | 'sbp'>('card')
  const [bindDest, setBindDest] = useState('')
  const [bindError, setBindError] = useState<string | null>(null)
  const [confirmingTask, setConfirmingTask] = useState<string | null>(null)
  const [taskOpen, setTaskOpen] = useState<FamilyTask | null>(null)

  const [pendingInvites, setPendingInvites] = useState<
    Array<{ id: string; child_display_name?: string; child_phone_last4?: string }>
  >([])
  const [cancelInviteBusy, setCancelInviteBusy] = useState<string | null>(null)

  const reload = () => {
    setLoading(true)
    Promise.all([
      api.get<FamilyChild[]>('/v1/family/children').catch(() => []),
      api.get<FamilyTask[]>('/v1/child-tasks').catch(() => []),
      api
        .get<Array<{ id: string; child_display_name?: string; child_phone_last4?: string }>>(
          '/v1/family/invitations/outgoing',
        )
        .catch(() => []),
    ])
      .then(([c, taskList, outgoing]) => {
        setChildren(Array.isArray(c) ? c : [])
        setTasks(Array.isArray(taskList) ? taskList : [])
        setPendingInvites(Array.isArray(outgoing) ? outgoing : [])
      })
      .finally(() => setLoading(false))
  }

  useEffect(reload, [])

  const openBindForChild = (childId: string) => {
    setBindChildId(childId)
    setBindType('card')
    setBindDest('')
    setBindError(null)
  }

  useEffect(() => {
    const childId = searchParams.get('bindChild')
    if (!childId) return
    openBindForChild(childId)
    const next = new URLSearchParams(searchParams)
    next.delete('bindChild')
    next.delete('card_bind')
    setSearchParams(next, { replace: true })
    // eslint-disable-next-line react-hooks/exhaustive-deps -- open once from query
  }, [])

  const setParentalConsent = (key: keyof ParentalConsents, value: boolean) =>
    setParentalConsents((prev) => ({ ...prev, [key]: value }))

  const addChild = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!parentalConsentsRequiredOk(parentalConsents)) {
      setInviteMsg(t('family.confirmConsents'))
      return
    }
    if (addMode === 'id' && !inviteChildId.trim()) {
      setInviteMsg(t('family.idRequired'))
      return
    }
    if (addMode === 'phone' && !invitePhone.trim()) {
      setInviteMsg(t('family.phoneRequired'))
      return
    }
    setInviteBusy(true)
    setInviteMsg(null)
    try {
      const body =
        addMode === 'id'
          ? { child_public_id: inviteChildId.trim(), parental_consents_accepted: true }
          : { phone: invitePhone.trim(), parental_consents_accepted: true }
      const res = await api.post<{ message?: string; linked?: boolean }>('/v1/family/children/invite', body)
      if (res.linked) {
        setInviteMsg(res.message || t('family.childLinked'))
        setInviteChildId('')
        setParentalConsents(EMPTY_PARENTAL_CONSENTS)
        reload()
        window.setTimeout(() => setAddOpen(false), 600)
      } else {
        setInviteMsg(res.message || t('family.inviteSent'))
        if (addMode === 'phone') setInvitePhone('')
        else setInviteChildId('')
        reload()
      }
    } catch (err) {
      setInviteMsg(err instanceof Error ? err.message : t('family.error'))
    } finally {
      setInviteBusy(false)
    }
  }

  const cancelInvite = async (inviteId: string) => {
    setCancelInviteBusy(inviteId)
    try {
      await api.post(`/v1/family/invitations/${inviteId}/cancel`, {})
      reload()
    } catch (err) {
      window.alert(err instanceof Error ? err.message : t('family.error'))
    } finally {
      setCancelInviteBusy(null)
    }
  }

  const removeChild = async (childId: string, name: string) => {
    if (!window.confirm(t('family.removeConfirm', { name }))) return
    setDeleteBusy(childId)
    try {
      await api.delete(`/v1/family/children/${childId}`)
      reload()
    } catch (err) {
      window.alert(err instanceof Error ? err.message : t('family.removeFail'))
    } finally {
      setDeleteBusy(null)
    }
  }

  const approveCard = async (childId: string) => {
    openBindForChild(childId)
  }

  const submitBindCard = async () => {
    if (!bindChildId) return
    setCardBusy(bindChildId)
    setBindError(null)
    try {
      await api.post(`/v1/family/children/${bindChildId}/card/bind`, {
        payout_type: bindType,
        destination: bindDest,
      })
      setBindChildId(null)
      setBindDest('')
      reload()
    } catch (err) {
      setBindError(err instanceof Error ? err.message : t('family.bindFail'))
    } finally {
      setCardBusy(null)
    }
  }

  const rejectCard = async (childId: string) => {
    setCardBusy(childId)
    try {
      await api.post(`/v1/family/children/${childId}/card/reject`, {})
      reload()
    } finally {
      setCardBusy(null)
    }
  }

  const confirmTask = async (taskId: string) => {
    setConfirmingTask(taskId)
    try {
      await api.post(`/v1/child-tasks/${taskId}/confirm`, {})
      reload()
    } finally {
      setConfirmingTask(null)
    }
  }

  const taskStatusLabel = (task: FamilyTask) => {
    if (task.status === 'completed') return t('family.taskStatus.completed')
    if (task.status === 'declined' || task.status === 'cancelled') return t('family.taskStatus.declined')
    if (task.response_body || task.response_media_json) return t('family.taskStatus.awaitingConfirm')
    return t('family.taskStatus.inProgress')
  }

  return (
    <div className="px-container-padding pt-4 pb-8 max-w-md mx-auto space-y-lg">
      <div className="space-y-2 text-center">
        <h1 className="headline text-h1 font-extrabold text-on-surface">{t('family.title')}</h1>
        <p className="text-sm text-on-surface-variant">{t('family.subtitle')}</p>
      </div>

      {children.some((c) => c.child_card_link_requested && !c.child_payout_bound) && (
        <div className="glass-panel rounded-card p-md border border-amber-400/40 space-y-3">
          <p className="text-sm font-bold text-amber-100">{t('family.cardRequestBannerTitle')}</p>
          <p className="text-xs text-on-surface-variant leading-snug">{t('family.cardRequestBannerHint')}</p>
          <div className="space-y-2">
            {children
              .filter((c) => c.child_card_link_requested && !c.child_payout_bound)
              .map((c) => {
                const name = `${c.first_name || ''} ${c.last_name || ''}`.trim() || t('family.childFallback')
                return (
                  <button
                    key={c.id}
                    type="button"
                    disabled={!!cardBusy}
                    onClick={() => openBindForChild(c.id)}
                    className="w-full text-left rounded-xl bg-amber-500/15 px-3 py-2.5 text-sm font-bold text-amber-100 hover:bg-amber-500/25 transition-colors"
                  >
                    {t('family.bindCardForChild', { name })}
                  </button>
                )
              })}
          </div>
        </div>
      )}

      <section className="space-y-md">
        <div className="flex justify-between items-end">
          <h2 className="headline text-h2 font-extrabold text-on-surface">{t('family.children')}</h2>
          <button
            type="button"
            onClick={() => {
              setInviteMsg(null)
              setAddOpen(true)
            }}
            className="flex items-center gap-1 text-primary text-sm font-bold"
          >
            <Icon name="add" size={18} />
            {t('family.add')}
          </button>
        </div>
        {pendingInvites.length > 0 && (
          <div className="space-y-2">
            <p className="text-xs font-bold uppercase tracking-widest text-on-surface-variant">
              {t('family.pendingInvites')}
            </p>
            {pendingInvites.map((inv) => (
              <div
                key={inv.id}
                className="glass-panel rounded-card p-md flex items-center justify-between gap-3"
              >
                <div>
                  <p className="text-sm font-bold text-on-surface">
                    {inv.child_display_name || t('family.childFallback')}
                  </p>
                  <p className="text-[11px] text-on-surface-variant">
                    {t('family.pendingInviteHint')}
                    {inv.child_phone_last4 ? ` · ····${inv.child_phone_last4}` : ''}
                  </p>
                </div>
                <button
                  type="button"
                  className="text-xs font-bold text-red-300"
                  disabled={cancelInviteBusy === inv.id}
                  onClick={() => void cancelInvite(inv.id)}
                >
                  {cancelInviteBusy === inv.id ? '…' : t('family.cancelInvite')}
                </button>
              </div>
            ))}
          </div>
        )}

        {loading ? (
          <div className="py-8 flex justify-center"><Spinner /></div>
        ) : children.length === 0 ? (
          <div className="glass-panel rounded-xl p-md text-center text-sm text-on-surface-variant">
            {t('family.emptyChildren')}
          </div>
        ) : (
          <div className="grid grid-cols-2 gap-gutter">
            {children.map((c) => {
              const age = c.age ?? calcAge(c.date_of_birth)
              const hImg = heroImg(c.child_mascot)
              const fullName = `${c.first_name} ${c.last_name}`.trim()
              return (
                <div
                  key={c.id}
                  className="glass-panel glow-purple rounded-xl p-md flex flex-col items-center gap-2 text-center relative"
                >
                  <button
                    type="button"
                    aria-label={t('family.removeChildAria')}
                    disabled={deleteBusy === c.id}
                    onClick={() => void removeChild(c.id, fullName || t('family.childFallback'))}
                    className="absolute top-2 right-2 w-7 h-7 rounded-full bg-surface-container-highest/80 flex items-center justify-center text-on-surface-variant hover:text-red-400"
                  >
                    <Icon name="close" size={16} />
                  </button>
                  <div className="w-16 h-16 rounded-full bg-primary/15 border border-primary/30 overflow-hidden flex items-center justify-center">
                    {hImg ? (
                      <img src={hImg} alt="" className="w-full h-full object-cover" />
                    ) : (
                      <Icon name="child_care" size={32} className="text-primary" />
                    )}
                  </div>
                  <div>
                    <p className="headline text-sm font-bold text-on-surface line-clamp-1">{fullName || t('family.childFallback')}</p>
                    <p className="text-[11px] text-on-surface-variant">
                      {age != null ? t('family.ageYears', { age }) : t('family.ageUnknown')}
                    </p>
                  </div>
                  <p className="text-xs font-bold text-secondary flex items-center gap-1 justify-center">
                    <Coin3DIcon coinId={c.preferred_coin} sizeClassName="w-4 h-4" />
                    {t('family.nadliksCount', { count: (c.nadlik_balance ?? 0).toLocaleString('ru-RU') })}
                  </p>
                  <p className="text-[11px] text-on-surface-variant text-center">
                    {t('family.walletBalance', { amount: (Number(c.balance_rub ?? 0)).toLocaleString('ru-RU') })}
                  </p>
                  <div className="w-full space-y-1 pt-1 border-t border-outline-variant/20">
                    {c.child_payout_bound && c.child_card_parent_approved ? (
                      <>
                        <p className="text-[10px] text-green-300">
                          {t('family.boundCard', { title: c.wallet_card_title || t('family.cardOrSbp') })}
                        </p>
                        <button
                          type="button"
                          disabled={cardBusy === c.id}
                          onClick={() => void approveCard(c.id)}
                          className="w-full text-[10px] font-bold rounded-lg bg-primary/20 text-primary py-1"
                        >
                          {t('family.changeCard')}
                        </button>
                        <button
                          type="button"
                          disabled={cardBusy === c.id}
                          onClick={() => void rejectCard(c.id)}
                          className="w-full text-[10px] font-bold rounded-lg bg-red-500/20 text-red-300 py-1"
                        >
                          {t('family.unbind')}
                        </button>
                      </>
                    ) : c.child_card_link_requested ? (
                      <>
                        <p className="text-[10px] text-amber-200">{t('family.childRequestsCard')}</p>
                        <p className="text-[10px] text-on-surface-variant">
                          {t('family.cardHint')}
                        </p>
                        <div className="flex gap-1">
                          <button
                            type="button"
                            disabled={cardBusy === c.id}
                            onClick={() => void approveCard(c.id)}
                            className="flex-1 text-[10px] font-bold rounded-lg bg-green-500/20 text-green-300 py-1"
                          >
                            {t('family.specifyCard')}
                          </button>
                          <button
                            type="button"
                            disabled={cardBusy === c.id}
                            onClick={() => void rejectCard(c.id)}
                            className="flex-1 text-[10px] font-bold rounded-lg bg-red-500/20 text-red-300 py-1"
                          >
                            {t('family.no')}
                          </button>
                        </div>
                      </>
                    ) : (
                      <button
                        type="button"
                        disabled={cardBusy === c.id}
                        onClick={() => void approveCard(c.id)}
                        className="w-full text-[10px] font-bold rounded-lg bg-primary/20 text-primary py-1"
                      >
                        {t('family.bindCardToChild')}
                      </button>
                    )}
                  </div>
                </div>
              )
            })}
          </div>
        )}
      </section>

      <section className="space-y-3">
        <Link
          to="/app/family/create-task"
          className="block w-full text-center bg-gradient-cta shadow-cta rounded-xl px-4 py-3 text-white font-bold"
        >
          {t('family.createTask')}
        </Link>
        {children.length > 0 && (
          <div className="flex flex-col gap-2">
            {children.map((c) => (
              <FamilyChildChatButton key={`chat-${c.id}`} child={c} />
            ))}
          </div>
        )}
      </section>

      <section className="space-y-md">
        <h2 className="headline text-h2 font-extrabold text-on-surface">{t('family.tasksTitle')}</h2>
        {tasks.length === 0 ? (
          <div className="glass-panel rounded-xl p-md text-center text-sm text-on-surface-variant">
            {t('family.noTasks')}
          </div>
        ) : (
          (() => {
            const isFinishedFamilyTask = (task: FamilyTask) =>
              task.status === 'completed' || task.status === 'declined' || task.status === 'cancelled'
            const activeTasks = tasks.filter((task) => !isFinishedFamilyTask(task))
            const finishedTasks = tasks.filter((task) => isFinishedFamilyTask(task))
            const renderTaskRow = (task: FamilyTask) => {
              const child = children.find((ch) => ch.id === task.child_id)
              return (
                <button
                  key={task.id}
                  type="button"
                  onClick={() => setTaskOpen(task)}
                  className="w-full glass-panel rounded-xl p-md flex items-center gap-3 text-left active:scale-[0.99]"
                >
                  <div className="w-10 h-10 rounded-full bg-primary/15 flex items-center justify-center text-primary overflow-hidden">
                    {child && heroImg(child.child_mascot) ? (
                      <img src={heroImg(child.child_mascot)!} alt="" className="w-full h-full object-cover" />
                    ) : (
                      <Icon name="task_alt" size={20} />
                    )}
                  </div>
                  <div className="flex-1 min-w-0">
                    <p className="text-sm font-bold text-on-surface line-clamp-1">{task.description}</p>
                    <p className="text-[11px] text-on-surface-variant">
                      {child?.first_name ?? t('family.childFallback')} · {taskStatusLabel(task)}
                    </p>
                    {(task.response_body || task.response_media_json) && task.status === 'pending' && (
                      <p className="text-[11px] text-amber-200 font-semibold">{t('family.childSentCompletion')}</p>
                    )}
                    {(task.status === 'declined' || task.status === 'cancelled') && (
                      <p className="text-[11px] text-red-300 font-semibold">{t('family.fundsUnfrozen')}</p>
                    )}
                  </div>
                  <div className="shrink-0 text-right space-y-1">
                    <span className="text-secondary font-bold text-sm flex items-center gap-0.5 justify-end">
                      {task.reward_amount} ₽
                    </span>
                    {(task.response_body || task.response_media_json) && task.status === 'pending' && (
                      <button
                        type="button"
                        disabled={confirmingTask === task.id}
                        onClick={(e) => {
                          e.stopPropagation()
                          void confirmTask(task.id)
                        }}
                        className="rounded-lg bg-green-500/20 text-green-300 px-2 py-1 text-[10px] font-bold"
                      >
                        {confirmingTask === task.id ? t('family.confirming') : t('family.accept')}
                      </button>
                    )}
                  </div>
                </button>
              )
            }
            return (
              <div className="space-y-4">
                <div className="space-y-2">
                  <h3 className="text-xs font-bold uppercase tracking-wide text-on-surface-variant">
                    {t('status.activePlural')}
                  </h3>
                  {activeTasks.length === 0 ? (
                    <div className="glass-panel rounded-xl p-md text-center text-sm text-on-surface-variant">
                      {t('family.noTasks')}
                    </div>
                  ) : (
                    activeTasks.map(renderTaskRow)
                  )}
                </div>
                {finishedTasks.length > 0 && (
                  <div className="space-y-2">
                    <h3 className="text-xs font-bold uppercase tracking-wide text-on-surface-variant">
                      {t('status.completed')}
                    </h3>
                    {finishedTasks.map(renderTaskRow)}
                  </div>
                )}
              </div>
            )
          })()
        )}
      </section>

      <Modal open={!!taskOpen} onClose={() => setTaskOpen(null)} title={t('family.taskModalTitle')}>
        {taskOpen ? (
          (() => {
            const child = children.find((c) => c.id === taskOpen.child_id)
            const childName = [child?.first_name, child?.last_name].filter(Boolean).join(' ') || t('family.childFallback')
            const respMedia = parseFamilyMediaJson(taskOpen.response_media_json)
              .map((u) => mediaSrcForDisplay(u) ?? u)
              .filter((u): u is string => typeof u === 'string' && u.length > 0)

            return (
              <div className="space-y-3">
                <div className="glass-panel rounded-xl p-md space-y-1">
                  <p className="text-xs text-on-surface-variant">{t('family.childLabel')}</p>
                  <p className="text-sm font-bold text-on-surface">{childName}</p>
                </div>

                <div className="glass-panel rounded-xl p-md space-y-1">
                  <p className="text-xs text-on-surface-variant">{t('family.rewardLabel')}</p>
                  <p className="text-sm font-bold text-secondary">{taskOpen.reward_amount} ₽</p>
                  <p className="text-[11px] text-on-surface-variant">
                    {t('family.rewardHint')}
                  </p>
                </div>

                <div className="glass-panel rounded-xl p-md">
                  <p className="text-xs text-on-surface-variant mb-1">{t('family.descriptionLabel')}</p>
                  <p className="text-sm text-on-surface whitespace-pre-wrap">{taskOpen.description}</p>
                </div>

                <div className="glass-panel rounded-xl p-md space-y-2">
                  <p className="text-xs text-on-surface-variant">{t('family.childResponseLabel')}</p>
                  {taskOpen.response_body?.trim() ? (
                    <p className="text-sm text-on-surface whitespace-pre-wrap">{taskOpen.response_body}</p>
                  ) : (
                    <p className="text-sm text-on-surface-variant">{t('family.noText')}</p>
                  )}

                  {respMedia.length > 0 ? (
                    <div className="flex gap-2 overflow-x-auto no-scrollbar">
                      {respMedia.map((u) => (
                        <a key={u} href={u} target="_blank" rel="noreferrer" className="shrink-0">
                          <img
                            src={u}
                            alt=""
                            className="w-24 h-24 rounded-lg object-cover border border-outline-variant/30"
                          />
                        </a>
                      ))}
                    </div>
                  ) : (
                    <p className="text-sm text-on-surface-variant">{t('family.noMedia')}</p>
                  )}
                </div>

                {child && (
                  <GradientButton
                    variant="cta"
                    fullWidth
                    type="button"
                    onClick={() => {
                      void (async () => {
                        const chatId = await ensureFamilyChatId(child.id)
                        if (chatId) {
                          window.location.href = `/app/chats/${chatId}`
                        }
                      })()
                    }}
                  >
                    {t('family.openChat')}
                  </GradientButton>
                )}
              </div>
            )
          })()
        ) : (
          <div />
        )}
      </Modal>

      <Modal open={addOpen} onClose={() => setAddOpen(false)} title={t('family.addChildModalTitle')}>
        <form onSubmit={addChild} className="space-y-3">
          <div className="flex rounded-lg border border-outline-variant/40 overflow-hidden">
            <button
              type="button"
              className={`flex-1 py-2 text-xs font-bold ${addMode === 'phone' ? 'bg-primary/20 text-primary' : 'text-on-surface-variant'}`}
              onClick={() => setAddMode('phone')}
            >
              {t('family.byPhone')}
            </button>
            <button
              type="button"
              className={`flex-1 py-2 text-xs font-bold ${addMode === 'id' ? 'bg-primary/20 text-primary' : 'text-on-surface-variant'}`}
              onClick={() => setAddMode('id')}
            >
              {t('family.byChildId')}
            </button>
          </div>
          {addMode === 'phone' ? (
            <>
              <p className="text-sm text-on-surface-variant">
                {t('family.phoneHint')}
              </p>
              <input
                type="tel"
                value={invitePhone}
                onChange={(e) => setInvitePhone(e.target.value)}
                placeholder={t('family.phonePlaceholder')}
                className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-xl px-3 py-3 text-sm"
              />
            </>
          ) : (
            <>
              <p className="text-sm text-on-surface-variant">
                {t('family.idHint')}
              </p>
              <input
                type="text"
                value={inviteChildId}
                onChange={(e) => setInviteChildId(e.target.value.toUpperCase())}
                placeholder={t('family.idPlaceholder')}
                className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-xl px-3 py-3 text-sm font-mono uppercase"
              />
            </>
          )}
          <div className="space-y-2 pt-2 border-t border-outline-variant/30">
            <p className="text-xs font-bold text-on-surface">{t('family.parentalConsentsTitle')}</p>
            <label className="flex items-start gap-2 text-xs text-on-surface-variant cursor-pointer">
              <input
                type="checkbox"
                className="mt-0.5 accent-primary"
                checked={parentalConsents.parentalPd}
                onChange={(e) => setParentalConsent('parentalPd', e.target.checked)}
              />
              <span>
                {t('family.consentPdPrefix')}{' '}
                <Link to="/app/legal/parental-consent" className="text-primary underline">
                  {t('family.consentPdLink')}
                </Link>
              </span>
            </label>
            <label className="flex items-start gap-2 text-xs text-on-surface-variant cursor-pointer">
              <input
                type="checkbox"
                className="mt-0.5 accent-primary"
                checked={parentalConsents.offer}
                onChange={(e) => setParentalConsent('offer', e.target.checked)}
              />
              <span>
                {t('family.consentOfferPrefix')}{' '}
                <Link to="/app/legal/public-offer" className="text-primary underline">
                  {t('family.consentOfferLink')}
                </Link>{' '}
                {t('family.consentOfferSuffix')}
              </span>
            </label>
            <label className="flex items-start gap-2 text-xs text-on-surface-variant cursor-pointer">
              <input
                type="checkbox"
                className="mt-0.5 accent-primary"
                checked={parentalConsents.rules}
                onChange={(e) => setParentalConsent('rules', e.target.checked)}
              />
              <span>
                {t('family.consentRulesPrefix')}{' '}
                <Link to="/app/legal/listing-rules" className="text-primary underline">
                  {t('family.consentRulesLink')}
                </Link>
              </span>
            </label>
            <label className="flex items-start gap-2 text-xs text-on-surface-variant cursor-pointer">
              <input
                type="checkbox"
                className="mt-0.5 accent-primary"
                checked={parentalConsents.familyRules}
                onChange={(e) => setParentalConsent('familyRules', e.target.checked)}
              />
              <span>
                {t('family.consentFamilyRulesPrefix')}{' '}
                <Link to="/app/legal/family-rules" className="text-primary underline">
                  {t('family.consentFamilyRulesLink')}
                </Link>
              </span>
            </label>
          </div>
          {inviteMsg && (
            <p
              className={`text-sm ${
                inviteMsg === t('family.confirmConsents') ||
                inviteMsg === t('family.idRequired') ||
                inviteMsg === t('family.phoneRequired')
                  ? 'text-amber-200'
                  : 'text-secondary'
              }`}
            >
              {inviteMsg}
            </p>
          )}
          <GradientButton
            variant="cta"
            fullWidth
            disabled={inviteBusy}
            type="submit"
          >
            {inviteBusy ? t('family.sending') : t('family.addChild')}
          </GradientButton>
        </form>
      </Modal>

      <Modal open={!!bindChildId} onClose={() => setBindChildId(null)} title={t('family.bindCardModalTitle')}>
        <div className="space-y-3">
          <p className="text-sm text-on-surface-variant leading-snug">{t('family.bindCardHint')}</p>
          {bindType === 'card' && (
            <p className="text-xs text-amber-200/90 leading-snug">
              Награда приходит на карту или по СБП. На маленькой выплате картой банк берёт минимум 30 ₽ — эта сумма уже в цене поручения.
            </p>
          )}
          <div className="flex gap-2">
            <button
              type="button"
              onClick={() => setBindType('card')}
              className={`flex-1 text-xs font-bold rounded-lg py-2 ${
                bindType === 'card' ? 'bg-primary/30 text-primary' : 'bg-surface-container-high text-on-surface-variant'
              }`}
            >
              {t('family.cardType')}
            </button>
            <button
              type="button"
              onClick={() => setBindType('sbp')}
              className={`flex-1 text-xs font-bold rounded-lg py-2 ${
                bindType === 'sbp' ? 'bg-primary/30 text-primary' : 'bg-surface-container-high text-on-surface-variant'
              }`}
            >
              {t('family.sbpType')}
            </button>
          </div>
          <input
            type="text"
            inputMode="numeric"
            value={bindDest}
            onChange={(e) => setBindDest(e.target.value)}
            placeholder={bindType === 'card' ? t('family.cardNumberPlaceholder') : t('family.sbpPhonePlaceholder')}
            className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-xl px-3 py-3 text-sm"
          />
          {bindError && <p className="text-sm text-red-300">{bindError}</p>}
          <GradientButton
            variant="cta"
            fullWidth
            disabled={!!cardBusy || !bindDest.trim()}
            onClick={() => void submitBindCard()}
          >
            {cardBusy ? t('family.saving') : t('family.bind')}
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}
