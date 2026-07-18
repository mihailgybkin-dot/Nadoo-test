import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { api } from '../auth'
import { findLegalDoc, legalDocViewPath, navigationReturnTo } from '../lib/legalDocs'
import {
  normalizeVerificationUpload,
  validateVerificationFile,
  verificationFileKind,
  VERIFICATION_MAX_FILES,
  VERIFICATION_PDF_ACCEPT,
  VERIFICATION_PHOTO_ACCEPT,
} from '../lib/verificationUpload'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'
import {
  BeneficiaryDetailsForm,
  readInnDraft,
  writeInnDraft,
} from '../components/BeneficiaryDetailsForm'

/** ФИО → email → ИНН → выплаты → согласия (ПДн+оферта+ПЭП) → документ */
const STEPS = ['ФИО', 'Email', 'ИНН', 'Выплаты', 'Согласия', 'Документ'] as const

type VerificationProgress = {
  email?: string
  email_filled?: boolean
  email_verified?: boolean
  beneficiary_registered?: boolean
  pd_consent?: boolean
  offer_signed?: boolean
  pep_consent?: boolean
  document_status?: string
  verification_status?: string
  can_submit_document?: boolean
  submit_blockers?: string[]
  max_files?: number
}

function computeStep(
  p: VerificationProgress | null,
  level: number,
  draftInn: string,
  hasFio: boolean,
): number {
  if (level >= 2) return 5
  if (!hasFio) return 0
  if (!p) return hasFio ? 1 : 0
  if (!p.email_verified) return 1
  if (!p.beneficiary_registered) {
    const innLen = draftInn.replace(/\D/g, '').length
    if (innLen === 10 || innLen === 12) return 3
    return 2
  }
  if (!p.pd_consent || !p.offer_signed || !p.pep_consent) return 4
  return 5
}

function isValidEmail(value: string): boolean {
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value.trim())
}

export default function Verification() {
  const navigate = useNavigate()
  const location = useLocation()
  const [searchParams, setSearchParams] = useSearchParams()
  const [step, setStep] = useState(0)
  const [draftInn, setDraftInn] = useState(() => readInnDraft())
  const [files, setFiles] = useState<File[]>([])
  const [firstName, setFirstName] = useState('')
  const [lastName, setLastName] = useState('')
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
  const [vkLinked, setVkLinked] = useState(false)
  const photoInputRef = useRef<HTMLInputElement>(null)
  const pdfInputRef = useRef<HTMLInputElement>(null)
  const [filePreviewUrls, setFilePreviewUrls] = useState<(string | null)[]>([])

  const hasFio = Boolean(firstName.trim() && lastName.trim())

  useEffect(() => {
    const urls = files.map((f) => (verificationFileKind(f) === 'photo' ? URL.createObjectURL(f) : null))
    setFilePreviewUrls(urls)
    return () => {
      urls.forEach((u) => {
        if (u) URL.revokeObjectURL(u)
      })
    }
  }, [files])

  const onPickVerificationFiles = (pickedList: FileList | File[] | null) => {
    if (!pickedList || pickedList.length === 0) return
    const incoming = Array.from(pickedList)
    const next = [...files]
    const errors: string[] = []
    for (const raw of incoming) {
      if (next.length >= VERIFICATION_MAX_FILES) {
        errors.push(`Можно прикрепить не больше ${VERIFICATION_MAX_FILES} файлов`)
        break
      }
      const normalized = normalizeVerificationUpload(raw)
      const err = validateVerificationFile(normalized)
      if (err) {
        errors.push(`${normalized.name}: ${err}`)
        continue
      }
      const dup = next.some((f) => f.name === normalized.name && f.size === normalized.size)
      if (dup) continue
      next.push(normalized)
    }
    setFiles(next)
    if (errors.length) {
      setMessage(errors[0])
      setSuccess(false)
    } else {
      setMessage('')
      setSuccess(false)
    }
  }

  const removeFileAt = (index: number) => {
    setFiles((prev) => prev.filter((_, i) => i !== index))
  }

  const reloadAll = useCallback(async (opts?: { keepStep?: boolean }) => {
    const u = await api
      .get<{
        verification_level?: number
        email?: string
        first_name?: string
        last_name?: string
        listings_remaining_this_month?: number
        vk_linked?: boolean
        email_verified?: boolean
      }>('/v1/users/me')
      .catch(() => null)
    const lvl = u?.verification_level ?? 1
    setUserLevel(lvl)
    setListingsRemaining(u?.listings_remaining_this_month)
    setVkLinked(Boolean(u?.vk_linked))
    if (u?.email) setEmail(u.email)
    if (u?.first_name) setFirstName(u.first_name)
    if (u?.last_name) setLastName(u.last_name)
    const fioOk = Boolean(u?.first_name?.trim() && u?.last_name?.trim())
    const p = await api.get<VerificationProgress>('/v1/verification/status').catch(() => null)
    setProgress(p)
    const inn = readInnDraft()
    setDraftInn(inn)
    if (!opts?.keepStep) {
      setStep(computeStep(p, lvl, inn, fioOk))
    }
    if (p?.pd_consent) setPdAccepted(true)
    if (p?.pep_consent) setPepAccepted(true)
    if (p?.offer_signed) setOfferAccepted(true)
    if (lvl >= 2) {
      const sub = await api.get<{ has_active_subscription?: boolean }>('/v1/subscriptions/legal/status').catch(() => null)
      setHasLegalSub(Boolean(sub?.has_active_subscription))
    }
    return { u, p, lvl }
  }, [])

  useEffect(() => {
    void reloadAll()
  }, [reloadAll])

  useEffect(() => {
    if (location.hash === '#beneficiary' && userLevel < 2) {
      setStep(progress?.beneficiary_registered ? 3 : 2)
    }
  }, [location.hash, userLevel, progress?.beneficiary_registered])

  useEffect(() => {
    if (searchParams.get('offer_signed') !== '1') return
    void (async () => {
      await reloadAll()
      setStep(5)
      setMessage('Согласия приняты — загрузите документ')
      setSuccess(true)
      searchParams.delete('offer_signed')
      setSearchParams(searchParams, { replace: true })
    })()
  }, [searchParams, setSearchParams, reloadAll])

  useEffect(() => {
    const onVisible = () => {
      if (document.visibilityState === 'visible') void reloadAll({ keepStep: true })
    }
    document.addEventListener('visibilitychange', onVisible)
    return () => document.removeEventListener('visibilitychange', onVisible)
  }, [reloadAll])

  const stepDone = (i: number): boolean => {
    if (i === 0) return hasFio
    if (!progress) return false
    if (i === 1) return Boolean(progress.email_verified)
    if (i === 2) {
      const n = draftInn.replace(/\D/g, '').length
      return Boolean(progress.beneficiary_registered) || n === 10 || n === 12
    }
    if (i === 3) return Boolean(progress.beneficiary_registered)
    if (i === 4) return Boolean(progress.pd_consent && progress.offer_signed && progress.pep_consent)
    if (i === 5) return progress.document_status === 'pending' || progress.document_status === 'verified'
    return false
  }

  const maxReachable = (): number => {
    if (userLevel >= 2) return 5
    for (let i = 0; i < STEPS.length; i++) {
      if (!stepDone(i)) return i
    }
    return STEPS.length - 1
  }

  const goToStep = (i: number) => {
    if (userLevel >= 2) return
    if (i > maxReachable()) {
      setMessage('Сначала завершите предыдущий шаг')
      setSuccess(false)
      return
    }
    setStep(i)
    setMessage('')
  }

  const saveFio = async () => {
    if (!firstName.trim() || !lastName.trim()) {
      setMessage('Укажите имя и фамилию')
      setSuccess(false)
      return
    }
    setLoading(true)
    setMessage('')
    try {
      await api.patch('/v1/users/me', {
        first_name: firstName.trim(),
        last_name: lastName.trim(),
      })
      setMessage('ФИО сохранено — подтвердите email')
      setSuccess(true)
      await reloadAll()
      setStep(1)
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'Не удалось сохранить ФИО')
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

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
      setMessage('Email подтверждён — укажите ИНН')
      setSuccess(true)
      await reloadAll()
      setStep(2)
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'Неверный код')
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

  const acceptAllConsents = async () => {
    const needPd = !progress?.pd_consent
    const needPep = !progress?.pep_consent
    const needOffer = !progress?.offer_signed
    if ((needPd && !pdAccepted) || (needPep && !pepAccepted) || (needOffer && !offerAccepted)) {
      setMessage('Отметьте все оставшиеся согласия')
      setSuccess(false)
      return
    }
    setLoading(true)
    setMessage('')
    try {
      if (needPd) {
        await api.post('/v1/consents/accept', { document_type: 'pd_consent', version: '1.1' })
      }
      if (needPep) {
        await api.post('/v1/consents/accept', { document_type: 'pep_consent', version: '1.1' })
      }
      if (needOffer) {
        setMessage('Согласия приняты — подпишите оферту')
        setSuccess(true)
        navigate('/app/offers/sign?return=%2Fapp%2Fverification')
        return
      }
      setMessage('Все согласия приняты — загрузите документ')
      setSuccess(true)
      await reloadAll()
      setStep(5)
    } catch (err) {
      setMessage(err instanceof Error ? err.message : 'Ошибка сохранения согласий')
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

  const submitDocument = async (e: React.FormEvent) => {
    e.preventDefault()
    if (files.length === 0) {
      setMessage('Выберите фото или PDF паспорта / удостоверения (до 3 файлов)')
      setSuccess(false)
      return
    }
    const normalizedFiles: File[] = []
    for (const file of files) {
      const normalized = normalizeVerificationUpload(file)
      const validationError = validateVerificationFile(normalized)
      if (validationError) {
        setMessage(`${normalized.name}: ${validationError}`)
        setSuccess(false)
        return
      }
      normalizedFiles.push(normalized)
    }
    if (!progress?.can_submit_document) {
      const blockers = progress?.submit_blockers?.length
        ? progress.submit_blockers.join('. ')
        : 'Сначала завершите предыдущие шаги'
      setMessage(blockers)
      setSuccess(false)
      return
    }
    setLoading(true)
    setMessage('')
    setSuccess(false)
    try {
      const form = new FormData()
      for (const f of normalizedFiles) {
        form.append('documents', f, f.name)
      }
      const res = await api.postForm<{ ok?: boolean; message?: string }>('/v1/verification/submit', form)
      setMessage(res?.message ?? 'Документ отправлен на проверку')
      setSuccess(true)
      setFiles([])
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
      const res = await api.post<{ confirmation_url?: string; message?: string; error?: string }>(
        '/v1/subscriptions/legal/start',
        {},
      )
      if (res?.confirmation_url) {
        window.location.href = res.confirmation_url
      } else {
        setMessage(res?.message || 'Не удалось создать платёж. Попробуйте позже.')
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

  const stepHint =
    step === 0
      ? 'Сейчас: укажите ФИО'
      : step === 1
        ? 'Сейчас: подтвердите email'
        : step === 2
          ? 'Сейчас: укажите ИНН'
          : step === 3
            ? 'Сейчас: способ выплат (счёт / СБП / карта)'
            : step === 4
              ? 'Сейчас: согласия ПДн, оферта и ПЭП'
              : 'Сейчас: загрузите документ'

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
        {userLevel < 2 && (
          <p className="text-xs text-on-surface-variant mt-2">
            {vkLinked
              ? 'Вход через VK ID: ФИО, email и согласия уже подтянуты — остались ИНН, выплаты и документ.'
              : 'Шаги по порядку: ФИО → email → ИНН → выплаты → согласия → документ.'}
          </p>
        )}
      </div>

      <div className="flex gap-1 overflow-x-auto no-scrollbar">
        {STEPS.map((label, i) => {
          const reachable = i <= maxReachable()
          return (
            <button
              key={label}
              type="button"
              onClick={() => goToStep(i)}
              disabled={userLevel >= 2 || !reachable}
              className={`flex-shrink-0 flex-1 min-w-[48px] text-center py-1.5 rounded-lg text-[9px] font-bold uppercase tracking-wider transition-colors ${
                i === step
                  ? 'bg-primary/25 text-primary ring-1 ring-primary/40'
                  : stepDone(i)
                    ? 'bg-secondary/15 text-secondary hover:bg-secondary/25'
                    : reachable
                      ? 'bg-surface-container-highest text-on-surface-variant'
                      : 'bg-surface-container-highest/50 text-on-surface-variant/40'
              }`}
            >
              {label}
            </button>
          )
        })}
      </div>
      {userLevel < 2 && <p className="text-[10px] text-primary font-semibold -mt-2">{stepHint}</p>}

      {userLevel >= 2 && (
        <div className="rounded-xl border border-secondary/30 bg-secondary/10 p-4 text-sm text-secondary space-y-2">
          <p>Верификация уровня {userLevel >= 3 ? '3' : '2'} завершена.</p>
          {typeof listingsRemaining === 'number' && listingsRemaining < 999 && userLevel < 3 && (
            <p className="text-on-surface-variant text-xs">
              Осталось публикаций в этом месяце: {listingsRemaining} из 10
            </p>
          )}
        </div>
      )}

      {userLevel >= 2 && userLevel < 3 && (
        <div className="glass-panel rounded-xl p-md space-y-3 border border-primary/20">
          <p className="text-sm font-bold text-on-surface">Уровень 3 — подписка</p>
          <p className="text-xs text-on-surface-variant leading-relaxed">
            До 10 объявлений в месяц бесплатно на уровне 2. Подписка 199 ₽/мес — без лимита публикаций.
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
            {subLoading ? 'Создаём платёж…' : 'Подключить подписку 199 ₽/мес'}
          </GradientButton>
        </div>
      )}

      {(userLevel >= 3 || hasLegalSub) && (
        <div className="rounded-xl border border-tertiary/30 bg-tertiary/10 p-4 text-sm text-on-surface space-y-1">
          <p className="font-bold">Уровень 3 активен</p>
          <p className="text-xs text-on-surface-variant">
            Подписка оплачена — публикация объявлений без лимита.
          </p>
        </div>
      )}

      {step === 0 && userLevel < 2 && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">
            {vkLinked
              ? 'Шаг 1: проверьте ФИО из VK ID — при необходимости поправьте.'
              : 'Шаг 1: укажите ФИО как в паспорте — дальше эти данные подставятся для выплат и документов.'}
          </p>
          <label className="block text-xs font-semibold text-on-surface-variant" htmlFor="ver-last">
            Фамилия <span className="text-red-400">*</span>
          </label>
          <input
            id="ver-last"
            value={lastName}
            onChange={(e) => setLastName(e.target.value)}
            placeholder="Иванов"
            className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
          />
          <label className="block text-xs font-semibold text-on-surface-variant" htmlFor="ver-first">
            Имя <span className="text-red-400">*</span>
          </label>
          <input
            id="ver-first"
            value={firstName}
            onChange={(e) => setFirstName(e.target.value)}
            placeholder="Иван"
            className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
          />
          <GradientButton
            variant="cta"
            fullWidth
            disabled={!firstName.trim() || !lastName.trim() || loading}
            type="button"
            onClick={() => void saveFio()}
          >
            Сохранить и продолжить
          </GradientButton>
        </div>
      )}

      {step === 1 && userLevel < 2 && progress?.email_verified && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-secondary font-semibold">
            Email уже подтверждён{vkLinked ? ' через VK ID' : ''}: {email || progress.email}
          </p>
          <GradientButton
            variant="cta"
            fullWidth
            type="button"
            onClick={() => {
              setStep(2)
              setMessage('Переходим к ИНН')
              setSuccess(true)
            }}
          >
            Далее — ИНН
          </GradientButton>
        </div>
      )}

      {step === 1 && userLevel < 2 && !progress?.email_verified && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">Шаг 2: подтвердите email.</p>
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

      {step === 2 && userLevel < 2 && (
        <BeneficiaryDetailsForm
          embedded
          mode="inn"
          innValue={draftInn}
          onInnReady={(inn) => {
            writeInnDraft(inn)
            setDraftInn(inn)
            setStep(3)
            setMessage('ИНН принят — выберите способ выплат')
            setSuccess(true)
          }}
        />
      )}

      {step === 3 && userLevel < 2 && (
        <div className="space-y-2" id="beneficiary">
          <p className="text-sm text-on-surface-variant px-0.5">
            Шаг 4: один способ выплат — расчётный счёт, СБП или карта.
          </p>
          <BeneficiaryDetailsForm
            embedded
            mode="payout"
            innValue={draftInn}
            onPayoutSaved={() => {
              void (async () => {
                const { p } = await reloadAll()
                if (p?.pd_consent && p?.offer_signed && p?.pep_consent) {
                  setStep(5)
                  setMessage('Реквизиты сохранены — загрузите документ')
                } else {
                  setStep(4)
                  setMessage('Реквизиты сохранены — примите согласия')
                }
                setSuccess(true)
              })()
            }}
          />
        </div>
      )}

      {step === 4 && userLevel < 2 && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">
            {vkLinked && progress?.pd_consent && progress?.offer_signed
              ? 'Шаг: подтвердите согласие на ПЭП (остальные согласия уже приняты при входе через VK).'
              : 'Шаг: отметьте согласия и продолжите.'}
          </p>
          {!progress?.pd_consent && (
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
                  <Link to={legalDocViewPath(pdDoc)} className="text-primary underline" onClick={(e) => e.stopPropagation()}>
                    согласие на обработку ПДн
                  </Link>
                )}
                , в том числе для передачи банку при выплатах.
              </span>
            </label>
          )}
          {!progress?.offer_signed && (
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
                  <Link to={legalDocViewPath(offerDoc)} className="text-primary underline" onClick={(e) => e.stopPropagation()}>
                    публичной офертой
                  </Link>
                )}
              </span>
            </label>
          )}
          {!progress?.pep_consent && (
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
                  <Link to={legalDocViewPath(pepDoc)} className="text-primary underline" onClick={(e) => e.stopPropagation()}>
                    согласие на ПЭП
                  </Link>
                )}
              </span>
            </label>
          )}
          <GradientButton
            variant="cta"
            fullWidth
            disabled={
              loading ||
              (!progress?.pd_consent && !pdAccepted) ||
              (!progress?.offer_signed && !offerAccepted) ||
              (!progress?.pep_consent && !pepAccepted)
            }
            type="button"
            onClick={() => void acceptAllConsents()}
          >
            {progress?.offer_signed || offerAccepted ? 'Принять и продолжить' : 'Принять и подписать оферту'}
          </GradientButton>
        </div>
      )}

      {step === 5 && userLevel < 2 && (
        <>
          {docStatus === 'pending' && (
            <div className="rounded-xl border border-primary/30 bg-primary/10 p-4 text-sm text-on-surface">
              Документ на проверке у модератора. После одобрения уровень 2 активируется автоматически.
            </div>
          )}
          {docStatus === 'rejected' && (
            <div className="rounded-xl border border-red-500/30 bg-red-500/10 p-4 text-sm text-red-200">
              Документ отклонён модератором. Загрузите новый файл.
            </div>
          )}
          {docStatus === 'verified' && (
            <div className="rounded-xl border border-secondary/30 bg-secondary/10 p-4 text-sm text-secondary">
              <p className="font-semibold">Документ одобрен.</p>
            </div>
          )}
          {docStatus !== 'pending' && docStatus !== 'verified' && (
            <div className="glass-panel rounded-xl p-md space-y-3">
              <p className="text-sm text-on-surface-variant">
                Шаг 6: прикрепите до {VERIFICATION_MAX_FILES} файлов — фото паспорта / удостоверения или PDF.
              </p>
              {!progress?.can_submit_document && (
                <div className="rounded-lg border border-amber-500/30 bg-amber-500/10 p-3 space-y-2">
                  <p className="text-xs font-semibold text-amber-200">Сначала завершите:</p>
                  <ul className="text-xs text-amber-100/90 list-disc pl-4 space-y-0.5">
                    {(progress?.submit_blockers?.length
                      ? progress.submit_blockers
                      : ['Завершите предыдущие шаги']
                    ).map((b) => (
                      <li key={b}>{b}</li>
                    ))}
                  </ul>
                </div>
              )}
              <form onSubmit={submitDocument} className="space-y-3">
                <input
                  ref={photoInputRef}
                  type="file"
                  accept={VERIFICATION_PHOTO_ACCEPT}
                  multiple
                  className="hidden"
                  onChange={(e) => {
                    onPickVerificationFiles(e.currentTarget.files)
                    e.currentTarget.value = ''
                  }}
                />
                <input
                  ref={pdfInputRef}
                  type="file"
                  accept={VERIFICATION_PDF_ACCEPT}
                  multiple
                  className="hidden"
                  onChange={(e) => {
                    onPickVerificationFiles(e.currentTarget.files)
                    e.currentTarget.value = ''
                  }}
                />
                <div className="grid grid-cols-2 gap-2">
                  <button
                    type="button"
                    disabled={files.length >= VERIFICATION_MAX_FILES}
                    onClick={() => photoInputRef.current?.click()}
                    className="flex flex-col items-center gap-2 p-4 rounded-xl border-2 border-dashed border-white/10 bg-surface-container-highest hover:border-primary/40 transition-colors disabled:opacity-40"
                  >
                    <Icon name="photo_camera" size={28} className="text-primary" />
                    <span className="text-xs font-semibold text-on-surface text-center">Фото</span>
                  </button>
                  <button
                    type="button"
                    disabled={files.length >= VERIFICATION_MAX_FILES}
                    onClick={() => pdfInputRef.current?.click()}
                    className="flex flex-col items-center gap-2 p-4 rounded-xl border-2 border-dashed border-white/10 bg-surface-container-highest hover:border-primary/40 transition-colors disabled:opacity-40"
                  >
                    <Icon name="picture_as_pdf" size={28} className="text-primary" />
                    <span className="text-xs font-semibold text-on-surface text-center">PDF</span>
                  </button>
                </div>
                {files.length > 0 && (
                  <div className="space-y-2">
                    <p className="text-xs text-on-surface-variant">
                      Выбрано: {files.length} / {VERIFICATION_MAX_FILES}
                    </p>
                    {files.map((file, index) => (
                      <div
                        key={`${file.name}-${file.size}-${index}`}
                        className="rounded-xl border border-primary/30 bg-primary/5 p-3 space-y-2"
                      >
                        <div className="flex items-center gap-2">
                          <Icon
                            name={verificationFileKind(file) === 'pdf' ? 'picture_as_pdf' : 'image'}
                            size={20}
                            className="text-primary shrink-0"
                          />
                          <span className="text-sm font-medium text-on-surface truncate flex-1">{file.name}</span>
                          <button
                            type="button"
                            className="text-xs text-on-surface-variant underline shrink-0"
                            onClick={() => removeFileAt(index)}
                          >
                            Убрать
                          </button>
                        </div>
                        {filePreviewUrls[index] && (
                          <img
                            src={filePreviewUrls[index]!}
                            alt="Предпросмотр"
                            className="max-h-40 rounded-lg mx-auto object-contain"
                          />
                        )}
                      </div>
                    ))}
                  </div>
                )}
                <GradientButton
                  variant="cta"
                  fullWidth
                  disabled={files.length === 0 || !progress?.can_submit_document || loading}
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
