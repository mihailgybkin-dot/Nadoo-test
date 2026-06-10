import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api } from '../auth'
import { heroImg } from '../lib/childProfile'
import { ensureWalletBalanceAtLeast } from '../lib/walletGuard'
import { Icon } from '../ui/Icon'
import { GradientButton } from '../ui/GradientButton'
import { Spinner } from '../ui/Spinner'

type FamilyChild = {
  id: string
  first_name: string
  last_name: string
  child_mascot?: string | null
  preferred_coin?: string | null
}

export default function CreateFamilyTask() {
  const navigate = useNavigate()
  const [children, setChildren] = useState<FamilyChild[]>([])
  const [childId, setChildId] = useState('')
  const [title, setTitle] = useState('')
  const [taskText, setTaskText] = useState('')
  /** Строка, чтобы можно было очистить поле (не залипать на 0). */
  const [rewardStr, setRewardStr] = useState('50')
  const [mediaUrls, setMediaUrls] = useState<string[]>([])
  const [uploading, setUploading] = useState(false)
  const [busy, setBusy] = useState(false)
  const [err, setErr] = useState('')
  const [loading, setLoading] = useState(true)

  useEffect(() => {
    api
      .get<FamilyChild[]>('/v1/family/children')
      .then((c) => {
        const list = Array.isArray(c) ? c : []
        setChildren(list)
        if (list.length === 1) setChildId(list[0].id)
      })
      .finally(() => setLoading(false))
  }, [])

  const addFiles = async (files: FileList | null) => {
    if (!files?.length) return
    setUploading(true)
    const next = [...mediaUrls]
    try {
      for (let i = 0; i < files.length; i++) {
        const fd = new FormData()
        fd.append('file', files[i])
        const res = await api.postForm<{ url?: string }>('/v1/upload', fd)
        if (res?.url) next.push(res.url)
      }
      setMediaUrls(next)
    } finally {
      setUploading(false)
    }
  }

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    setErr('')
    if (!childId || !title.trim() || !taskText.trim()) {
      setErr('Укажите ребёнка, название и что нужно сделать')
      return
    }
    const reward = Number(String(rewardStr ?? '').replace(',', '.'))
    if (!Number.isFinite(reward) || reward < 1) {
      setErr('Награда должна быть больше 0')
      return
    }
    const description = `${title.trim()}\n${taskText.trim()}`
    setBusy(true)
    try {
      await ensureWalletBalanceAtLeast(reward, 'создать задание ребёнку')
      await api.post('/v1/child-tasks', {
        description,
        reward_amount: reward,
        child_id: childId,
        task_media_urls: mediaUrls,
      })
      navigate('/app/family', { replace: true })
    } catch (ex) {
      setErr(ex instanceof Error ? ex.message : 'Не удалось создать')
    } finally {
      setBusy(false)
    }
  }

  const selected = children.find((c) => c.id === childId)

  if (loading) {
    return (
      <div className="py-16 flex justify-center">
        <Spinner />
      </div>
    )
  }

  return (
    <div className="px-container-padding pt-4 pb-10 max-w-md mx-auto space-y-lg">
      <Link to="/app/family" className="text-sm text-primary font-bold flex items-center gap-1">
        <Icon name="arrow_back" size={18} />
        Семейный кабинет
      </Link>

      <h1 className="headline text-h1 font-extrabold text-on-surface">Задание для ребёнка</h1>
      <p className="text-sm text-on-surface-variant">Без адреса и исполнителей — только суть и награда в надликах.</p>

      {children.length === 0 ? (
        <div className="glass-panel rounded-card p-md text-center text-sm text-on-surface-variant">
          Сначала добавьте ребёнка в семейном кабинете.
        </div>
      ) : (
        <form onSubmit={submit} className="space-y-4">
          <div>
            <label className="text-xs text-on-surface-variant block mb-1">Кому</label>
            <select
              className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-xl px-3 py-3 text-sm"
              value={childId}
              onChange={(e) => setChildId(e.target.value)}
              required
            >
              <option value="">Выберите ребёнка</option>
              {children.map((c) => (
                <option key={c.id} value={c.id}>
                  {[c.first_name, c.last_name].filter(Boolean).join(' ') || 'Ребёнок'}
                </option>
              ))}
            </select>
            {selected && (
              <div className="flex items-center gap-2 mt-2">
                <div className="w-10 h-10 rounded-full overflow-hidden border border-primary/30">
                  {heroImg(selected.child_mascot) ? (
                    <img src={heroImg(selected.child_mascot)!} alt="" className="w-full h-full object-cover" />
                  ) : (
                    <Icon name="child_care" className="text-primary m-2" />
                  )}
                </div>
              </div>
            )}
          </div>

          <div>
            <label className="text-xs text-on-surface-variant block mb-1">Название</label>
            <input
              className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-xl px-3 py-3 text-sm"
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              placeholder="Например: Убрать в комнате"
              required
            />
          </div>

          <div>
            <label className="text-xs text-on-surface-variant block mb-1">Что сделать</label>
            <textarea
              className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-xl px-3 py-3 text-sm min-h-[100px]"
              value={taskText}
              onChange={(e) => setTaskText(e.target.value)}
              placeholder="Опишите задание простыми словами"
              required
            />
          </div>

          <div>
            <label className="text-xs text-on-surface-variant block mb-1">Награда (₽)</label>
            <input
              inputMode="decimal"
              type="text"
              className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-xl px-3 py-3 text-sm"
              value={rewardStr}
              onChange={(e) => setRewardStr(e.target.value)}
              required
            />
            <p className="text-[11px] text-on-surface-variant mt-1">
              Ребёнок дополнительно получит столько же <span className="font-semibold">игровых денег</span>.
            </p>
          </div>

          <div>
            <label className="text-xs text-on-surface-variant block mb-1">Фото или видео (необязательно)</label>
            <label className="flex items-center justify-center gap-2 rounded-xl border border-dashed border-primary/40 py-4 cursor-pointer">
              <Icon name="photo_camera" size={22} className="text-primary" />
              <span className="text-sm font-bold text-primary">{uploading ? 'Загрузка…' : 'Прикрепить'}</span>
              <input
                type="file"
                accept="image/*,video/*"
                multiple
                className="hidden"
                onChange={(e) => void addFiles(e.target.files)}
              />
            </label>
            {mediaUrls.length > 0 && (
              <p className="text-[11px] text-on-surface-variant mt-1">Файлов: {mediaUrls.length}</p>
            )}
          </div>

          {err && <p className="text-sm text-red-400">{err}</p>}

          <GradientButton variant="cta" fullWidth type="submit" disabled={busy || uploading}>
            {busy ? 'Создаём…' : 'Создать задание'}
          </GradientButton>
        </form>
      )}
    </div>
  )
}
