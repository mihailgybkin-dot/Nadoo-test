import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { api } from '../auth'
import { findLegalDoc, legalDocViewPath, navigationReturnTo } from '../lib/legalDocs'
import {
  normalizeVerificationUpload,
  validateVerificationFile,
  verificationFileKind,
  VERIFICATION_PDF_ACCEPT,
  VERIFICATION_PHOTO_ACCEPT,
} from '../lib/verificationUpload'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'

const STEPS = ['Email', 'ПДн', 'Оферта', 'ПЭП', 'Документ'] as const

type VerificationProgress = {
  email?: string
  email_filled?: boolean
  email_verified?: boolean
  pd_consent?: boolean
  offer_signed?: boolean
  pep_consent?: boolean
  document_status?: string
  verification_status?: string
  can_submit_document?: boolean
}

function computeStep(p: VerificationProgress | null, level: number): number {
  if (level >= 2) return 4
  if (!p) return 0
  if (!p.email_verified) return 0
  if (!p.pd_consent) return 1
  if (!p.offer_signed) return 2
  if (!p.pep_consent) return 3
  return 4
}

function isValidEmail(value: string): boolean {
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value.trim())
}

export default function Verification() {
  const navigate = useNavigate()
  const location = useLocation()
  const [searchParams, setSearchParams] = useSearchParams()
  const [step, setStep] = useState(0)
  const [file, setFile] = useState<File | null>(null)
  const [email, setEmail] = useState('')
  const [emailCode, setEmailCode] = useState('')
  const [devCodeHint, setDevCodeHint] = useState('')
  const [pdAccepted, setPdAccepted] = useState(false)
  const [pepAccepted, setPepAccepted] = useState(false)
  const [offerAccepted, setOfferAccepted] = useState(false)
  const [loading, setLoading] = useState(false)
  const [subLoading, setSubLoading] = useState(false)
  const [message, setMessage] = useState('')
  const [success, setSuccess] = useState(false)
  const [userLevel, setUserLevel] = useState(1)
  const [listingsRemaining, setListingsRemaining] = useState<number | undefined>(undefined)
  const [hasLegalSub, setHasLegalSub] = useState(false)
  const [progress, setProgress] = useState<VerificationProgress | null>(null)
  const photoInputRef = useRef<HTMLInputElement>(null)
  const pdfInputRef = useRef<HTMLInputElement>(null)
  const [filePreviewUrl, setFilePreviewUrl] = useState<string | null>(null)

  useEffect(() => {
    if (!file || verificationFileKind(file) !== 'photo') {
      setFilePreviewUrl(null)
      return
    }
    const url = URL.createObjectURL(file)
    setFilePreviewUrl(url)
    return () => URL.revokeObjectURL(url)
  }, [file])

  const onPickVerificationFile = (picked: File | null) => {
    if (!picked) return
    const normalized = normalizeVerificationUpload(picked)
    const err = validateVerificationFile(normalized)
    if (err) {
      setMessage(err)
      setSuccess(false)
      setFile(null)
      return
    }
    setFile(normalized)
    setMessage('')
    setSuccess(false)
  }

  const reloadAll = useCallback(async () => {
    const u = await api
      .get<{ verification_level?: number; email?: string; listings_remaining_this_month?: number }>('/v1/users/me')
      .catch(() => null)
    const lvl = u?.verification_level ?? 1
    setUserLevel(lvl)
    setListingsRemaining(u?.listings_remaining_this_month)
    if (u?.email) setEmail(u.email)
    const p = await api.get<VerificationProgress>('/v1/verification/status').catch(() => null)
    setProgress(p)
    setStep(computeStep(p, lvl))
    if (p?.pd_consent) setPdAccepted(true)
    if (p?.pep_consent) setPepAccepted(true)
    if (p?.offer_signed) setOfferAccepted(true)
    if (lvl >= 3) {
      const sub = await api.get<{ has_active_subscription?: boolean }>('/v1/subscriptions/legal/status').catch(() => null)
      setHasLegalSub(Boolean(sub?.has_active_subscription))
    }
    return { u, p, lvl }
  }, [])

  useEffect(() => {
    void reloadAll()
  }, [reloadAll])

  useEffect(() => {
    if (searchParams.get('offer_signed') !== '1') return
    void (async () => {
      await reloadAll()
      setStep(3)
      setMessage('Оферта подписана — продолжите с согласия на ПЭП')
      setSuccess(true)
      searchParams.delete('offer_signed')
      setSearchParams(searchParams, { replace: true })
    })()
  }, [searchParams, setSearchParams, reloadAll])

  useEffect(() => {
    const onVisible = () => {
      if (document.visibilityState === 'visible') void reloadAll()
    }
    document.addEventListener('visibilitychange', onVisible)
    return () => document.removeEventListener('visibilitychange', onVisible)
  }, [reloadAll])

  const requestEmailCode = async () => {
    const trimmed = email.trim()
    if (!trimmed) {
      setMessage('Укажите email — на него придёт код подтверждения')
      setSuccess(false)
      return
    }
    if (!isValidEmail(trimmed)) {
      setMessage('Введите корректный адрес, например name@mail.ru')
      setSuccess(false)
      return
    }
    setLoading(true)
    setMessage('')
    try {
      const res = await api.post<{ dev_code?: string; message?: string }>('/v1/users/me/email/request-verify', {
        email: trimmed,
      })
      setMessage(res?.message ?? 'Код отправлен на email')
      if (res?.dev_code) setDevCodeHint(`Код для разработки: ${res.dev_code}`)
      setSuccess(true)
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'Ошибка отправки')
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

  const confirmEmail = async () => {
    if (!emailCode.trim()) {
      setMessage('Введите код из письма')
      setSuccess(false)
      return
    }
    setLoading(true)
    setMessage('')
    try {
      await api.post('/v1/users/me/email/confirm', { code: emailCode })
      setMessage('Email подтверждён')
      setSuccess(true)
      await reloadAll()
      setStep(1)
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'Неверный код')
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

  const acceptPdConsent = async () => {
    if (!pdAccepted) return
    setLoading(true)
    setMessage('')
    try {
      await api.post('/v1/consents/accept', { document_type: 'pd_consent', version: '1.0' })
      setMessage('Согласие на обработку ПДн принято')
      setSuccess(true)
      await reloadAll()
      setStep(2)
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'Ошибка')
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

  const acceptPep = async () => {
    if (!pepAccepted) return
    setLoading(true)
    setMessage('')
    try {
      await api.post('/v1/consents/accept', { document_type: 'pep_consent', version: '1.0' })
      setMessage('Согласие на ПЭП принято')
      setSuccess(true)
      await reloadAll()
      setStep(4)
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'Ошибка')
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

  const submitDocument = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!file) {
      setMessage('Выберите фото или PDF паспорта / удостоверения')
      setSuccess(false)
      return
    }
    const normalized = normalizeVerificationUpload(file)
    const validationError = validateVerificationFile(normalized)
    if (validationError) {
      setMessage(validationError)
      setSuccess(false)
      return
    }
    if (!progress?.can_submit_document) {
      setMessage('Сначала завершите шаги: email, согласие ПДн, оферта и ПЭП')
      setSuccess(false)
      return
    }
    setLoading(true)
    setMessage('')
    setSuccess(false)
    try {
      const form = new FormData()
      form.append('document', normalized, normalized.name)
      const res = await api.postForm<{ ok?: boolean; message?: string }>('/v1/verification/submit', form)
      setMessage(res?.message ?? 'Документ отправлен на проверку')
      setSuccess(true)
      setFile(null)
      await reloadAll()
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'Не удалось отправить документ')
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

  const docStatus = progress?.document_status ?? ''

  const startLegalSubscription = async () => {
    setSubLoading(true)
    setMessage('')
    try {
      const res = await api.post<{ confirmation_url?: string }>('/v1/subscriptions/legal/start', {})
      if (res?.confirmation_url) {
        window.location.href = res.confirmation_url
      } else {
        setMessage('Не удалось создать платёж. Попробуйте позже.')
        setSuccess(false)
      }
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'Ошибка оплаты')
      setSuccess(false)
    } finally {
      setSubLoading(false)
    }
  }

  const verificationDoc = findLegalDoc('verification')
  const pdDoc = findLegalDoc('pd-consent')
  const offerDoc = findLegalDoc('public-offer')
  const pepDoc = findLegalDoc('pep')
  const subscriptionDoc = findLegalDoc('subscription')

  return (
    <div className="px-5 pt-4 pb-6 max-w-md mx-auto space-y-md">
      <div>
        <h1 className="headline text-2xl font-extrabold text-on-surface">Верификация</h1>
        <p className="text-xs text-on-surface-variant mt-1">
          Уровень {userLevel} из 3 ·{' '}
          {verificationDoc && (
          <Link to={legalDocViewPath(verificationDoc)} className="text-primary">
            Порядок верификации
          </Link>
          )}
        </p>
        <p className="text-xs text-on-surface-variant mt-2">
          Сначала email и согласия, затем загрузка документа. Красное сообщение «не прошёл проверку» означало ошибку
          отправки, а не отказ модератора.
        </p>
      </div>

      <div className="flex gap-1 overflow-x-auto no-scrollbar">
        {STEPS.map((label, i) => (
          <div
            key={label}
            className={`flex-shrink-0 flex-1 min-w-[52px] text-center py-1.5 rounded-lg text-[9px] font-bold uppercase tracking-wider ${
              i === step
                ? 'bg-primary/25 text-primary'
                : i < step
                  ? 'bg-secondary/15 text-secondary'
                  : 'bg-surface-container-highest text-on-surface-variant'
            }`}
          >
            {label}
          </div>
        ))}
      </div>

      {userLevel >= 2 && (
        <div className="rounded-xl border border-secondary/30 bg-secondary/10 p-4 text-sm text-secondary space-y-2">
          <p>Верификация уровня 2 завершена.</p>
          {typeof listingsRemaining === 'number' && listingsRemaining < 999 && (
            <p className="text-on-surface-variant text-xs">
              Осталось публикаций в этом месяце: {listingsRemaining} из 5
            </p>
          )}
        </div>
      )}

      {userLevel >= 2 && userLevel < 3 && (
        <div className="glass-panel rounded-xl p-md space-y-3 border border-primary/20">
          <p className="text-sm font-bold text-on-surface">Уровень 3 — кабинет юрлица</p>
          <p className="text-xs text-on-surface-variant leading-relaxed">
            Подписка 299 ₽/мес через ЮKassa: неограниченная публикация объявлений и расширенный кабинет.
            {subscriptionDoc && (
              <>
                {' '}
                <Link to={legalDocViewPath(subscriptionDoc)} className="text-primary underline">
                  Условия подписки
                </Link>
              </>
            )}
          </p>
          <GradientButton
            variant="cta"
            fullWidth
            disabled={subLoading}
            type="button"
            onClick={() => void startLegalSubscription()}
          >
            {subLoading ? 'Создаём платёж…' : 'Подключить подписку 299 ₽/мес'}
          </GradientButton>
        </div>
      )}

      {userLevel >= 3 && hasLegalSub && (
        <div className="rounded-xl border border-tertiary/30 bg-tertiary/10 p-4 text-sm text-on-surface space-y-1">
          <p className="font-bold">Уровень 3 активен</p>
          <p className="text-xs text-on-surface-variant">Подписка кабинета юрлица оплачена — публикация без лимита.</p>
        </div>
      )}

      {step === 0 && userLevel < 2 && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">
            Шаг 1: укажите email и подтвердите его — без этого документ отправить нельзя.
          </p>
          <label className="block text-xs font-semibold text-on-surface-variant" htmlFor="verification-email">
            Email <span className="text-red-400">*</span>
          </label>
          <input
            id="verification-email"
            type="email"
            required
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            placeholder="name@example.com"
            className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
          />
          <GradientButton
            variant="cta"
            fullWidth
            disabled={!email.trim() || loading}
            type="button"
            onClick={() => void requestEmailCode()}
          >
            Отправить код на email
          </GradientButton>
          {devCodeHint && <p className="text-xs text-warning">{devCodeHint}</p>}
          <input
            value={emailCode}
            onChange={(e) => setEmailCode(e.target.value)}
            placeholder="Код из письма"
            className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm text-center tracking-widest"
          />
          <GradientButton
            variant="soft"
            fullWidth
            disabled={!emailCode.trim() || loading}
            type="button"
            onClick={() => void confirmEmail()}
          >
            Подтвердить email
          </GradientButton>
        </div>
      )}

      {step === 1 && userLevel < 2 && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">Шаг 2: согласие на обработку персональных данных.</p>
          <label className="flex items-start gap-3 cursor-pointer">
            <input
              type="checkbox"
              checked={pdAccepted}
              onChange={(e) => setPdAccepted(e.target.checked)}
              className="mt-1 h-4 w-4 rounded border-white/20 accent-primary shrink-0"
            />
            <span className="text-xs text-on-surface-variant leading-relaxed">
              Даю{' '}
              {pdDoc && (
              <Link
                to={legalDocViewPath(pdDoc)}
                className="text-primary underline"
                onClick={(e) => e.stopPropagation()}
              >
                согласие на обработку персональных данных
              </Link>
              )}
            </span>
          </label>
          <GradientButton
            variant="cta"
            fullWidth
            disabled={!pdAccepted || loading}
            type="button"
            onClick={() => void acceptPdConsent()}
          >
            Принять и продолжить
          </GradientButton>
        </div>
      )}

      {step === 2 && userLevel < 2 && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">Шаг 3: подпишите публичную оферту.</p>
          <label className="flex items-start gap-3 cursor-pointer">
            <input
              type="checkbox"
              checked={offerAccepted}
              onChange={(e) => setOfferAccepted(e.target.checked)}
              className="mt-1 h-4 w-4 rounded border-white/20 accent-primary shrink-0"
            />
            <span className="text-xs text-on-surface-variant leading-relaxed">
              Ознакомлен с{' '}
              {offerDoc && (
              <Link
                to={legalDocViewPath(offerDoc)}
                className="text-primary underline"
                onClick={(e) => e.stopPropagation()}
              >
                публичной офертой
              </Link>
              )}
            </span>
          </label>
          <GradientButton
            variant="cta"
            fullWidth
            disabled={!offerAccepted}
            type="button"
            onClick={() => navigate('/app/offers/sign?return=%2Fapp%2Fverification')}
          >
            Перейти к подписанию оферты
          </GradientButton>
          <button
            type="button"
            className="w-full text-sm text-primary font-semibold"
            onClick={async () => {
              await reloadAll()
              const p = await api.get<VerificationProgress>('/v1/verification/status').catch(() => null)
              if (p?.offer_signed) {
                setStep(3)
                setMessage('Оферта подписана — продолжите с согласия на ПЭП')
                setSuccess(true)
              } else {
                setMessage('Сначала подпишите оферту на отдельной странице')
                setSuccess(false)
              }
            }}
          >
            Я подписал оферту → далее
          </button>
        </div>
      )}

      {step === 3 && userLevel < 2 && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">Шаг 4: согласие на простую электронную подпись актов (ПЭП).</p>
          <label className="flex items-start gap-3 cursor-pointer">
            <input
              type="checkbox"
              checked={pepAccepted}
              onChange={(e) => setPepAccepted(e.target.checked)}
              className="mt-1 h-4 w-4 rounded border-white/20 accent-primary shrink-0"
            />
            <span className="text-xs text-on-surface-variant leading-relaxed">
              Принимаю{' '}
              {pepDoc && (
              <Link
                to={legalDocViewPath(pepDoc)}
                className="text-primary underline"
                onClick={(e) => e.stopPropagation()}
              >
                согласие на ПЭП
              </Link>
              )}
            </span>
          </label>
          <GradientButton
            variant="cta"
            fullWidth
            disabled={!pepAccepted || loading}
            type="button"
            onClick={() => void acceptPep()}
          >
            Принять и перейти к документу
          </GradientButton>
        </div>
      )}

      {step === 4 && userLevel < 2 && (
        <>
          {docStatus === 'pending' && (
            <div className="rounded-xl border border-primary/30 bg-primary/10 p-4 text-sm text-on-surface">
              Документ на проверке у модератора. После одобрения уровень 2 активируется автоматически (если все шаги
              выше выполнены).
            </div>
          )}
          {docStatus === 'rejected' && (
            <div className="rounded-xl border border-red-500/30 bg-red-500/10 p-4 text-sm text-red-200">
              Документ отклонён модератором. Загрузите новый файл.
            </div>
          )}
          {docStatus === 'verified' && (
            <div className="rounded-xl border border-secondary/30 bg-secondary/10 p-4 text-sm text-secondary">
              Документ одобрен.
            </div>
          )}
          {docStatus !== 'pending' && (
            <div className="glass-panel rounded-xl p-md space-y-3">
              <p className="text-sm text-on-surface-variant">
                Шаг 5: прикрепите фото паспорта или удостоверения, либо PDF-скан. Доступно после email, ПДн, оферты и ПЭП.
              </p>
              <p className="text-xs text-on-surface-variant">
                Форматы: JPG, PNG, WEBP, HEIC или PDF · до 25 МБ
              </p>
              {!progress?.can_submit_document && docStatus !== 'verified' && (
                <p className="text-xs text-amber-300/90">
                  Завершите предыдущие шаги — кнопка отправки станет активной, когда всё готово.
                </p>
              )}
              <form onSubmit={submitDocument} className="space-y-3">
                <input
                  ref={photoInputRef}
                  type="file"
                  accept={VERIFICATION_PHOTO_ACCEPT}
                  className="hidden"
                  onChange={(e) => {
                    onPickVerificationFile(e.currentTarget.files?.[0] ?? null)
                    e.currentTarget.value = ''
                  }}
                />
                <input
                  ref={pdfInputRef}
                  type="file"
                  accept={VERIFICATION_PDF_ACCEPT}
                  className="hidden"
                  onChange={(e) => {
                    onPickVerificationFile(e.currentTarget.files?.[0] ?? null)
                    e.currentTarget.value = ''
                  }}
                />

                <div className="grid grid-cols-2 gap-2">
                  <button
                    type="button"
                    onClick={() => photoInputRef.current?.click()}
                    className="flex flex-col items-center gap-2 p-4 rounded-xl border-2 border-dashed border-white/10 bg-surface-container-highest hover:border-primary/40 transition-colors"
                  >
                    <Icon name="photo_camera" size={28} className="text-primary" />
                    <span className="text-xs font-semibold text-on-surface text-center">Фото</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => pdfInputRef.current?.click()}
                    className="flex flex-col items-center gap-2 p-4 rounded-xl border-2 border-dashed border-white/10 bg-surface-container-highest hover:border-primary/40 transition-colors"
                  >
                    <Icon name="picture_as_pdf" size={28} className="text-primary" />
                    <span className="text-xs font-semibold text-on-surface text-center">PDF</span>
                  </button>
                </div>

                {file && (
                  <div className="rounded-xl border border-primary/30 bg-primary/5 p-3 space-y-2">
                    <div className="flex items-center gap-2">
                      <Icon
                        name={verificationFileKind(file) === 'pdf' ? 'picture_as_pdf' : 'image'}
                        size={20}
                        className="text-primary shrink-0"
                      />
                      <span className="text-sm font-medium text-on-surface truncate">{file.name}</span>
                    </div>
                    {filePreviewUrl && (
                      <img
                        src={filePreviewUrl}
                        alt="Предпросмотр"
                        className="max-h-40 rounded-lg mx-auto object-contain"
                      />
                    )}
                    <button
                      type="button"
                      className="text-xs text-on-surface-variant underline"
                      onClick={() => setFile(null)}
                    >
                      Выбрать другой файл
                    </button>
                  </div>
                )}
                <GradientButton
                  variant="cta"
                  fullWidth
                  disabled={!file || !progress?.can_submit_document || loading}
                  type="submit"
                >
                  {loading ? 'Отправляем…' : 'Отправить на проверку'}
                </GradientButton>
              </form>
            </div>
          )}
        </>
      )}

      {message && (
        <div
          className={`rounded-xl p-3 text-sm border ${
            success ? 'bg-secondary/10 border-secondary/30 text-secondary' : 'bg-red-500/10 border-red-500/30 text-red-300'
          }`}
        >
          {message}
        </div>
      )}

      <Link
        to="/app/legal"
        state={navigationReturnTo(location.pathname, location.search)}
        className="block text-center text-sm text-primary font-semibold"
      >
        Юридические документы →
      </Link>
    </div>
  )
}
