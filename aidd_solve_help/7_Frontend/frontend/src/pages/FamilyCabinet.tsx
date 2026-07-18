import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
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

  const reload = () => {
    setLoading(true)
    Promise.all([
      api.get<FamilyChild[]>('/v1/family/children').catch(() => []),
      api.get<FamilyTask[]>('/v1/child-tasks').catch(() => []),
    ])
      .then(([c, t]) => {
        setChildren(Array.isArray(c) ? c : [])
        setTasks(Array.isArray(t) ? t : [])
      })
      .finally(() => setLoading(false))
  }

  useEffect(reload, [])

  const setParentalConsent = (key: keyof ParentalConsents, value: boolean) =>
    setParentalConsents((prev) => ({ ...prev, [key]: value }))

  const addChild = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!parentalConsentsRequiredOk(parentalConsents)) {
      setInviteMsg('Подтвердите согласия законного представителя')
      return
    }
    setInviteBusy(true)
    setInviteMsg(null)
    try {
      const body =
        addMode === 'id'
          ? { child_public_id: inviteChildId.trim(), parental_consents_accepted: true }
          : { phone: invitePhone.trim(), parental_consents_accepted: true }
      const res = await api.post<{ message?: string }>('/v1/family/children/invite', body)
      setInviteMsg(res.message || 'Приглашение отправлено')
      if (addMode === 'phone') setInvitePhone('')
      else setInviteChildId('')
      reload()
    } catch (err) {
      setInviteMsg(err instanceof Error ? err.message : 'Ошибка')
    } finally {
      setInviteBusy(false)
    }
  }

  const removeChild = async (childId: string, name: string) => {
    if (!window.confirm(`Удалить ${name} из семейного кабинета?`)) return
    setDeleteBusy(childId)
    try {
      await api.delete(`/v1/family/children/${childId}`)
      reload()
    } catch (err) {
      window.alert(err instanceof Error ? err.message : 'Не удалось удалить')
    } finally {
      setDeleteBusy(null)
    }
  }

  const approveCard = async (childId: string) => {
    setBindChildId(childId)
    setBindType('card')
    setBindDest('')
    setBindError(null)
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
      setBindError(err instanceof Error ? err.message : 'Не удалось привязать')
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

  return (
    <div className="px-container-padding pt-4 pb-8 max-w-md mx-auto space-y-lg">
      <div className="space-y-2 text-center">
        <h1 className="headline text-h1 font-extrabold text-on-surface">Семейный кабинет</h1>
        <p className="text-sm text-on-surface-variant">Задания, надлики и карта ребёнка</p>
      </div>

      <section className="space-y-md">
        <div className="flex justify-between items-end">
          <h2 className="headline text-h2 font-extrabold text-on-surface">Дети</h2>
          <button
            type="button"
            onClick={() => setAddOpen(true)}
            className="flex items-center gap-1 text-primary text-sm font-bold"
          >
            <Icon name="add" size={18} />
            Добавить
          </button>
        </div>

        {loading ? (
          <div className="py-8 flex justify-center"><Spinner /></div>
        ) : children.length === 0 ? (
          <div className="glass-panel rounded-xl p-md text-center text-sm text-on-surface-variant">
            Дети ещё не привязаны. Добавьте по телефону или детскому ID.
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
                    aria-label="Удалить ребёнка"
                    disabled={deleteBusy === c.id}
                    onClick={() => void removeChild(c.id, fullName || 'ребёнка')}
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
                    <p className="headline text-sm font-bold text-on-surface line-clamp-1">{fullName || 'Ребёнок'}</p>
                    <p className="text-[11px] text-on-surface-variant">
                      {age != null ? `${age} лет` : 'Возраст не указан'}
                    </p>
                  </div>
                  <p className="text-xs font-bold text-secondary flex items-center gap-1 justify-center">
                    <Coin3DIcon coinId={c.preferred_coin} sizeClassName="w-4 h-4" />
                    {(c.nadlik_balance ?? 0).toLocaleString('ru-RU')} надликов
                  </p>
                  <p className="text-[11px] text-on-surface-variant text-center">
                    {(Number(c.balance_rub ?? 0)).toLocaleString('ru-RU')} ₽ на кошельке
                  </p>
                  <div className="w-full space-y-1 pt-1 border-t border-outline-variant/20">
                    {c.child_payout_bound && c.child_card_parent_approved ? (
                      <>
                        <p className="text-[10px] text-green-300">
                          Привязано: {c.wallet_card_title || 'карта/СБП'}
                        </p>
                        <button
                          type="button"
                          disabled={cardBusy === c.id}
                          onClick={() => void approveCard(c.id)}
                          className="w-full text-[10px] font-bold rounded-lg bg-primary/20 text-primary py-1"
                        >
                          Сменить карту
                        </button>
                        <button
                          type="button"
                          disabled={cardBusy === c.id}
                          onClick={() => void rejectCard(c.id)}
                          className="w-full text-[10px] font-bold rounded-lg bg-red-500/20 text-red-300 py-1"
                        >
                          Отвязать
                        </button>
                      </>
                    ) : c.child_card_link_requested ? (
                      <>
                        <p className="text-[10px] text-amber-200">Ребёнок просит привязать карту для вывода</p>
                        <p className="text-[10px] text-on-surface-variant">
                          Укажите карту или СБП — ребёнок сможет вывести рубли с семейных заданий только на неё.
                        </p>
                        <div className="flex gap-1">
                          <button
                            type="button"
                            disabled={cardBusy === c.id}
                            onClick={() => void approveCard(c.id)}
                            className="flex-1 text-[10px] font-bold rounded-lg bg-green-500/20 text-green-300 py-1"
                          >
                            Указать карту
                          </button>
                          <button
                            type="button"
                            disabled={cardBusy === c.id}
                            onClick={() => void rejectCard(c.id)}
                            className="flex-1 text-[10px] font-bold rounded-lg bg-red-500/20 text-red-300 py-1"
                          >
                            Нет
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
                        Привязать карту ребёнку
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
          + Задание для ребёнка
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
        <h2 className="headline text-h2 font-extrabold text-on-surface">Задание</h2>
        {tasks.length === 0 ? (
          <div className="glass-panel rounded-xl p-md text-center text-sm text-on-surface-variant">
            Заданий пока нет
          </div>
        ) : (
          <div className="space-y-2">
            {tasks.map((t) => {
              const child = children.find((ch) => ch.id === t.child_id)
              return (
                <button
                  key={t.id}
                  type="button"
                  onClick={() => setTaskOpen(t)}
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
                    <p className="text-sm font-bold text-on-surface line-clamp-1">{t.description}</p>
                    <p className="text-[11px] text-on-surface-variant">
                      {child?.first_name ?? 'Ребёнок'} · {t.status === 'completed' ? 'выполнено' : t.status === 'declined' ? 'отказ' : t.response_body || t.response_media_json ? 'ждёт подтверждения' : 'в работе'}
                    </p>
                    {(t.response_body || t.response_media_json) && t.status === 'pending' && (
                      <p className="text-[11px] text-amber-200 font-semibold">Ребёнок отправил выполнение</p>
                    )}
                    {t.status === 'declined' && (
                      <p className="text-[11px] text-red-300 font-semibold">Деньги за задание разморожены</p>
                    )}
                  </div>
                  <div className="shrink-0 text-right space-y-1">
                    <span className="text-secondary font-bold text-sm flex items-center gap-0.5 justify-end">
                      {t.reward_amount} ₽
                    </span>
                    {(t.response_body || t.response_media_json) && t.status === 'pending' && (
                      <button
                        type="button"
                        disabled={confirmingTask === t.id}
                        onClick={(e) => {
                          e.stopPropagation()
                          void confirmTask(t.id)
                        }}
                        className="rounded-lg bg-green-500/20 text-green-300 px-2 py-1 text-[10px] font-bold"
                      >
                        {confirmingTask === t.id ? '...' : 'Принять'}
                      </button>
                    )}
                  </div>
                </button>
              )
            })}
          </div>
        )}
      </section>

      <Modal open={!!taskOpen} onClose={() => setTaskOpen(null)} title="Задание">
        {taskOpen ? (
          (() => {
            const child = children.find((c) => c.id === taskOpen.child_id)
            const childName = [child?.first_name, child?.last_name].filter(Boolean).join(' ') || 'Ребёнок'
            const respMedia = parseFamilyMediaJson(taskOpen.response_media_json)
              .map((u) => mediaSrcForDisplay(u) ?? u)
              .filter((u): u is string => typeof u === 'string' && u.length > 0)

            return (
              <div className="space-y-3">
                <div className="glass-panel rounded-xl p-md space-y-1">
                  <p className="text-xs text-on-surface-variant">Ребёнок</p>
                  <p className="text-sm font-bold text-on-surface">{childName}</p>
                </div>

                <div className="glass-panel rounded-xl p-md space-y-1">
                  <p className="text-xs text-on-surface-variant">Награда</p>
                  <p className="text-sm font-bold text-secondary">{taskOpen.reward_amount} ₽</p>
                  <p className="text-[11px] text-on-surface-variant">
                    Ребёнок дополнительно получит столько же игровых денег.
                  </p>
                </div>

                <div className="glass-panel rounded-xl p-md">
                  <p className="text-xs text-on-surface-variant mb-1">Описание</p>
                  <p className="text-sm text-on-surface whitespace-pre-wrap">{taskOpen.description}</p>
                </div>

                <div className="glass-panel rounded-xl p-md space-y-2">
                  <p className="text-xs text-on-surface-variant">Ответ ребёнка</p>
                  {taskOpen.response_body?.trim() ? (
                    <p className="text-sm text-on-surface whitespace-pre-wrap">{taskOpen.response_body}</p>
                  ) : (
                    <p className="text-sm text-on-surface-variant">Текста нет</p>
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
                    <p className="text-sm text-on-surface-variant">Фото/видео не прикреплено</p>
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
                    Открыть чат
                  </GradientButton>
                )}
              </div>
            )
          })()
        ) : (
          <div />
        )}
      </Modal>

      <Modal open={addOpen} onClose={() => setAddOpen(false)} title="Добавить ребёнка">
        <form onSubmit={addChild} className="space-y-3">
          <div className="flex rounded-lg border border-outline-variant/40 overflow-hidden">
            <button
              type="button"
              className={`flex-1 py-2 text-xs font-bold ${addMode === 'phone' ? 'bg-primary/20 text-primary' : 'text-on-surface-variant'}`}
              onClick={() => setAddMode('phone')}
            >
              По телефону
            </button>
            <button
              type="button"
              className={`flex-1 py-2 text-xs font-bold ${addMode === 'id' ? 'bg-primary/20 text-primary' : 'text-on-surface-variant'}`}
              onClick={() => setAddMode('id')}
            >
              По детскому ID
            </button>
          </div>
          {addMode === 'phone' ? (
            <>
              <p className="text-sm text-on-surface-variant">
                Ребёнок должен быть зарегистрирован. Он подтвердит приглашение в своём кабинете.
              </p>
              <input
                type="tel"
                value={invitePhone}
                onChange={(e) => setInvitePhone(e.target.value)}
                placeholder="+7 999 000 00 00"
                className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-xl px-3 py-3 text-sm"
              />
            </>
          ) : (
            <>
              <p className="text-sm text-on-surface-variant">
                Детский ID вида ND-XXXXXX — показывается ребёнку при регистрации до 14 лет.
              </p>
              <input
                type="text"
                value={inviteChildId}
                onChange={(e) => setInviteChildId(e.target.value.toUpperCase())}
                placeholder="ND-ABC123"
                className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-xl px-3 py-3 text-sm font-mono uppercase"
              />
            </>
          )}
          <div className="space-y-2 pt-2 border-t border-outline-variant/30">
            <p className="text-xs font-bold text-on-surface">Согласия законного представителя</p>
            <label className="flex items-start gap-2 text-xs text-on-surface-variant cursor-pointer">
              <input
                type="checkbox"
                className="mt-0.5 accent-primary"
                checked={parentalConsents.parentalPd}
                onChange={(e) => setParentalConsent('parentalPd', e.target.checked)}
              />
              <span>
                Даю{' '}
                <Link to="/app/legal/parental-consent" className="text-primary underline">
                  согласие на обработку ПДн ребёнка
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
                Принимаю{' '}
                <Link to="/app/legal/public-offer" className="text-primary underline">
                  публичную оферту
                </Link>{' '}
                от имени ребёнка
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
                Ознакомлен с{' '}
                <Link to="/app/legal/listing-rules" className="text-primary underline">
                  правилами объявлений и сделок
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
                Принимаю{' '}
                <Link to="/app/legal/family-rules" className="text-primary underline">
                  правила семейного сервиса
                </Link>
              </span>
            </label>
          </div>
          {inviteMsg && <p className="text-sm text-on-surface-variant">{inviteMsg}</p>}
          <GradientButton
            variant="cta"
            fullWidth
            disabled={inviteBusy || !parentalConsentsRequiredOk(parentalConsents)}
            type="submit"
          >
            {inviteBusy ? 'Отправляем…' : 'Добавить'}
          </GradientButton>
        </form>
      </Modal>

      <Modal open={!!bindChildId} onClose={() => setBindChildId(null)} title="Карта для вывода ребёнка">
        <div className="space-y-3">
          <p className="text-sm text-on-surface-variant leading-snug">
            Вы как законный представитель указываете карту или СБП. Ребёнок сможет вывести только рубли,
            заработанные на семейных заданиях, на этот реквизит. Надлики не выводятся.
          </p>
          <div className="flex gap-2">
            <button
              type="button"
              onClick={() => setBindType('card')}
              className={`flex-1 text-xs font-bold rounded-lg py-2 ${
                bindType === 'card' ? 'bg-primary/30 text-primary' : 'bg-surface-container-high text-on-surface-variant'
              }`}
            >
              Карта
            </button>
            <button
              type="button"
              onClick={() => setBindType('sbp')}
              className={`flex-1 text-xs font-bold rounded-lg py-2 ${
                bindType === 'sbp' ? 'bg-primary/30 text-primary' : 'bg-surface-container-high text-on-surface-variant'
              }`}
            >
              СБП (телефон)
            </button>
          </div>
          <input
            type="text"
            inputMode="numeric"
            value={bindDest}
            onChange={(e) => setBindDest(e.target.value)}
            placeholder={bindType === 'card' ? 'Номер карты' : 'Телефон для СБП'}
            className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-xl px-3 py-3 text-sm"
          />
          {bindError && <p className="text-sm text-red-300">{bindError}</p>}
          <GradientButton
            variant="cta"
            fullWidth
            disabled={!!cardBusy || !bindDest.trim()}
            onClick={() => void submitBindCard()}
          >
            {cardBusy ? 'Сохраняем…' : 'Привязать'}
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}
