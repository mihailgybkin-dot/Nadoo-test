/**
 * Черновик формы «Создать задание» живёт в памяти модуля и переживает
 * переходы по нижнему меню (кошелёк и т.д.), пока вкладка не перезагружена.
 */
export type CreateTaskDraftMedia = {
  id: string
  /** data URL изображений; для видео — data URL после чтения (для восстановления File) */
  dataUrl: string
  type: 'image' | 'video'
  name: string
}

export type CreateTaskDraft = {
  description: string
  category: string | null
  assignmentMode: string
  when: string | null
  reward_amount: number
  childFriendly: boolean
  minAge: number
  latitude: number
  longitude: number
  address: string
  /** Подъезд, квартира, домофон, комментарий к адресу */
  entrance?: string
  apartment?: string
  intercom?: string
  addressComment?: string
  media: CreateTaskDraftMedia[]
}

const STORAGE_KEY = 'nadoo_create_task_draft_v1'

let memoryDraft: CreateTaskDraft | null = null

function loadFromSession(): CreateTaskDraft | null {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY)
    if (!raw) return null
    const p = JSON.parse(raw) as CreateTaskDraft
    if (!p || typeof p.description !== 'string') return null
    return p
  } catch {
    return null
  }
}

export function getCreateTaskDraft(): CreateTaskDraft | null {
  return memoryDraft ?? loadFromSession()
}

export function setCreateTaskDraft(d: CreateTaskDraft | null) {
  memoryDraft = d
  try {
    if (d == null) sessionStorage.removeItem(STORAGE_KEY)
    else sessionStorage.setItem(STORAGE_KEY, JSON.stringify(d))
  } catch {
    /* quota / private mode */
  }
}
