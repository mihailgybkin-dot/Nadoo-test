import { Anchor } from '@mantine/core'
import { useNavigate } from 'react-router-dom'
import { api } from '../auth'
import { useState } from 'react'

export const SUPPORT_EMAIL = 'nadoohelp@mail.ru'
export const SUPPORT_MAILTO = `mailto:${SUPPORT_EMAIL}`

type TaskSupportLinksProps = {
  hint?: string
  compact?: boolean
  fullWidthButton?: boolean
  /** If set, summon support into this chat */
  chatId?: string
  /** Prefer deal chat when set (opens/creates chat for deal then summons) */
  dealId?: string
  rentalListingId?: string
  taskListingId?: string
  responderId?: string
}

/**
 * Кнопка «в поддержку» — чат на платформе; email только как крайний канал.
 */
export function TaskSupportLinks({
  compact,
  fullWidthButton = true,
  chatId,
  dealId,
  rentalListingId,
  taskListingId,
  responderId,
}: TaskSupportLinksProps) {
  const navigate = useNavigate()
  const [busy, setBusy] = useState(false)
  const [err, setErr] = useState('')

  const resolveChatId = async (): Promise<string | null> => {
    if (chatId) return chatId
    if (rentalListingId) {
      const chat = await api.post<{ id?: string }>('/v1/chats', { rental_listing_id: rentalListingId })
      return chat?.id ?? null
    }
    if (taskListingId) {
      const body: Record<string, string> = { task_listing_id: taskListingId }
      if (responderId) body.responder_id = responderId
      const chat = await api.post<{ id?: string }>('/v1/chats', body)
      return chat?.id ?? null
    }
    const chat = await api.post<{ id?: string }>('/v1/chats', { support_chat: true })
    return chat?.id ?? null
  }

  const openSupport = async () => {
    setErr('')
    setBusy(true)
    try {
      const id = await resolveChatId()
      if (!id) {
        setErr('Не удалось открыть чат поддержки')
        return
      }
      await api.post(
        `/v1/chats/${id}/summon-support`,
        dealId ? { deal_id: dealId } : {},
      )
      navigate(`/app/chats/${id}`)
    } catch {
      setErr('Не удалось связаться с поддержкой')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className={`flex flex-col ${compact ? 'gap-1' : 'gap-2'}`}>
      <button
        type="button"
        disabled={busy}
        className={`${fullWidthButton ? 'w-full ' : ''}rounded-card px-4 py-2.5 font-bold text-sm border border-secondary/50 text-secondary disabled:opacity-50`}
        onClick={() => void openSupport()}
      >
        {busy ? '...' : dealId || chatId ? 'Позвать поддержку' : 'Написать в поддержку'}
      </button>
      {err ? <p className="text-xs text-red-300">{err}</p> : null}
      <p className="text-xs text-on-surface-variant">
        Если чат недоступен:{' '}
        <Anchor href={SUPPORT_MAILTO} size="xs" fw={600}>
          {SUPPORT_EMAIL}
        </Anchor>
      </p>
    </div>
  )
}
