import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { accountStatusLabel, adminApi, moderationStatusLabel } from '../../lib/adminApi'
import { GradientButton } from '../../ui/GradientButton'
import { Modal } from '../../ui/Modal'
import { Spinner } from '../../ui/Spinner'

type ListingRow = {
  id: string
  listing_type: 'rental' | 'task'
  title?: string
  listing_status?: string
  moderation_status?: string
}

export default function AdminUserDetail() {
  const { userId } = useParams<{ userId: string }>()
  const [data, setData] = useState<Record<string, unknown> | null>(null)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [suspendOpen, setSuspendOpen] = useState(false)
  const [suspendReason, setSuspendReason] = useState('')

  const load = () => {
    if (!userId) return
    adminApi.getUser(userId).then(setData).catch(() => setData(null))
  }

  useEffect(() => {
    load()
  }, [userId])

  const suspend = async () => {
    if (!userId || !suspendReason.trim()) return
    setBusy(true)
    try {
      await adminApi.suspendUser(userId, suspendReason.trim())
      setSuspendOpen(false)
      setSuspendReason('')
      setMessage('Пользователь заблокирован')
      load()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setBusy(false)
    }
  }

  const reactivate = async () => {
    if (!userId) return
    setBusy(true)
    try {
      await adminApi.reactivateUser(userId)
      setMessage('Пользователь разблокирован')
      load()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setBusy(false)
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

  return (
    <div className="space-y-md">
      <Link to="/app/admin/users" className="text-sm text-primary">
        ← Пользователи
      </Link>

      {message && (
        <p className="text-sm text-on-surface-variant rounded-lg bg-surface-container-high px-3 py-2">{message}</p>
      )}

      <div className="glass-panel rounded-xl p-md space-y-2 text-sm">
        <p>
          <span className="text-on-surface-variant">Имя: </span>
          {String(data.display_name ?? '')}
        </p>
        <p>
          <span className="text-on-surface-variant">Телефон: </span>
          {String(data.phone ?? '')}
        </p>
        <p>
          <span className="text-on-surface-variant">Email: </span>
          {String(data.email ?? '')}
        </p>
        <p>
          <span className="text-on-surface-variant">Роль: </span>
          {String(data.role ?? '')}
        </p>
        <p>
          <span className="text-on-surface-variant">Статус аккаунта: </span>
          {accountStatusLabel(accountStatus)}
        </p>
        <p>
          <span className="text-on-surface-variant">Верификация: </span>
          {String(data.verification_status ?? '')} (ур. {String(data.verification_level ?? '')})
        </p>
        <p>
          <span className="text-on-surface-variant">Баланс: </span>
          {String(data.balance_rub ?? '0')} ₽
        </p>
        <p>
          <span className="text-on-surface-variant">Регистрация: </span>
          {String(data.registered_at ?? '')}
        </p>

        <div className="flex flex-wrap gap-2 pt-2">
          {accountStatus === 'suspended' ? (
            <GradientButton type="button" disabled={busy} onClick={() => void reactivate()}>
              Разблокировать
            </GradientButton>
          ) : accountStatus === 'active' && data.role !== 'ADMIN' && data.role !== 'CEO' ? (
            <button
              type="button"
              className="px-4 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm font-semibold"
              onClick={() => setSuspendOpen(true)}
            >
              Заблокировать
            </button>
          ) : null}
        </div>
      </div>

      <h3 className="headline text-lg font-bold">Объявления</h3>
      <div className="glass-panel rounded-xl divide-y divide-outline-variant/20">
        {listings.length === 0 ? (
          <p className="p-4 text-sm text-on-surface-variant">Нет объявлений</p>
        ) : (
          listings.map((l) => (
            <Link
              key={l.id}
              to={`/app/admin/listings/${l.listing_type}/${l.id}`}
              className="block px-4 py-3 hover:bg-surface-container-high text-sm"
            >
              {l.listing_type === 'rental' ? 'Аренда' : 'Задание'} · {l.title} ·{' '}
              {moderationStatusLabel(l.moderation_status)} · {l.listing_status}
            </Link>
          ))
        )}
      </div>

      <h3 className="headline text-lg font-bold">Сделки</h3>
      <div className="glass-panel rounded-xl divide-y divide-outline-variant/20">
        {deals.length === 0 ? (
          <p className="p-4 text-sm text-on-surface-variant">Нет сделок</p>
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

      <Modal open={suspendOpen} onClose={() => setSuspendOpen(false)} title="Блокировка пользователя">
        <textarea
          className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm text-on-surface min-h-[100px]"
          value={suspendReason}
          onChange={(e) => setSuspendReason(e.target.value)}
          placeholder="Причина блокировки"
        />
        <div className="mt-3 flex justify-end">
          <GradientButton type="button" disabled={busy || !suspendReason.trim()} onClick={() => void suspend()}>
            Заблокировать
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}
