import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { adminApi } from '../../lib/adminApi'
import { Spinner } from '../../ui/Spinner'

type DealRow = {
  id: string
  deal_type?: string
  status?: string
  total_amount?: string
  started_at?: string
}

export default function AdminDeals() {
  const [status, setStatus] = useState('')
  const [dealType, setDealType] = useState('')
  const [page, setPage] = useState(0)
  const [items, setItems] = useState<DealRow[]>([])
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    setLoading(true)
    adminApi
      .listDeals(status, dealType, page)
      .then((res) => {
        setItems(res.items as unknown as DealRow[])
        setTotal(res.total)
      })
      .finally(() => setLoading(false))
  }, [status, dealType, page])

  return (
    <div className="space-y-md">
      <div className="flex flex-wrap gap-2">
        <select
          value={status}
          onChange={(e) => {
            setPage(0)
            setStatus(e.target.value)
          }}
          className="rounded-lg border border-outline-variant/40 bg-surface-container-high px-3 py-2 text-sm"
        >
          <option value="">Все статусы</option>
          <option value="active">active</option>
          <option value="draft">draft</option>
          <option value="pending_payment">pending_payment</option>
          <option value="completed">completed</option>
          <option value="cancelled">cancelled</option>
        </select>
        <select
          value={dealType}
          onChange={(e) => {
            setPage(0)
            setDealType(e.target.value)
          }}
          className="rounded-lg border border-outline-variant/40 bg-surface-container-high px-3 py-2 text-sm"
        >
          <option value="">Все типы</option>
          <option value="rental">rental</option>
          <option value="task">task</option>
        </select>
      </div>
      {loading ? (
        <div className="flex justify-center py-8">
          <Spinner />
        </div>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((d) => (
            <Link
              key={d.id}
              to={`/app/admin/deals/${d.id}`}
              className="block px-4 py-3 hover:bg-surface-container-high"
            >
              <p className="font-semibold text-on-surface">
                {d.deal_type} · {d.status}
              </p>
              <p className="text-xs text-on-surface-variant">
                {d.total_amount} ₽ · {d.started_at}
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
        <span className="text-on-surface-variant">{page + 1}</span>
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
