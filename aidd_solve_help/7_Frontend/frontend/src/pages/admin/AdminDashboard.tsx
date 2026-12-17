import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { adminApi, type AdminDashboard } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { useStaffAuthOptional } from '../../staff/StaffAuthContext'
import { Icon } from '../../ui/Icon'
import { Spinner } from '../../ui/Spinner'

type QueueCard = {
  section: string
  title: string
  meta: string
  count: number | undefined
  path: string
  tone: 'warn' | 'info' | 'ok'
}

export default function AdminDashboardPage() {
  const staff = useStaffAuthOptional()
  const [data, setData] = useState<AdminDashboard | null>(null)
  const [inboxOpen, setInboxOpen] = useState<number | null>(null)
  const [error, setError] = useState('')
  const [resetBusy, setResetBusy] = useState(false)
  const [resetMsg, setResetMsg] = useState('')

  const canOpen = (section: string) => (staff ? staff.hasSection(section) : true)
  const canResetMetrics = staff?.me?.role === 'OWNER' || staff?.me?.role === 'TECH_COFOUNDER'

  const load = useCallback(() => {
    adminApi
      .getDashboard()
      .then(setData)
      .catch((e: Error) => setError(e.message))
    if (canOpen('inbox')) {
      adminApi
        .getInboxOpenCount()
        .then((r) => setInboxOpen(Number(r.open_count ?? 0)))
        .catch(() => setInboxOpen(null))
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  useEffect(() => {
    load()
  }, [load])

  const onResetMetrics = async () => {
    if (!canResetMetrics || resetBusy) return
    if (!window.confirm('Обнулить отображаемый оборот и комиссию с этого момента? Проводки в ledger не удаляются.')) {
      return
    }
    setResetBusy(true)
    setResetMsg('')
    try {
      const r = await adminApi.resetMetrics()
      setResetMsg('Счётчики обнулены с ' + (r.metrics_cutoff_at ?? 'сейчас'))
      load()
    } catch (e) {
      setResetMsg(e instanceof Error ? e.message : 'Не удалось сбросить')
    } finally {
      setResetBusy(false)
    }
  }

  if (error) {
    return (
      <div className="rounded-xl border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">{error}</div>
    )
  }

  if (!data) {
    return (
      <div className="flex justify-center py-12">
        <Spinner size="lg" />
      </div>
    )
  }

  const queues = (
    [
      {
        section: 'verification',
        title: 'Верификация',
        meta: 'очередь',
        count: data.verification_pending_count,
        path: '/verification',
        tone: 'warn',
      },
      {
        section: 'listings',
        title: 'Объявления',
        meta: 'на модерации',
        count: data.listings_pending_count,
        path: '/listings?status=pending',
        tone: 'warn',
      },
      {
        section: 'payouts',
        title: 'Выплаты',
        meta: 'ожидают',
        count: data.payouts_pending_count,
        path: '/payouts',
        tone: 'warn',
      },
      {
        section: 'inbox',
        title: 'Обращения',
        meta: 'открыты',
        count: inboxOpen ?? undefined,
        path: '/inbox',
        tone: 'info',
      },
    ] as QueueCard[]
  ).filter((q) => canOpen(q.section) && q.count != null)

  const summary = [
    { label: 'Пользователи', hint: 'учёт', value: data.users_count },
    { label: 'Активные сделки', hint: 'в работе', value: data.deals_active_count },
    {
      label: 'Оборот',
      hint: data.metrics_cutoff_at ? 'с cutoff' : 'всего',
      value: data.total_turnover,
    },
    {
      label: 'Комиссия',
      hint: data.metrics_cutoff_at ? 'с cutoff' : 'площадки',
      value: data.total_platform_commission,
    },
  ].filter((s) => s.value != null)

  const actions = [
    canOpen('verification') &&
      Number(data.verification_pending_count ?? 0) > 0 && {
        cat: 'Верификация',
        text: 'Документ ждёт проверки',
        path: '/verification',
      },
    canOpen('listings') &&
      Number(data.listings_pending_count ?? 0) > 0 && {
        cat: 'Объявление',
        text: 'Публикация на модерации',
        path: '/listings?status=pending',
      },
    canOpen('payouts') &&
      Number(data.payouts_pending_count ?? 0) > 0 && {
        cat: 'Выплата',
        text: 'Заявка на вывод',
        path: '/payouts',
      },
    canOpen('inbox') &&
      Number(inboxOpen ?? 0) > 0 && {
        cat: 'Обращение',
        text: 'Вопрос в поддержку',
        path: '/inbox',
      },
    canOpen('deals') &&
      Number(data.deals_active_count ?? 0) > 0 && {
        cat: 'Сделка',
        text: 'Активные сделки в работе',
        path: '/deals?status=active',
      },
  ].filter(Boolean) as Array<{ cat: string; text: string; path: string }>

  return (
    <div>
      <p className="staff-page-lead">Что ждёт решения прямо сейчас</p>

      {queues.length > 0 && (
        <div className="staff-queue-grid">
          {queues.map((q) => (
            <Link key={q.path} to={adminPath(q.path)} className="staff-queue-card">
              <span className={`staff-queue-card__dot staff-queue-card__dot--${q.tone}`} />
              <div className="staff-queue-card__body">
                <div className="staff-queue-card__title">{q.title}</div>
                <div className="staff-queue-card__meta">{q.meta}</div>
              </div>
              <div className="staff-queue-card__count">{Number(q.count).toLocaleString('ru-RU')}</div>
              <Icon name="arrow_forward" size={18} className="staff-queue-card__go" />
            </Link>
          ))}
        </div>
      )}

      {summary.length > 0 && (
        <>
          <div className="staff-section-head">
            <h2 className="staff-section-title">Сводка площадки</h2>
            {canResetMetrics && (
              <button
                type="button"
                className="staff-btn staff-btn--ghost"
                disabled={resetBusy}
                onClick={() => void onResetMetrics()}
              >
                {resetBusy ? 'Сбрасываем…' : 'Обнулить оборот'}
              </button>
            )}
          </div>
          {resetMsg && <p className="mb-3 text-sm text-on-surface-variant">{resetMsg}</p>}
          <div className="staff-summary-grid">
            {summary.map((s) => (
              <div key={s.label} className="staff-summary-card">
                <div className="staff-summary-card__value">{Number(s.value).toLocaleString('ru-RU')}</div>
                <div className="staff-summary-card__label">{s.label}</div>
                <div className="staff-summary-card__hint">{s.hint}</div>
              </div>
            ))}
          </div>
        </>
      )}

      {actions.length > 0 && (
        <>
          <h2 className="staff-section-title">Сейчас в работе</h2>
          <div className="staff-action-list">
            {actions.map((a) => (
              <Link key={a.path + a.cat} to={adminPath(a.path)} className="staff-action-row">
                <span className="staff-action-row__cat">{a.cat}</span>
                <span className="staff-action-row__text">{a.text}</span>
                <span className="staff-action-row__open">Открыть</span>
              </Link>
            ))}
          </div>
        </>
      )}
    </div>
  )
}
