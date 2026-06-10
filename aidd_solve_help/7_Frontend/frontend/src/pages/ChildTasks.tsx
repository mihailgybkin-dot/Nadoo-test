import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import {
  Title,
  Textarea,
  TextInput,
  Button,
  Paper,
  Stack,
  Alert,
  Badge,
  Group,
  Text,
  Divider,
  Loader,
  Center,
  Tabs,
  Select,
  Avatar,
  Box,
} from '@mantine/core'
import { api } from '../auth'
import { mediaSrcForDisplay } from '../lib/rentalPreviewUrl'
import { ensureWalletBalanceAtLeast } from '../lib/walletGuard'

type ChildTask = {
  id: string
  parent_id: string
  child_id: string
  description: string
  reward_amount: number
  status: string
  response_body?: string
  response_voice_url?: string
  task_media_json?: string
  response_media_json?: string
  created_at?: string
  completed_at?: string
}

function parseFamilyMediaJson(json?: string): string[] {
  if (!json?.trim()) return []
  try {
    const v = JSON.parse(json) as unknown
    return Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string' && x.length > 0) : []
  } catch {
    return []
  }
}

function hasFamilyResponse(t: ChildTask): boolean {
  return !!(t.response_body?.trim() || parseFamilyMediaJson(t.response_media_json).length)
}

function isProbablyVideoUrl(url: string): boolean {
  const u = url.split('?')[0]?.toLowerCase() ?? ''
  return /\.(mp4|webm|mov|mkv)$/.test(u)
}

type Child = {
  id: string
  first_name: string
  last_name: string
  date_of_birth: string | null
  age: number | null
}

type FamilyInvite = {
  id: string
  parent_id: string
  child_id: string
  status: string
  created_at: string
  parent_display_name?: string
}

const STATUS_LABELS: Record<string, string> = {
  pending: 'Ожидает',
  completed: 'Выполнено',
}

const STATUS_COLORS: Record<string, string> = {
  pending: 'yellow',
  completed: 'green',
}

function calcAge(dob: string | null): number | null {
  if (!dob) return null
  const birth = new Date(dob)
  const now = new Date()
  let age = now.getFullYear() - birth.getFullYear()
  const m = now.getMonth() - birth.getMonth()
  if (m < 0 || (m === 0 && now.getDate() < birth.getDate())) age--
  return age
}

function ChildCard({ child, onCreateTask }: { child: Child; onCreateTask: (childId: string) => void }) {
  const age = child.age ?? calcAge(child.date_of_birth)
  const name = [child.first_name, child.last_name].filter(Boolean).join(' ') || 'Без имени'
  return (
    <Paper p="md" radius="md" withBorder>
      <Group justify="space-between" align="center">
        <Group gap="sm">
          <Avatar radius="xl" color="blue" size={44}>
            {(child.first_name?.[0] ?? '?').toUpperCase()}
          </Avatar>
          <Box>
            <Text fw={600}>{name}</Text>
            <Text size="sm" c="dimmed">
              {age !== null ? `${age} лет` : 'Возраст не указан'}
              {child.date_of_birth ? ` · ${new Date(child.date_of_birth).toLocaleDateString('ru-RU')}` : ''}
            </Text>
          </Box>
        </Group>
        <Button size="xs" variant="light" onClick={() => onCreateTask(child.id)}>
          + Задание
        </Button>
      </Group>
    </Paper>
  )
}

export default function ChildTasks() {
  const navigate = useNavigate()
  const [meId, setMeId] = useState<string | null>(null)
  const [meParentId, setMeParentId] = useState<string | null>(null)
  const [familyChatBusy, setFamilyChatBusy] = useState(false)
  const [tasks, setTasks] = useState<ChildTask[]>([])
  const [children, setChildren] = useState<Child[]>([])
  const [loading, setLoading] = useState(true)
  const [childrenLoading, setChildrenLoading] = useState(true)
  const [error, setError] = useState('')

  // Форма создания задания (роль родителя)
  const [description, setDescription] = useState('')
  /** Строка, чтобы можно было полностью очистить поле (не залипать на 0). */
  const [rewardAmountStr, setRewardAmountStr] = useState<string>('100')
  const [childId, setChildId] = useState<string | null>(null)
  const [manualChildId, setManualChildId] = useState('')
  const [createMsg, setCreateMsg] = useState('')
  const [createOk, setCreateOk] = useState(false)
  const [creating, setCreating] = useState(false)

  // Привязка ребёнка по телефону (ребёнок подтверждает отдельно)
  const [linkPhone, setLinkPhone] = useState('+7')
  const [linking, setLinking] = useState(false)
  const [linkMsg, setLinkMsg] = useState('')
  const [linkOk, setLinkOk] = useState(false)
  const [incoming, setIncoming] = useState<FamilyInvite[]>([])
  const [inviteBusy, setInviteBusy] = useState<string | null>(null)

  // Ответ ребёнка
  const [responseText, setResponseText] = useState<Record<string, string>>({})
  const [responseMediaByTask, setResponseMediaByTask] = useState<Record<string, string[]>>({})
  const [uploadingMediaFor, setUploadingMediaFor] = useState<string | null>(null)
  const [responding, setResponding] = useState<string | null>(null)

  // Подтверждение родителя
  const [confirming, setConfirming] = useState<string | null>(null)

  // Вкладка создания — предустановленный childId из кнопки «+ Задание»
  const [activeTab, setActiveTab] = useState<string | null>('tasks')

  const loadTasks = async () => {
    setLoading(true)
    setError('')
    try {
      const data = await api.get<ChildTask[]>('/v1/child-tasks')
      setTasks(data ?? [])
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Ошибка загрузки')
    } finally {
      setLoading(false)
    }
  }

  const loadChildren = async () => {
    setChildrenLoading(true)
    try {
      const [data, inc] = await Promise.all([
        api.get<Child[]>('/v1/family/children'),
        api.get<FamilyInvite[]>('/v1/family/invitations/incoming').catch(() => [] as FamilyInvite[]),
      ])
      setChildren(data ?? [])
      setIncoming(Array.isArray(inc) ? inc : [])
    } catch {
      setChildren([])
      setIncoming([])
    } finally {
      setChildrenLoading(false)
    }
  }

  useEffect(() => {
    loadTasks()
    loadChildren()
  }, [])

  useEffect(() => {
    api
      .get<{ id?: string; parent_id?: string | null }>('/v1/users/me')
      .then((me) => {
        setMeId(me?.id?.trim() ?? null)
        const p = me?.parent_id?.trim()
        setMeParentId(p && p.length > 0 ? p : null)
      })
      .catch(() => {
        setMeId(null)
        setMeParentId(null)
      })
  }, [])

  useEffect(() => {
    if (meParentId) setActiveTab('tasks')
  }, [meParentId])

  const openFamilyChat = async () => {
    const peerId = meParentId || children[0]?.id
    if (!peerId) return
    setFamilyChatBusy(true)
    try {
      const chat = await api.post<{ id?: string }>('/v1/chats', { family_peer_user_id: peerId })
      if (chat?.id) navigate(`/app/chats/${chat.id}`)
    } catch {
      /* ignore */
    } finally {
      setFamilyChatBusy(false)
    }
  }

  const addResponseMedia = async (taskId: string, files: FileList | null) => {
    if (!files?.length) return
    setUploadingMediaFor(taskId)
    const prev = responseMediaByTask[taskId] ?? []
    const next = [...prev]
    try {
      for (let i = 0; i < files.length; i++) {
        const fd = new FormData()
        fd.append('file', files[i])
        const data = await api.postForm<{ url?: string }>('/v1/upload', fd)
        if (data?.url) next.push(data.url)
      }
      setResponseMediaByTask((m) => ({ ...m, [taskId]: next }))
    } catch {
      /* ignore */
    } finally {
      setUploadingMediaFor(null)
    }
  }

  const handleCreateTaskForChild = (cid: string) => {
    setChildId(cid)
    setActiveTab('create')
  }

  const createTask = async (e: React.FormEvent) => {
    e.preventDefault()
    setCreateMsg('')
    setCreateOk(false)
    const targetChildId = childId || manualChildId.trim()
    if (!description.trim() || !targetChildId) {
      setCreateMsg('Описание и ребёнок обязательны')
      return
    }
    const reward = Number(String(rewardAmountStr ?? '').replace(',', '.'))
    if (!Number.isFinite(reward) || reward < 1) {
      setCreateMsg('Укажите вознаграждение больше 0 ₽')
      setCreateOk(false)
      return
    }
    setCreating(true)
    try {
      await ensureWalletBalanceAtLeast(reward, 'создать задание ребёнку')
      await api.post('/v1/child-tasks', {
        description: description.trim(),
        reward_amount: reward,
        child_id: targetChildId,
        task_media_urls: [],
      })
      setCreateMsg('Задание успешно создано')
      setCreateOk(true)
      setDescription('')
      setManualChildId('')
      loadTasks()
    } catch (e) {
      setCreateMsg(e instanceof Error ? e.message : 'Ошибка создания')
    } finally {
      setCreating(false)
    }
  }

  const linkChild = async (e: React.FormEvent) => {
    e.preventDefault()
    setLinkMsg('')
    setLinkOk(false)
    if (!linkPhone.trim() || linkPhone.trim() === '+7') return
    setLinking(true)
    try {
      const data = await api.post<{ message?: string }>('/v1/family/children/invite', { phone: linkPhone.trim() })
      setLinkMsg(data?.message ?? 'Приглашение отправлено.')
      setLinkOk(true)
      loadChildren()
    } catch (e) {
      setLinkMsg(e instanceof Error ? e.message : 'Ошибка привязки')
    } finally {
      setLinking(false)
    }
  }

  const acceptInvite = async (id: string) => {
    setInviteBusy(id)
    try {
      await api.post(`/v1/family/invitations/${id}/accept`, {})
      await loadChildren()
      await loadTasks()
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setInviteBusy(null)
    }
  }

  const rejectInvite = async (id: string) => {
    setInviteBusy(id)
    try {
      await api.post(`/v1/family/invitations/${id}/reject`, {})
      await loadChildren()
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setInviteBusy(null)
    }
  }

  const respondToTask = async (taskId: string) => {
    const body = responseText[taskId] ?? ''
    const media = responseMediaByTask[taskId] ?? []
    if (!body.trim() && media.length === 0) return
    setResponding(taskId)
    try {
      await api.post(`/v1/child-tasks/${taskId}/response`, {
        body: body.trim() || '',
        voice_url: '',
        response_media_urls: media,
      })
      setResponseText((prev) => ({ ...prev, [taskId]: '' }))
      setResponseMediaByTask((prev) => ({ ...prev, [taskId]: [] }))
      loadTasks()
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Ошибка ответа')
    } finally {
      setResponding(null)
    }
  }

  const confirmTask = async (taskId: string) => {
    setConfirming(taskId)
    try {
      await api.post(`/v1/child-tasks/${taskId}/confirm`, {})
      loadTasks()
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Ошибка подтверждения')
    } finally {
      setConfirming(null)
    }
  }

  const childSelectData = children.map((c) => ({
    value: c.id,
    label: [c.first_name, c.last_name].filter(Boolean).join(' ') || `ID: ${c.id.slice(0, 8)}…`,
  }))

  return (
    <Stack gap="md">
      <Title order={2}>Семейный кабинет</Title>

      {(meParentId || children.length > 0) && (
        <Button loading={familyChatBusy} variant="light" onClick={() => void openFamilyChat()}>
          {meParentId ? 'Чат с родителем' : 'Чат с ребёнком'}
        </Button>
      )}

      <Tabs value={activeTab} onChange={setActiveTab}>
        <Tabs.List>
          <Tabs.Tab value="tasks">Задания</Tabs.Tab>
          {!meParentId && (
            <Tabs.Tab value="children">
              Дети {children.length > 0 && <Badge ml={4} size="xs" color="blue" variant="filled">{children.length}</Badge>}
            </Tabs.Tab>
          )}
          {!meParentId && <Tabs.Tab value="create">Создать задание</Tabs.Tab>}
        </Tabs.List>

        {/* ── Список заданий ── */}
        <Tabs.Panel value="tasks" pt="md">
          {loading ? (
            <Center py="xl"><Loader /></Center>
          ) : error ? (
            <Alert color="red" title="Ошибка">{error}</Alert>
          ) : tasks.length === 0 ? (
            <Text c="dimmed" py="xl" ta="center">
              Заданий пока нет. Перейдите во вкладку «Создать задание».
            </Text>
          ) : (
            <Stack gap="sm">
              {tasks.map((task) => {
                const taskMedia = parseFamilyMediaJson(task.task_media_json)
                const respMedia = parseFamilyMediaJson(task.response_media_json)
                const isParentTask = !!(meId && task.parent_id === meId)
                const isChildTask = !!(meId && task.child_id === meId)
                return (
                <Paper key={task.id} p="md" radius="md" withBorder>
                  <Stack gap="xs">
                    <Group justify="space-between" align="flex-start">
                      <Text fw={600} style={{ flex: 1 }}>{task.description}</Text>
                      <Badge color={STATUS_COLORS[task.status] ?? 'gray'}>
                        {STATUS_LABELS[task.status] ?? task.status}
                      </Badge>
                    </Group>

                    {taskMedia.length > 0 && (
                      <Box>
                        <Text size="xs" c="dimmed" mb={4}>Вложения к заданию</Text>
                        <Group gap="xs">
                          {taskMedia.map((u) => {
                            const src = mediaSrcForDisplay(u)
                            if (!src) return null
                            return isProbablyVideoUrl(u) ? (
                              <video key={u} src={src} controls style={{ maxWidth: 180, maxHeight: 120, borderRadius: 8 }} />
                            ) : (
                              <img key={u} src={src} alt="" style={{ maxWidth: 180, maxHeight: 120, objectFit: 'cover', borderRadius: 8 }} />
                            )
                          })}
                        </Group>
                      </Box>
                    )}

                    <Group gap="xl">
                      <Text size="sm" c="dimmed">
                        Вознаграждение: <Text span fw={600} c="dark">{task.reward_amount} ₽</Text>
                      </Text>
                      {task.created_at && (
                        <Text size="sm" c="dimmed">
                          Создано: {new Date(task.created_at).toLocaleDateString('ru-RU')}
                        </Text>
                      )}
                      {task.completed_at && (
                        <Text size="sm" c="dimmed">
                          Выполнено: {new Date(task.completed_at).toLocaleDateString('ru-RU')}
                        </Text>
                      )}
                    </Group>

                    {hasFamilyResponse(task) && (
                      <>
                        <Divider />
                        <Text size="sm" fw={500}>Ответ ребёнка:</Text>
                        {!!task.response_body?.trim() && (
                          <Text size="sm" c="dimmed">{task.response_body}</Text>
                        )}
                        {respMedia.length > 0 && (
                          <Group gap="xs">
                            {respMedia.map((u) => {
                              const src = mediaSrcForDisplay(u)
                              if (!src) return null
                              return isProbablyVideoUrl(u) ? (
                                <video key={u} src={src} controls style={{ maxWidth: 180, maxHeight: 120, borderRadius: 8 }} />
                              ) : (
                                <img key={u} src={src} alt="" style={{ maxWidth: 180, maxHeight: 120, objectFit: 'cover', borderRadius: 8 }} />
                              )
                            })}
                          </Group>
                        )}
                      </>
                    )}

                    {task.status === 'pending' && !hasFamilyResponse(task) && isChildTask && (
                      <>
                        <Divider />
                        <Text size="sm" fw={500} c="blue">Отправить ответ (текст и/или фото или видео):</Text>
                        <Group align="flex-end" gap="sm">
                          <Textarea
                            placeholder="Опишите как выполнили задание..."
                            value={responseText[task.id] ?? ''}
                            onChange={(e) => setResponseText((prev) => ({ ...prev, [task.id]: e.target.value }))}
                            style={{ flex: 1 }}
                            minRows={2}
                            autosize
                          />
                          <Button
                            size="sm"
                            onClick={() => respondToTask(task.id)}
                            loading={responding === task.id}
                            disabled={!(responseText[task.id] ?? '').trim() && (responseMediaByTask[task.id] ?? []).length === 0}
                          >
                            Отправить
                          </Button>
                        </Group>
                        <Group>
                          <label>
                            <Button component="span" size="xs" variant="default" loading={uploadingMediaFor === task.id}>
                              Фото или видео
                            </Button>
                            <input
                              type="file"
                              accept="image/*,video/*"
                              multiple
                              style={{ display: 'none' }}
                              onChange={(e) => void addResponseMedia(task.id, e.target.files)}
                            />
                          </label>
                          {(responseMediaByTask[task.id] ?? []).length > 0 && (
                            <Text size="xs" c="dimmed">Файлов: {(responseMediaByTask[task.id] ?? []).length}</Text>
                          )}
                        </Group>
                      </>
                    )}

                    {task.status === 'pending' && hasFamilyResponse(task) && isParentTask && (
                      <>
                        <Divider />
                        <Group>
                          <Button
                            size="sm"
                            color="green"
                            onClick={() => confirmTask(task.id)}
                            loading={confirming === task.id}
                          >
                            Подтвердить выполнение (родитель)
                          </Button>
                        </Group>
                      </>
                    )}
                  </Stack>
                </Paper>
                )
              })}
            </Stack>
          )}
        </Tabs.Panel>

        {/* ── Дети ── */}
        <Tabs.Panel value="children" pt="md">
          <Stack gap="md">
            {incoming.length > 0 && (
              <Paper p="md" radius="md" withBorder>
                <Text fw={600} mb="sm">Запрос от родителя</Text>
                <Stack gap="sm">
                  {incoming.map((inv) => (
                    <Group key={inv.id} justify="space-between" align="flex-start" wrap="wrap">
                      <Text size="sm">
                        {(inv.parent_display_name || 'Родитель') + ' хочет добавить вас в семейный кабинет'}
                      </Text>
                      <Group gap="xs">
                        <Button
                          size="xs"
                          color="violet"
                          loading={inviteBusy === inv.id}
                          onClick={() => void acceptInvite(inv.id)}
                        >
                          Подтвердить
                        </Button>
                        <Button
                          size="xs"
                          variant="default"
                          loading={inviteBusy === inv.id}
                          onClick={() => void rejectInvite(inv.id)}
                        >
                          Отклонить
                        </Button>
                      </Group>
                    </Group>
                  ))}
                </Stack>
              </Paper>
            )}

            {childrenLoading ? (
              <Center py="md"><Loader size="sm" /></Center>
            ) : children.length === 0 ? (
              <Text c="dimmed" ta="center" py="md">
                Детей пока не привязано. Отправьте приглашение по номеру телефона — ребёнок подтвердит в своём кабинете.
              </Text>
            ) : (
              <Stack gap="sm">
                {children.map((c) => (
                  <ChildCard key={c.id} child={c} onCreateTask={handleCreateTaskForChild} />
                ))}
              </Stack>
            )}

            {!meParentId && (
              <>
                <Divider label="Прикрепить ребёнка по телефону" labelPosition="center" />

                <Paper p="md" radius="md" withBorder>
                  <Text size="sm" c="dimmed" mb="sm">
                    Ребёнок регистрируется отдельным номером (свой кабинет). Введите его телефон — ему придёт запрос на подтверждение.
                  </Text>
                  <form onSubmit={linkChild}>
                    <Stack gap="sm">
                      <TextInput
                        label="Номер телефона ребёнка"
                        placeholder="+79001234567"
                        type="tel"
                        value={linkPhone}
                        onChange={(e) => setLinkPhone(e.target.value)}
                        required
                      />
                      {linkMsg && (
                        <Alert color={linkOk ? 'green' : 'red'} title={linkOk ? 'Успех' : 'Ошибка'}>
                          {linkMsg}
                        </Alert>
                      )}
                      <Button type="submit" loading={linking} variant="light">
                        Прикрепить ребёнка
                      </Button>
                    </Stack>
                  </form>
                </Paper>
              </>
            )}
          </Stack>
        </Tabs.Panel>

        {/* ── Создание задания ── */}
        <Tabs.Panel value="create" pt="md">
          <Paper p="md" radius="md" withBorder>
            <Title order={4} mb="md">Новое задание для ребёнка</Title>
            <form onSubmit={createTask}>
              <Stack gap="md">
                {children.length > 0 ? (
                  <Select
                    label="Ребёнок"
                    placeholder="Выберите ребёнка"
                    data={childSelectData}
                    value={childId}
                    onChange={setChildId}
                    required
                    clearable
                  />
                ) : (
                  <TextInput
                    label="UUID ребёнка (child_id)"
                    description="User ID второго аккаунта — найдите в профиле. Или сначала привяжите ребёнка во вкладке «Дети»."
                    placeholder="xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
                    value={manualChildId}
                    onChange={(e) => setManualChildId(e.target.value)}
                    required
                  />
                )}
                <Textarea
                  label="Описание задания"
                  placeholder="Убери в своей комнате, сделай домашнее задание..."
                  value={description}
                  onChange={(e) => setDescription(e.target.value)}
                  required
                  minRows={3}
                  autosize
                />
                <TextInput
                  label="Вознаграждение (₽)"
                  description="Сколько будет начислено ребёнку за выполнение (дополнительно он получит столько же игровых денег)"
                  value={rewardAmountStr}
                  onChange={(e) => setRewardAmountStr(e.currentTarget.value)}
                  inputMode="decimal"
                />
                {createMsg && (
                  <Alert color={createOk ? 'green' : 'red'} title={createOk ? 'Успех' : 'Ошибка'}>
                    {createMsg}
                  </Alert>
                )}
                <Button type="submit" loading={creating}>
                  Создать задание
                </Button>
              </Stack>
            </form>
          </Paper>
        </Tabs.Panel>
      </Tabs>
    </Stack>
  )
}
