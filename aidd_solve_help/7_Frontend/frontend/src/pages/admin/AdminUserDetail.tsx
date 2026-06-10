import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { adminApi } from '../../lib/adminApi'
import { Spinner } from '../../ui/Spinner'

export default function AdminUserDetail() {
  const { userId } = useParams<{ userId: string }>()
  const [data, setData] = useState<Record<string, unknown> | null>(null)

  useEffect(() => {
    if (!userId) return
    adminApi.getUser(userId).then(setData).catch(() => setData(null))
  }, [userId])

  if (!data) {
    return (
      <div className="flex justify-center py-8">
        <Spinner />
      </div>
    )
  }

  const deals = (data.deals as Array<Record<string, string>>) ?? []

  return (
    <div className="space-y-md">
      <Link to="/app/admin/users" className="text-sm text-primary">
        ← Пользователи
      </Link>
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
    </div>
  )
}
