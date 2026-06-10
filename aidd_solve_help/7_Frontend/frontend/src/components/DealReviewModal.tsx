import { useEffect, useState } from 'react'
import { Alert, Button, Modal, Text, Textarea } from '@mantine/core'
import { api } from '../auth'

type Props = {
  dealId: string | null
  targetUserId: string | null
  opened: boolean
  onClose: () => void
  onSubmitted?: () => void
}

export function DealReviewModal({ dealId, targetUserId, opened, onClose, onSubmitted }: Props) {
  const [stars, setStars] = useState(5)
  const [text, setText] = useState('')
  const [busy, setBusy] = useState(false)
  const [err, setErr] = useState('')

  useEffect(() => {
    if (!opened) return
    setStars(5)
    setText('')
    setErr('')
  }, [opened, dealId, targetUserId])

  const submit = async () => {
    if (!dealId || !targetUserId) return
    setErr('')
    setBusy(true)
    try {
      await api.post(`/v1/deals/${dealId}/review`, {
        target_user_id: targetUserId,
        stars,
        comment: text.trim() || undefined,
      })
      onSubmitted?.()
      onClose()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось отправить отзыв')
    } finally {
      setBusy(false)
    }
  }

  return (
    <Modal opened={opened} onClose={onClose} title="Оцените контрагента" centered size="md">
      <Text size="sm" c="dimmed" mb="md">
        Сделка завершена. Оцените контрагента — от 1 до 5 звёзд (заказчик может оценить исполнителя, исполнитель — заказчика). Комментарий необязателен.
      </Text>
      {err ? <Alert color="red" mb="sm">{err}</Alert> : null}
      <div style={{ display: 'flex', gap: 6, marginBottom: 12 }} role="group" aria-label="Оценка">
        {[1, 2, 3, 4, 5].map((n) => (
          <button
            key={n}
            type="button"
            onClick={() => setStars(n)}
            style={{
              fontSize: 32,
              lineHeight: 1,
              color: n <= stars ? '#fab005' : '#ced4da',
              background: 'none',
              border: 'none',
              cursor: 'pointer',
              padding: 0,
            }}
            aria-label={`${n} звёзд`}
          >
            ★
          </button>
        ))}
      </div>
      <Textarea
        label="Комментарий (необязательно)"
        minRows={2}
        value={text}
        onChange={(e) => setText(e.currentTarget.value)}
        placeholder="Как прошла сделка?"
      />
      <div style={{ display: 'flex', gap: 8, marginTop: 16, justifyContent: 'flex-end' }}>
        <Button variant="subtle" onClick={onClose} disabled={busy}>
          Позже
        </Button>
        <Button loading={busy} onClick={() => void submit()}>
          Отправить отзыв
        </Button>
      </div>
    </Modal>
  )
}
