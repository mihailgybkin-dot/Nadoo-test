import { useEffect, useMemo, useState } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { Alert, Box, Button, Center, Checkbox, Group, Paper, Stack, Switch, Text } from '@mantine/core'
import { api } from '../auth'

type Task = { id: string; description: string }
type Rental = { id: string; title: string; price_per_period: number; description?: string }
type Deal = { id: string }

const NAMES = ['Иван', 'Егор', 'Алексей', 'Дмитрий', 'Андрей', 'Никита', 'Максим', 'Сергей']

function responderName(id: string) {
  let acc = 0
  for (let i = 0; i < id.length; i += 1) acc += id.charCodeAt(i)
  return NAMES[acc % NAMES.length]
}

// Блок 5.1: keyword-matching
const TOOL_KEYWORDS: Record<string, string[]> = {
  tools: ['перфор', 'дрель', 'шуруп', 'болгарк', 'пила', 'лестниц', 'стремянк', 'молот', 'рулетк', 'уровен'],
  car: ['авто', 'машин', 'автомобил', 'водител', 'такси'],
  baby: ['коляск', 'кроватк', 'манеж'],
  medical: ['костыл', 'кресл', 'ходунк'],
}

function matchRentals(taskDesc: string, rentals: Rental[]): Rental[] {
  const descLower = taskDesc.toLowerCase()
  const allKeywords = Object.values(TOOL_KEYWORDS).flat()
  const scored = rentals.map((r) => {
    let score = 0
    allKeywords.forEach((kw) => {
      if (descLower.includes(kw) && r.title.toLowerCase().includes(kw)) score += 2
      else if (descLower.includes(kw)) score += 0.5
    })
    return { ...r, score }
  })
  return scored.sort((a, b) => b.score - a.score)
}

function parseTaskCategory(description: string): string {
  const match = description.match(/\nКатегория: (\w+)/)
  return match?.[1] ?? 'other'
}

const CATEGORY_BG: Record<string, string> = {
  tools: 'linear-gradient(135deg, #fff3bf, #ffd43b)',
  car: 'linear-gradient(135deg, #e7f5ff, #74c0fc)',
  baby: 'linear-gradient(135deg, #f0fff4, #69db7c)',
  medical: 'linear-gradient(135deg, #e8f5e9, #a5d6a7)',
  other: 'linear-gradient(135deg, #f1f3f5, #ced4da)',
}

function getRentalEmoji(description?: string, title?: string): string {
  if (!description && !title) return '🛠️'
  const text = ((description ?? '') + (title ?? '')).toLowerCase()
  if (TOOL_KEYWORDS.car?.some((kw) => text.includes(kw))) return '🚗'
  if (TOOL_KEYWORDS.baby?.some((kw) => text.includes(kw))) return '👶'
  if (TOOL_KEYWORDS.medical?.some((kw) => text.includes(kw))) return '🩺'
  return '🔧'
}

export default function TaskExecutorConfirm() {
  const { t } = useTranslation()
  const { id, executorId } = useParams<{ id: string; executorId: string }>()
  const navigate = useNavigate()
  const [task, setTask] = useState<Task | null>(null)
  const [rentals, setRentals] = useState<Rental[]>([])
  const [needTool, setNeedTool] = useState(true)
  const [selectedRental, setSelectedRental] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [executorIdentityOk, setExecutorIdentityOk] = useState(false)

  useEffect(() => {
    if (!id) return
    Promise.all([
      api.get<Task>(`/v1/task-listings/${id}`),
      api.get<Rental[]>('/v1/rental-listings?lat_min=35&lat_max=82&lon_min=19&lon_max=180'),
    ])
      .then(([taskData, rentalsData]) => {
        setTask(taskData)
        setRentals(rentalsData ?? [])
      })
      .catch((e) => setError(e instanceof Error ? e.message : t('task.loadFail')))
  }, [id, t])

  const name = useMemo(() => responderName(executorId ?? ''), [executorId])

  // Блок 5.1: отсортировать по совпадению ключевых слов
  const sortedRentals = useMemo(() => {
    if (!task) return rentals
    return matchRentals(task.description, rentals).slice(0, 5)
  }, [task, rentals])

  const hasMatches = useMemo(() => {
    if (!task) return false
    const descLower = task.description.toLowerCase()
    return Object.values(TOOL_KEYWORDS).flat().some((kw) => descLower.includes(kw))
  }, [task])

  // Блок 5.3: категория 'driver'
  const taskCategory = task ? parseTaskCategory(task.description) : 'other'
  const isDriverTask = taskCategory === 'driver'

  const confirm = async () => {
    if (!id || !executorId) return
    if (!executorIdentityOk) {
      setError(t('task.confirmIdentityRequired'))
      return
    }
    setSaving(true)
    setError('')
    try {
      const taskDeal = await api.post<{ id?: string }>('/v1/deals/task-selection', {
        listing_id: id,
        executor_id: executorId,
      })
      if (needTool && selectedRental) {
        const agreed = window.confirm(
          'Первые 10 минут после оплаты можно отменить без выплаты арендодателю. Позже, если не доехать, 50% периода уйдёт ему. Сбор за платёж не возвращается. Продолжить?',
        )
        if (!agreed) {
          setSaving(false)
          return
        }
        await api.post<Deal>('/v1/deals', {
          deal_type: 'rental',
          listing_id: selectedRental,
          cancel_terms_accepted: true,
        })
      }
      let dealId: string | undefined = taskDeal?.id?.trim()
      if (!dealId && id) {
        const deals = await api.get<Array<{ id?: string; task_listing_id?: string }>>('/v1/deals')
        const row = (deals ?? []).find(
          (d) =>
            d.task_listing_id &&
            d.task_listing_id.trim().toLowerCase() === id.trim().toLowerCase(),
        )
        dealId = row?.id?.trim() ?? undefined
      }
      if (dealId) navigate(`/app/deals/${dealId}`, { replace: true })
      else if (id) navigate(`/app/tasks/${id}`, { replace: true })
    } catch (e) {
      setError(e instanceof Error ? e.message : t('task.confirmFail'))
    } finally {
      setSaving(false)
    }
  }

  if (!task) return <Center py="xl">{t('common.loading')}</Center>

  return (
    <Box style={{ minHeight: 'calc(100dvh - 52px - 62px)', background: '#eef1f4', padding: '16px 12px 24px' }}>
      <Box maw={420} mx="auto" style={{ background: '#fff', borderRadius: 22, boxShadow: '0 8px 24px rgba(0,0,0,0.08)' }}>
        <Group px="md" pt="md" justify="space-between">
          <Group gap="xs">
            <Button variant="subtle" color="gray" px={6} onClick={() => navigate(`/app/tasks/${id}`)}>←</Button>
            <Text fw={700}>{t('task.selectedNamed', { name })}</Text>
          </Group>
        </Group>

        <Box px="md" pb="md">
          <Paper p="md" radius="md" withBorder>
            <Stack gap="md">
              <Text size="sm">{t('task.willBeExecutor', { name })}</Text>
              <Text fw={600}>{t('task.needTool')}</Text>
              <Switch
                checked={needTool}
                onChange={(e) => setNeedTool(e.currentTarget.checked)}
                onLabel={t('common.yes')}
                offLabel={t('common.no')}
              />

              {needTool && (
                <Stack gap="xs">
                  {/* Блок 5.3: если категория 'driver' */}
                  {isDriverTask ? (
                    <Box
                      style={{
                        background: 'linear-gradient(135deg, #e7f5ff, #74c0fc)',
                        borderRadius: 12,
                        padding: 16,
                      }}
                    >
                      <Text size="lg" mb={4}>{t('task.driverOwnCar')}</Text>
                      <Text size="sm" c="dark" mb={12}>
                        {t('task.driverCarHint')}
                      </Text>
                      <Button
                        variant="white"
                        size="sm"
                        onClick={() => navigate(`/app/chats`)}
                      >
                        {t('task.writeChat')}
                      </Button>
                    </Box>
                  ) : (
                    <>
                      {/* Блок 5.2: заголовок по совпадению */}
                      <Text fw={600}>
                        {hasMatches ? t('task.matchingTools') : t('task.availableRentals')}
                      </Text>
                      {sortedRentals.map((r) => {
                        const rentalCat = r.description ? parseTaskCategory(r.description) : 'other'
                        const bg = CATEGORY_BG[rentalCat] ?? CATEGORY_BG.other
                        const emoji = getRentalEmoji(r.description, r.title)
                        return (
                          <Paper
                            key={r.id}
                            p="sm"
                            radius="md"
                            withBorder
                            onClick={() => setSelectedRental(r.id)}
                            style={{
                              cursor: 'pointer',
                              borderColor: selectedRental === r.id ? '#2f9e44' : undefined,
                              background: selectedRental === r.id ? '#ebfbee' : 'white',
                            }}
                          >
                            <Group justify="space-between" wrap="nowrap">
                              <Group gap="sm" wrap="nowrap">
                                <Box
                                  style={{
                                    width: 36,
                                    height: 36,
                                    borderRadius: 8,
                                    background: bg,
                                    display: 'flex',
                                    alignItems: 'center',
                                    justifyContent: 'center',
                                    fontSize: 18,
                                    flexShrink: 0,
                                  }}
                                >
                                  {emoji}
                                </Box>
                                <Text size="sm" fw={600} lineClamp={1}>{r.title}</Text>
                              </Group>
                              <Text size="sm" fw={700} style={{ flexShrink: 0 }}>
                                {r.price_per_period.toLocaleString('ru-RU')} ₽
                              </Text>
                            </Group>
                          </Paper>
                        )
                      })}
                    </>
                  )}
                </Stack>
              )}

              {error && <Alert color="red" title={t('deal.errorTitle')}>{error}</Alert>}
              <Checkbox
                checked={executorIdentityOk}
                onChange={(e) => setExecutorIdentityOk(e.currentTarget.checked)}
                label={t('task.confirmIdentity')}
              />
              <Button color="green" fullWidth onClick={confirm} loading={saving} disabled={!executorIdentityOk}>
                {t('task.confirmBtn')}
              </Button>
              <Text size="xs" c="dimmed" ta="center">
                {t('task.taskPrefix', { title: task.description.split('\n')[0] })}
              </Text>
            </Stack>
          </Paper>
        </Box>
      </Box>
    </Box>
  )
}
