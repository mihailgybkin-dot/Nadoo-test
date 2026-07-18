import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { accountStatusLabel, adminApi } from '../../lib/adminApi'
import { Spinner } from '../../ui/Spinner'

type UserRow = {
  id: string
  display_name?: string
  phone?: string
  registered_at?: string
  verification_level?: number
  balance_rub?: string
  role?: string
  account_status?: string
}

export default function AdminUsers() {
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const [items, setItems] = useState<UserRow[]>([])
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    setLoading(true)
    adminApi
      .listUsers(query, page)
      .then((res) => {
        setItems(res.items as unknown as UserRow[])
        setTotal(res.total)
      })
      .finally(() => setLoading(false))
  }, [query, page])

  return (
    <div className="space-y-md">
      <input
        type="search"
        placeholder="Телефон, имя, email или UUID"
        value={query}
        onChange={(e) => {
          setPage(0)
          setQuery(e.target.value)
        }}
        className="w-full rounded-xl border border-outline-variant/40 bg-surface-container-high px-4 py-2.5 text-sm text-on-surface"
      />
      {loading ? (
        <div className="flex justify-center py-8">
          <Spinner />
        </div>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((u) => (
            <Link
              key={u.id}
              to={`/app/admin/users/${u.id}`}
              className="block px-4 py-3 hover:bg-surface-container-high"
            >
              <p className="font-semibold text-on-surface">{u.display_name || u.id}</p>
              <p className="text-xs text-on-surface-variant">{u.phone}</p>
              <p className="text-xs text-on-surface-variant">
                Ур. {u.verification_level ?? 1} · {u.balance_rub} ₽ · {u.role} ·{' '}
                {accountStatusLabel(u.account_status)}
              </p>
            </Link>
          ))}
        </div>
      )}
      <div className="flex items-center justify-between text-sm">
        <button
          type="button"
          disabled={page <= 0}
          className="text-primary disabled:opacity-40"
          onClick={() => setPage((p) => p - 1)}
        >
          Назад
        </button>
        <span className="text-on-surface-variant">
          {page + 1} / {Math.max(1, Math.ceil(total / 20))}
        </span>
        <button
          type="button"
          disabled={(page + 1) * 20 >= total}
          className="text-primary disabled:opacity-40"
          onClick={() => setPage((p) => p + 1)}
        >
          Далее
        </button>
      </div>
    </div>
  )
}
