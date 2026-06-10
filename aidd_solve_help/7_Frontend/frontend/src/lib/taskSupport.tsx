import { Anchor, Button, Stack, Text } from '@mantine/core'

/** Ссылка на поддержку по спорам по заданиям (Telegram). */
export const TASK_SUPPORT_TELEGRAM_URL = 'https://t.me/mikhail_gubkin'
export const TASK_SUPPORT_TELEGRAM_HANDLE = '@mikhail_gubkin'

type TaskSupportLinksProps = {
  /** Пояснение под заголовком (например, при ожидании подтверждения заказчиком). */
  hint?: string
  /** Уменьшенные отступы и шрифт (карточки в списках). */
  compact?: boolean
  /** Ширина кнопки на всю строку (по умолчанию true). */
  fullWidthButton?: boolean
}

/**
 * Кнопка «в поддержку» и ссылка на Telegram — для экранов задания/сделки.
 */
export function TaskSupportLinks({ hint, compact, fullWidthButton = true }: TaskSupportLinksProps) {
  return (
    <Stack gap={compact ? 4 : 6}>
      <Text fw={600} size={compact ? 'xs' : 'sm'} c="dimmed">
        Нужна помощь по сделке?
      </Text>
      {hint ? (
        <Text size="xs" c="dimmed" style={{ lineHeight: 1.45 }}>
          {hint}
        </Text>
      ) : null}
      <Button
        component="a"
        href={TASK_SUPPORT_TELEGRAM_URL}
        target="_blank"
        rel="noopener noreferrer"
        variant="light"
        color="gray"
        size={compact ? 'xs' : 'sm'}
        fullWidth={fullWidthButton}
      >
        Написать в поддержку
      </Button>
      <Text size="xs" c="dimmed">
        Telegram:{' '}
        <Anchor href={TASK_SUPPORT_TELEGRAM_URL} target="_blank" rel="noopener noreferrer" size="xs" fw={600}>
          {TASK_SUPPORT_TELEGRAM_HANDLE}
        </Anchor>
      </Text>
    </Stack>
  )
}
