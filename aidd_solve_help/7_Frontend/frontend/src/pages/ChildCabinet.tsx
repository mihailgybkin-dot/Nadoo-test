import { useCallback, useEffect, useRef, useState } from 'react'
import { usePoll } from '../hooks/usePoll'
import { Link, useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { useMeProfile } from '../hooks/useMeProfile'
import { mediaSrcForDisplay } from '../lib/rentalPreviewUrl'
import { ChildHero3DScene } from '../components/hero3d/ChildHero3DScene'
import { useNadoMarketEquipped } from '../hooks/useNadoMarketEquipped'
import { warmupHeroBase } from '../lib/heroAssetPreloader'
import { hydrateHeroGlbCache, preloadHeroGlbs } from '../lib/heroGlbLoader'
import { getHeroLoadPaths } from '../lib/hero3d'
import { Coin3DIcon } from '../components/coin3d/Coin3DIcon'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { GradientButton } from '../ui/GradientButton'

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
}

type FamilyInvite = {
  id: string
  parent_display_name?: string
}

function parseMedia(json?: string): string[] {
  if (!json?.trim()) return []
  try {
    const v = JSON.parse(json) as unknown
    return Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string' && x.length > 0) : []
  } catch {
    return []
  }
}

function isVideo(url: string): boolean {
  const u = url.split('?')[0]?.toLowerCase() ?? ''
  return /\.(mp4|webm|mov|mkv)$/.test(u)
}

export default function ChildCabinet() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { profile, reload: reloadMe } = useMeProfile()
  const [tasks, setTasks] = useState<ChildTask[]>([])
  const [incoming, setIncoming] = useState<FamilyInvite[]>([])
  const [loading, setLoading] = useState(true)
  const [chatBusy, setChatBusy] = useState(false)
  const [inviteBusy, setInviteBusy] = useState<string | null>(null)
  const [responseText, setResponseText] = useState<Record<string, string>>({})
  const [responseMedia, setResponseMedia] = useState<Record<string, string[]>>({})
  const [responseVoiceUrl, setResponseVoiceUrl] = useState<Record<string, string>>({})
  const [uploadError, setUploadError] = useState<Record<string, string>>({})
  const [micError, setMicError] = useState<string | null>(null)
  const [responding, setResponding] = useState<string | null>(null)
  const [uploading, setUploading] = useState<string | null>(null)
  const [declining, setDeclining] = useState<string | null>(null)
  const { equipped, reload: reloadEquipped } = useNadoMarketEquipped()
  const [recordingFor, setRecordingFor] = useState<string | null>(null)
  const mediaRecRef = useRef<MediaRecorder | null>(null)
  const voiceChunksRef = useRef<Blob[]>([])

  const loadTasksOnly = useCallback(() => {
    return api
      .get<ChildTask[]>('/v1/child-tasks')
      .then((t) => setTasks(Array.isArray(t) ? t : []))
      .catch(() => setTasks([]))
  }, [])

  const reload = useCallback((opts?: { refreshEquipped?: boolean }) => {
    setLoading(true)
    const tasksP = api.get<ChildTask[]>('/v1/child-tasks').catch(() => [] as ChildTask[])
    const invP = api.get<FamilyInvite[]>('/v1/family/invitations/incoming').catch(() => [] as FamilyInvite[])
    const eqP = opts?.refreshEquipped === false ? Promise.resolve() : reloadEquipped()
    return Promise.all([tasksP, invP, eqP])
      .then(([t, inv]) => {
        setTasks(Array.isArray(t) ? t : [])
        setIncoming(Array.isArray(inv) ? inv : [])
      })
      .finally(() => setLoading(false))
  }, [reloadEquipped])

  const loadInvites = useCallback(() => {
    api.get<FamilyInvite[]>('/v1/family/invitations/incoming').then((inv) => {
      setIncoming(Array.isArray(inv) ? inv : [])
    }).catch(() => setIncoming([]))
  }, [])

  useEffect(() => {
    void reload({ refreshEquipped: true })
    loadInvites()
    void reloadMe().catch(() => {})
    // eslint-disable-next-line react-hooks/exhaustive-deps -- один раз при входе в кабинет
  }, [])

  useEffect(() => {
    const mascot = (profile?.child_mascot ?? 'fox').trim().toLowerCase()
    warmupHeroBase(mascot)
    const paths = getHeroLoadPaths(mascot, equipped)
    if (paths.length) {
      hydrateHeroGlbCache(paths)
      preloadHeroGlbs(paths, 'high')
    }
  }, [profile?.child_mascot, equipped])

  const meId = profile?.id?.trim()
  const parentId = profile?.parent_id?.trim()

  usePoll(() => {
    loadInvites()
  }, 4000, !parentId)
  const name = [profile?.first_name, profile?.last_name].filter(Boolean).join(' ') || t('child.heroFallback')

  const openParentChat = async () => {
    if (!parentId) return
    setChatBusy(true)
    try {
      const chat = await api.post<{ id?: string }>('/v1/chats', { family_peer_user_id: parentId })
      if (chat?.id) navigate(`/app/chats/${chat.id}`)
    } finally {
      setChatBusy(false)
    }
  }

  const acceptInvite = async (id: string) => {
    setInviteBusy(id)
    try {
      await api.post(`/v1/family/invitations/${id}/accept`, {})
      await reloadMe()
      await reload({ refreshEquipped: false })
    } finally {
      setInviteBusy(null)
    }
  }

  const rejectInvite = async (id: string) => {
    setInviteBusy(id)
    try {
      await api.post(`/v1/family/invitations/${id}/reject`, {})
      await reload({ refreshEquipped: false })
    } finally {
      setInviteBusy(null)
    }
  }

  const canSubmitTask = (taskId: string) => {
    const text = (responseText[taskId] ?? '').trim()
    const media = responseMedia[taskId] ?? []
    const voice = (responseVoiceUrl[taskId] ?? '').trim()
    return !!(text || media.length > 0 || voice)
  }

  const addMedia = async (taskId: string, files: FileList | null) => {
    if (!files?.length) return
    setUploading(taskId)
    setUploadError((p) => ({ ...p, [taskId]: '' }))
    const prev = responseMedia[taskId] ?? []
    const next = [...prev]
    try {
      for (let i = 0; i < files.length; i++) {
        const fd = new FormData()
        fd.append('file', files[i])
        const data = await api.postForm<{ url?: string }>('/v1/upload', fd)
        const url = data?.url?.trim()
        if (url) next.push(url)
        else throw new Error(t('child.uploadNoUrl'))
      }
      setResponseMedia((m) => ({ ...m, [taskId]: next }))
    } catch (e) {
      setUploadError((p) => ({
        ...p,
        [taskId]: e instanceof Error ? e.message : t('child.uploadFail'),
      }))
    } finally {
      setUploading(null)
    }
  }

  const uploadVoiceBlob = async (taskId: string, blob: Blob) => {
    setUploading(taskId)
    setUploadError((p) => ({ ...p, [taskId]: '' }))
    try {
      const fd = new FormData()
      fd.append('file', blob, 'voice.webm')
      const data = await api.postForm<{ url?: string }>('/v1/upload', fd)
      const url = data?.url?.trim()
      if (!url) throw new Error(t('child.voiceSaveFail'))
      setResponseVoiceUrl((v) => ({ ...v, [taskId]: url }))
    } catch (e) {
      setUploadError((p) => ({
        ...p,
        [taskId]: e instanceof Error ? e.message : t('child.voiceUploadFail'),
      }))
    } finally {
      setUploading(null)
    }
  }

  const toggleVoiceRecord = async (taskId: string) => {
    if (recordingFor === taskId) {
      mediaRecRef.current?.stop()
      setRecordingFor(null)
      return
    }
    setMicError(null)
    if (!navigator.mediaDevices?.getUserMedia) {
      setMicError(t('child.micUnavailable'))
      return
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true })
      voiceChunksRef.current = []
      const mime = MediaRecorder.isTypeSupported('audio/webm;codecs=opus')
        ? 'audio/webm;codecs=opus'
        : MediaRecorder.isTypeSupported('audio/webm')
          ? 'audio/webm'
          : ''
      const rec = mime ? new MediaRecorder(stream, { mimeType: mime }) : new MediaRecorder(stream)
      mediaRecRef.current = rec
      rec.ondataavailable = (e) => {
        if (e.data.size > 0) voiceChunksRef.current.push(e.data)
      }
      rec.onstop = async () => {
        stream.getTracks().forEach((t) => t.stop())
        const blob = new Blob(voiceChunksRef.current, {
          type: rec.mimeType || 'audio/webm',
        })
        if (blob.size > 0) await uploadVoiceBlob(taskId, blob)
      }
      rec.start()
      setRecordingFor(taskId)
    } catch {
      setMicError(t('child.micDenied'))
    }
  }

  const sendResponse = async (taskId: string) => {
    const body = (responseText[taskId] ?? '').trim()
    const media = responseMedia[taskId] ?? []
    const voice = (responseVoiceUrl[taskId] ?? '').trim()
    if (!body && media.length === 0 && !voice) return
    setResponding(taskId)
    try {
      await api.post(`/v1/child-tasks/${taskId}/response`, {
        body,
        voice_url: voice,
        response_media_urls: media,
      })
      setResponseText((p) => ({ ...p, [taskId]: '' }))
      setResponseMedia((p) => ({ ...p, [taskId]: [] }))
      setResponseVoiceUrl((p) => ({ ...p, [taskId]: '' }))
      setUploadError((p) => ({ ...p, [taskId]: '' }))
      await loadTasksOnly()
      void reloadMe().catch(() => {})
    } finally {
      setResponding(null)
    }
  }

  const declineTask = async (task: ChildTask) => {
    const rub = Number(task.reward_amount ?? 0)
    const ok = window.confirm(
      t('child.declineConfirm', {
        rub: rub.toLocaleString('ru-RU'),
        nadliks: rub.toLocaleString('ru-RU'),
      })
    )
    if (!ok) return
    setDeclining(task.id)
    try {
      await api.post(`/v1/child-tasks/${task.id}/decline`, {})
      await loadTasksOnly()
      await reloadMe()
    } finally {
      setDeclining(null)
    }
  }

  const myTasks = tasks.filter((t) => meId && t.child_id === meId)

  return (
    <div className="px-container-padding pt-4 pb-8 max-w-2xl mx-auto space-y-lg">
      <div className="glass-panel glow-purple rounded-card p-md space-y-3 overflow-visible">
        <ChildHero3DScene
          mascot={profile?.child_mascot ?? 'fox'}
          equipped={equipped}
          mood="happy"
          variant="stage"
          className="w-full bg-transparent"
        />
        <div className="flex items-center gap-md">
          <div className="flex-1 min-w-0">
          <h1 className="headline text-h2 font-extrabold text-on-surface line-clamp-1">{name}</h1>
          {profile?.child_public_id && (
            <p className="text-[11px] text-on-surface-variant mt-0.5">
              {t('child.yourId')} <span className="font-mono font-bold text-secondary">{profile.child_public_id}</span>
            </p>
          )}
          <div className="flex items-center gap-1.5 mt-2">
            <Coin3DIcon coinId={profile?.preferred_coin} sizeClassName="w-5 h-5" />
            <span className="text-sm font-bold text-secondary">
              {t('child.nadliksCount', { count: (profile?.nadlik_balance ?? 0).toLocaleString('ru-RU') })}
            </span>
          </div>
          </div>
        </div>
        <Link
          to="/app/nado-market"
          className="block w-full text-center rounded-2xl bg-gradient-cta shadow-cta px-4 py-3 text-white font-black tracking-wide active:scale-[0.98]"
        >
          {t('child.nadooMarket')}
        </Link>
      </div>

      {!parentId && (
        <section className="glass-panel rounded-card p-md space-y-3">
          <h2 className="headline text-base font-bold text-on-surface">{t('child.connectParentTitle')}</h2>
          <p className="text-sm text-on-surface-variant leading-snug">
            {t('child.connectParentHint')}
          </p>
          {profile?.child_public_id && (
            <div className="rounded-xl bg-surface-container-highest/50 border border-outline-variant/30 px-4 py-3 text-center">
              <span className="font-mono text-lg font-black text-secondary tracking-wider">
                {profile.child_public_id}
              </span>
            </div>
          )}
          {incoming.length > 0 && (
            <div className="space-y-2">
              {incoming.map((inv) => (
                <div key={inv.id} className="rounded-xl border border-primary/30 p-3 space-y-2">
                  <p className="text-sm text-on-surface">
                    {t('child.parentInvite', { name: inv.parent_display_name || t('child.parentFallback') })}
                  </p>
                  <div className="flex gap-2">
                    <GradientButton
                      variant="cta"
                      className="flex-1"
                      disabled={inviteBusy === inv.id}
                      onClick={() => void acceptInvite(inv.id)}
                    >
                      {t('child.accept')}
                    </GradientButton>
                    <button
                      type="button"
                      className="flex-1 rounded-xl border border-outline-variant/50 py-2 text-sm font-bold"
                      disabled={!!inviteBusy}
                      onClick={() => void rejectInvite(inv.id)}
                    >
                      {t('child.reject')}
                    </button>
                  </div>
                </div>
              ))}
            </div>
          )}
        </section>
      )}

      {parentId && (
        <button
          type="button"
          disabled={chatBusy}
          onClick={() => void openParentChat()}
          className="w-full glass-panel rounded-card p-md flex items-center justify-between active:scale-[0.98]"
        >
          <span className="text-sm font-bold text-on-surface">{t('child.parentChat')}</span>
          <Icon name="chat" size={22} className="text-primary" />
        </button>
      )}

      <section className="space-y-md">
        <h2 className="headline text-h2 font-extrabold text-on-surface">{t('child.myTasks')}</h2>
        {loading ? (
          <div className="py-10 flex justify-center"><Spinner /></div>
        ) : myTasks.length === 0 ? (
          <div className="glass-panel rounded-card p-md text-center text-sm text-on-surface-variant">
            {parentId ? t('child.noTasksWithParent') : t('child.noTasksNoParent')}
          </div>
        ) : (
          (() => {
            const isFinished = (task: (typeof myTasks)[number]) =>
              task.status === 'completed' || task.status === 'declined' || task.status === 'cancelled'
            const activeMyTasks = myTasks.filter((task) => !isFinished(task))
            const finishedMyTasks = myTasks.filter((task) => isFinished(task))
            const renderChildTask = (task: (typeof myTasks)[number]) => {
              const taskMedia = parseMedia(task.task_media_json)
              const respMedia = parseMedia(task.response_media_json)
              const hasResp = !!(
                task.response_body?.trim() ||
                task.response_voice_url?.trim() ||
                respMedia.length
              )
              const canRespond = task.status === 'pending' && !hasResp
              return (
                <article key={task.id} className="glass-panel rounded-card p-md space-y-3">
                  <p className="text-sm font-bold text-on-surface">{task.description}</p>
                  <div className="flex items-center gap-1.5 text-secondary font-bold text-sm">
                    <Coin3DIcon coinId={profile?.preferred_coin} sizeClassName="w-4 h-4" />
                    +{t('child.nadliksCount', { count: task.reward_amount.toLocaleString('ru-RU') })}
                    <span className="text-on-surface-variant font-semibold">{t('child.rewardAnd', { amount: task.reward_amount.toLocaleString('ru-RU') })}</span>
                  </div>
                  {taskMedia.length > 0 && (
                    <div className="flex flex-wrap gap-2">
                      {taskMedia.map((u) => {
                        const src = mediaSrcForDisplay(u)
                        if (!src) return null
                        return isVideo(u) ? (
                          <video key={u} src={src} controls className="max-w-[160px] rounded-lg" />
                        ) : (
                          <img key={u} src={src} alt="" className="max-w-[160px] max-h-24 rounded-lg object-cover" />
                        )
                      })}
                    </div>
                  )}
                  {hasResp && (
                    <div className="rounded-lg bg-surface-container-highest/40 p-2 text-xs text-on-surface-variant">
                      {task.response_body?.trim() && <p>{task.response_body}</p>}
                      {task.response_voice_url?.trim() && (
                        <audio
                          controls
                          src={mediaSrcForDisplay(task.response_voice_url)}
                          className="w-full mt-2"
                        />
                      )}
                      <div className="flex flex-wrap gap-2 mt-2">
                        {respMedia.map((u) => {
                          const src = mediaSrcForDisplay(u)
                          if (!src) return null
                          return isVideo(u) ? (
                            <video key={u} src={src} controls className="max-w-[140px] rounded-lg" />
                          ) : (
                            <img key={u} src={src} alt="" className="max-w-[140px] rounded-lg" />
                          )
                        })}
                      </div>
                      <p className="mt-2 text-primary font-semibold">{t('child.awaitingParentConfirm')}</p>
                    </div>
                  )}
                  {canRespond && (
                    <div className="space-y-2 border-t border-outline-variant/20 pt-3">
                      <textarea
                        value={responseText[task.id] ?? ''}
                        onChange={(e) => setResponseText((p) => ({ ...p, [task.id]: e.target.value }))}
                        placeholder={t('child.responsePlaceholder')}
                        rows={2}
                        className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-xl px-3 py-2 text-sm"
                      />
                      <div className="flex flex-wrap gap-2">
                        <label className={`cursor-pointer ${uploading === task.id ? 'opacity-50 pointer-events-none' : ''}`}>
                          <span className="inline-flex items-center gap-1 rounded-lg border border-outline-variant/50 px-3 py-2 text-[11px] font-bold">
                            <Icon name="photo_camera" size={16} />
                            {uploading === task.id ? t('child.uploading') : t('child.photoVideo')}
                          </span>
                          <input
                            type="file"
                            accept="image/*,video/*"
                            multiple
                            className="hidden"
                            disabled={uploading === task.id}
                            onChange={(e) => {
                              void addMedia(task.id, e.target.files)
                              e.target.value = ''
                            }}
                          />
                        </label>
                        <button
                          type="button"
                          disabled={uploading === task.id}
                          onClick={() => void toggleVoiceRecord(task.id)}
                          className={`inline-flex items-center gap-1 rounded-lg border px-3 py-2 text-[11px] font-bold ${
                            recordingFor === task.id ? 'border-red-400 text-red-300' : 'border-outline-variant/50'
                          }`}
                        >
                          <Icon name="mic" size={16} />
                          {recordingFor === task.id ? t('child.stop') : t('child.voice')}
                        </button>
                      </div>
                      {micError && recordingFor === null && (
                        <p className="text-[11px] text-red-300">{micError}</p>
                      )}
                      {uploadError[task.id] && (
                        <p className="text-[11px] text-red-300">{uploadError[task.id]}</p>
                      )}
                      {((responseMedia[task.id] ?? []).length > 0 || responseVoiceUrl[task.id]) && (
                        <div className="flex flex-wrap gap-2">
                          {(responseMedia[task.id] ?? []).map((u) => {
                            const src = mediaSrcForDisplay(u)
                            if (!src) return null
                            if (isVideo(u)) {
                              return <video key={u} src={src} controls className="max-w-[120px] max-h-20 rounded-lg" />
                            }
                            return (
                              <img key={u} src={src} alt="" className="max-w-[120px] max-h-20 rounded-lg object-cover" />
                            )
                          })}
                          {responseVoiceUrl[task.id] && (
                            <audio
                              controls
                              src={mediaSrcForDisplay(responseVoiceUrl[task.id])}
                              className="w-full max-w-[240px]"
                            />
                          )}
                        </div>
                      )}
                      <GradientButton
                        variant="cta"
                        fullWidth
                        disabled={
                          responding === task.id ||
                          uploading === task.id ||
                          recordingFor === task.id ||
                          !canSubmitTask(task.id)
                        }
                        onClick={() => void sendResponse(task.id)}
                      >
                        {responding === task.id ? t('child.sending') : t('child.sendCompletion')}
                      </GradientButton>
                      <button
                        type="button"
                        disabled={declining === task.id}
                        onClick={() => void declineTask(task)}
                        className="w-full rounded-xl border border-red-400/40 py-2.5 text-sm font-bold text-red-300"
                      >
                        {declining === task.id ? t('child.declining') : t('child.declineTask')}
                      </button>
                    </div>
                  )}
                  {task.status === 'completed' && (
                    <p className="text-xs font-bold text-green-400">{t('child.completed')}</p>
                  )}
                  {(task.status === 'declined' || task.status === 'cancelled') && (
                    <p className="text-xs font-bold text-red-300">{t('child.declined')}</p>
                  )}
                </article>
              )
            }
            return (
              <div className="space-y-4">
                <div className="space-y-3">
                  <h3 className="text-xs font-bold uppercase tracking-wide text-on-surface-variant">
                    {t('status.activePlural')}
                  </h3>
                  {activeMyTasks.length === 0 ? (
                    <div className="glass-panel rounded-card p-md text-center text-sm text-on-surface-variant">
                      {parentId ? t('child.noTasksWithParent') : t('child.noTasksNoParent')}
                    </div>
                  ) : (
                    activeMyTasks.map(renderChildTask)
                  )}
                </div>
                {finishedMyTasks.length > 0 && (
                  <div className="space-y-3">
                    <h3 className="text-xs font-bold uppercase tracking-wide text-on-surface-variant">
                      {t('status.completed')}
                    </h3>
                    {finishedMyTasks.map(renderChildTask)}
                  </div>
                )}
              </div>
            )
          })()
        )}
      </section>

    </div>
  )
}
