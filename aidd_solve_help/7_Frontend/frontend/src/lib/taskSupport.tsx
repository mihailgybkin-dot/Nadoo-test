import { Anchor, Button, Stack, Text } from '@mantine/core'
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
  hint,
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
    <Stack gap={compact ? 4 : 6}>
      <Text fw={600} size={compact ? 'xs' : 'sm'} c="dimmed">
        Нужна помощь?
      </Text>
      {hint ? (
        <Text size="xs" c="dimmed" style={{ lineHeight: 1.45 }}>
          {hint}
        </Text>
      ) : (
        <Text size="xs" c="dimmed" style={{ lineHeight: 1.45 }}>
          Споры и вопросы — только в чате на платформе. Поддержка подключается здесь.
        </Text>
      )}
      <Button
        variant="light"
        color="gray"
        size={compact ? 'xs' : 'sm'}
        fullWidth={fullWidthButton}
        loading={busy}
        onClick={() => void openSupport()}
      >
        {dealId || chatId ? 'Позвать поддержку' : 'Написать в поддержку'}
      </Button>
      {err ? (
        <Text size="xs" c="red">
          {err}
        </Text>
      ) : null}
      <Text size="xs" c="dimmed">
        Если чат недоступен:{' '}
        <Anchor href={SUPPORT_MAILTO} size="xs" fw={600}>
          {SUPPORT_EMAIL}
        </Anchor>
      </Text>
    </Stack>
  )
}
