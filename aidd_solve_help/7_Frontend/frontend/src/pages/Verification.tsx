import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { RussianDateOfBirth } from '../components/RussianDateOfBirth'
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

/** ФИО → email → согласия (ПДн+оферта+ПЭП) → документ. ИНН/реквизиты — только при выводе средств. */
const STEP_KEYS = ['fio', 'email', 'consents', 'document'] as const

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
  hasFio: boolean,
): number {
  if (level >= 2) return 3
  if (!hasFio) return 0
  if (!p) return hasFio ? 1 : 0
  if (!p.email_verified) return 1
  if (!p.pd_consent || !p.offer_signed || !p.pep_consent) return 2
  return 3
}

function isValidEmail(value: string): boolean {
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value.trim())
}

export default function Verification() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const location = useLocation()
  const [searchParams, setSearchParams] = useSearchParams()
  const [step, setStep] = useState(0)
  const [files, setFiles] = useState<File[]>([])
  const [nickname, setNickname] = useState('')
  const [firstName, setFirstName] = useState('')
  const [lastName, setLastName] = useState('')
  const [middleName, setMiddleName] = useState('')
  const [dateOfBirth, setDateOfBirth] = useState('')
  const [email, setEmail] = useState('')
  const [emailCode, setEmailCode] = useState('')
  const [devCodeHint, setDevCodeHint] = useState('')
  const [pdAccepted, setPdAccepted] = useState(false)
  const [pepAccepted, setPepAccepted] = useState(false)
  const [offerAccepted, setOfferAccepted] = useState(false)
  const [loading, setLoading] = useState(false)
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

  const hasFio = Boolean(
    nickname.trim() && firstName.trim() && lastName.trim() && middleName.trim() && dateOfBirth.trim(),
  )

  const steps = useMemo(
    () => STEP_KEYS.map((key) => t(`verification.steps.${key}`)),
    [t],
  )

  const stepHints = useMemo(
    () => STEP_KEYS.map((key) => t(`verification.stepHints.${key}`)),
    [t],
  )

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
        errors.push(t('verification.msg.maxFiles', { max: VERIFICATION_MAX_FILES }))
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
        middle_name?: string
        nickname?: string
        display_name?: string
        date_of_birth?: string | null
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
    if (u?.nickname?.trim()) setNickname(u.nickname.trim())
    else if (u?.display_name?.trim()) setNickname(u.display_name.trim())
    if (u?.first_name) setFirstName(u.first_name)
    if (u?.last_name) setLastName(u.last_name)
    if (u?.middle_name) setMiddleName(u.middle_name)
    if (u?.date_of_birth) setDateOfBirth(u.date_of_birth.slice(0, 10))
    const fioOk = Boolean(
      (u?.nickname?.trim() || u?.display_name?.trim()) &&
        u?.first_name?.trim() &&
        u?.last_name?.trim() &&
        u?.middle_name?.trim() &&
        u?.date_of_birth?.trim(),
    )
    const p = await api.get<VerificationProgress>('/v1/verification/status').catch(() => null)
    setProgress(p)
    if (!opts?.keepStep) {
      setStep(computeStep(p, lvl, fioOk))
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
    if (searchParams.get('offer_signed') !== '1') return
    void (async () => {
      await reloadAll()
      setStep(3)
      setMessage(t('verification.msg.offerSignedDoc'))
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
    if (i === 2) return Boolean(progress.pd_consent && progress.offer_signed && progress.pep_consent)
    if (i === 3) return progress.document_status === 'pending' || progress.document_status === 'verified'
    return false
  }

  const maxReachable = (): number => {
    if (userLevel >= 2) return 3
    for (let i = 0; i < STEP_KEYS.length; i++) {
      if (!stepDone(i)) return i
    }
    return STEP_KEYS.length - 1
  }

  const goToStep = (i: number) => {
    if (userLevel >= 2) return
    if (i > maxReachable()) {
      setMessage(t('verification.finishPrevious'))
      setSuccess(false)
      return
    }
    setStep(i)
    setMessage('')
  }

  const saveFio = async () => {
    if (!nickname.trim() || !firstName.trim() || !lastName.trim() || !middleName.trim()) {
      setMessage(t('verification.msg.fioRequired'))
      setSuccess(false)
      return
    }
    if (!dateOfBirth.trim() || !/^\d{4}-\d{2}-\d{2}$/.test(dateOfBirth.trim())) {
      setMessage(t('verification.msg.dobRequired'))
      setSuccess(false)
      return
    }
    setLoading(true)
    setMessage('')
    try {
      await api.patch('/v1/users/me', {
        nickname: nickname.trim(),
        first_name: firstName.trim(),
        last_name: lastName.trim(),
        middle_name: middleName.trim(),
        date_of_birth: dateOfBirth.trim(),
      })
      setMessage(t('verification.msg.fioSaved'))
      setSuccess(true)
      await reloadAll()
      setStep(1)
    } catch (err) {
      setMessage(err instanceof Error ? err.message : t('verification.msg.fioSaveFail'))
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

  const requestEmailCode = async () => {
    const trimmed = email.trim()
    if (!trimmed) {
      setMessage(t('verification.msg.emailRequired'))
      setSuccess(false)
      return
    }
    if (!isValidEmail(trimmed)) {
      setMessage(t('verification.msg.emailInvalid'))
      setSuccess(false)
      return
    }
    setLoading(true)
    setMessage('')
    try {
      const res = await api.post<{ dev_code?: string; message?: string }>('/v1/users/me/email/request-verify', {
        email: trimmed,
      })
      setMessage(res?.message ?? t('verification.msg.codeSent'))
      if (res?.dev_code) setDevCodeHint(t('verification.devCode', { code: res.dev_code }))
      setSuccess(true)
    } catch (err) {
      setMessage(err instanceof Error ? err.message : t('verification.msg.sendFail'))
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

  const confirmEmail = async () => {
    if (!emailCode.trim()) {
      setMessage(t('verification.msg.codeRequired'))
      setSuccess(false)
      return
    }
    setLoading(true)
    setMessage('')
    try {
      await api.post('/v1/users/me/email/confirm', { code: emailCode })
      setMessage(t('verification.msg.emailConfirmed'))
      setSuccess(true)
      await reloadAll()
      setStep(2)
    } catch (err) {
      setMessage(err instanceof Error ? err.message : t('verification.msg.wrongCode'))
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
      setMessage(t('verification.msg.consentsRequired'))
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
        setMessage(t('verification.msg.consentsAcceptedSign'))
        setSuccess(true)
        navigate('/app/offers/sign?return=%2Fapp%2Fverification')
        return
      }
      setMessage(t('verification.msg.consentsAcceptedDoc'))
      setSuccess(true)
      await reloadAll()
      setStep(3)
    } catch (err) {
      setMessage(err instanceof Error ? err.message : t('verification.msg.consentsSaveFail'))
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

  const submitDocument = async (e: React.FormEvent) => {
    e.preventDefault()
    if (files.length === 0) {
      setMessage(t('verification.msg.docRequired'))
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
        : t('verification.finishPreviousSteps')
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
      setMessage(res?.message ?? t('verification.msg.docSubmitted'))
      setSuccess(true)
      setFiles([])
      await reloadAll()
    } catch (err) {
      setMessage(err instanceof Error ? err.message : t('verification.msg.docSubmitFail'))
      setSuccess(false)
    } finally {
      setLoading(false)
    }
  }

  const docStatus = progress?.document_status ?? ''

  const verificationDoc = findLegalDoc('verification')
  const pdDoc = findLegalDoc('pd-consent')
  const offerDoc = findLegalDoc('public-offer')
  const pepDoc = findLegalDoc('pep')

  const stepHint = stepHints[step] ?? stepHints[stepHints.length - 1]

  return (
    <div className="px-5 pt-4 pb-6 max-w-md mx-auto space-y-md">
      <div>
        <button
          type="button"
          onClick={() => {
            if (window.history.length > 1) navigate(-1)
            else navigate('/app')
          }}
          className="inline-flex items-center gap-1 text-sm text-on-surface-variant hover:text-on-surface mb-2"
          aria-label={t('verification.backAria')}
        >
          <Icon name="arrow_back" size={18} />
          <span>{t('verification.back')}</span>
        </button>
        <h1 className="headline text-2xl font-extrabold text-on-surface">{t('verification.title')}</h1>
        <p className="text-xs text-on-surface-variant mt-1">
          {t('verification.levelOf', { level: userLevel })} ·{' '}
          {verificationDoc && (
            <Link to={legalDocViewPath(verificationDoc)} className="text-primary">
              {t('verification.verificationOrder')}
            </Link>
          )}
        </p>
        {userLevel < 2 && (
          <p className="text-xs text-on-surface-variant mt-2">{t('verification.stepsHint')}</p>
        )}
      </div>

      <div className="flex gap-1 overflow-x-auto no-scrollbar">
        {steps.map((label, i) => {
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
          <p>{t('verification.levelCompleted', { level: userLevel >= 3 ? '3' : '2' })}</p>
          {typeof listingsRemaining === 'number' && listingsRemaining < 999 && userLevel < 3 && (
            <p className="text-on-surface-variant text-xs">
              {t('verification.listingsRemaining', { count: listingsRemaining })}
            </p>
          )}
        </div>
      )}

      {(userLevel >= 2 || hasLegalSub) && (
        <div className="rounded-xl border border-tertiary/30 bg-tertiary/10 p-4 text-sm text-on-surface space-y-1">
          <p className="font-bold">{t('verification.level3Active')}</p>
          <p className="text-xs text-on-surface-variant">
            {t('verification.level3ActiveHint')}
          </p>
        </div>
      )}

      {step === 0 && userLevel < 2 && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">{t('verification.fioHint')}</p>
          <label className="block text-xs font-semibold text-on-surface-variant" htmlFor="ver-nick">
            {t('verification.nickname')} <span className="text-red-400">{t('verification.required')}</span>
          </label>
          <input
            id="ver-nick"
            value={nickname}
            onChange={(e) => setNickname(e.target.value)}
            placeholder={t('verification.nicknamePlaceholder')}
            maxLength={80}
            className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
          />
          <p className="text-[10px] text-on-surface-variant -mt-1">{t('verification.nicknameHint')}</p>
          <label className="block text-xs font-semibold text-on-surface-variant" htmlFor="ver-last">
            {t('verification.lastName')} <span className="text-red-400">{t('verification.required')}</span>
          </label>
          <input
            id="ver-last"
            value={lastName}
            onChange={(e) => setLastName(e.target.value)}
            placeholder={t('verification.lastNamePlaceholder')}
            className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
          />
          <label className="block text-xs font-semibold text-on-surface-variant" htmlFor="ver-first">
            {t('verification.firstName')} <span className="text-red-400">{t('verification.required')}</span>
          </label>
          <input
            id="ver-first"
            value={firstName}
            onChange={(e) => setFirstName(e.target.value)}
            placeholder={t('verification.firstNamePlaceholder')}
            className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
          />
          <label className="block text-xs font-semibold text-on-surface-variant" htmlFor="ver-middle">
            {t('verification.middleName')} <span className="text-red-400">{t('verification.required')}</span>
          </label>
          <input
            id="ver-middle"
            value={middleName}
            onChange={(e) => setMiddleName(e.target.value)}
            placeholder={t('verification.middleNamePlaceholder')}
            className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
          />
          <label className="block text-xs font-semibold text-on-surface-variant">
            {t('verification.dateOfBirth')} <span className="text-red-400">{t('verification.required')}</span>
          </label>
          <RussianDateOfBirth value={dateOfBirth} onChange={setDateOfBirth} required />
          <p className="text-[10px] text-on-surface-variant">{t('verification.dobHint')}</p>
          <GradientButton
            variant="cta"
            fullWidth
            disabled={
              !nickname.trim() ||
              !firstName.trim() ||
              !lastName.trim() ||
              !middleName.trim() ||
              !dateOfBirth.trim() ||
              loading
            }
            type="button"
            onClick={() => void saveFio()}
          >
            {t('verification.saveAndContinue')}
          </GradientButton>
        </div>
      )}

      {step === 1 && userLevel < 2 && progress?.email_verified && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-secondary font-semibold">
            {t('verification.emailVerified', {
              vkSuffix: vkLinked ? t('verification.vkSuffix') : '',
              email: email || progress.email,
            })}
          </p>
          <GradientButton
            variant="cta"
            fullWidth
            type="button"
            onClick={() => {
              setStep(2)
              setMessage(t('verification.msg.goToConsents'))
              setSuccess(true)
            }}
          >
            {t('verification.nextConsents')}
          </GradientButton>
        </div>
      )}

      {step === 1 && userLevel < 2 && !progress?.email_verified && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">{t('verification.emailStepHint')}</p>
          <label className="block text-xs font-semibold text-on-surface-variant" htmlFor="verification-email">
            {t('verification.emailLabel')} <span className="text-red-400">{t('verification.required')}</span>
          </label>
          <input
            id="verification-email"
            type="email"
            required
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            placeholder={t('verification.emailPlaceholder')}
            className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
          />
          <GradientButton
            variant="cta"
            fullWidth
            disabled={!email.trim() || loading}
            type="button"
            onClick={() => void requestEmailCode()}
          >
            {t('verification.sendCode')}
          </GradientButton>
          {devCodeHint && <p className="text-xs text-warning">{devCodeHint}</p>}
          <input
            value={emailCode}
            onChange={(e) => setEmailCode(e.target.value)}
            placeholder={t('verification.codePlaceholder')}
            className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm text-center tracking-widest"
          />
          <GradientButton
            variant="soft"
            fullWidth
            disabled={!emailCode.trim() || loading}
            type="button"
            onClick={() => void confirmEmail()}
          >
            {t('verification.confirmEmail')}
          </GradientButton>
        </div>
      )}

      {step === 2 && userLevel < 2 && (
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">
            {vkLinked && progress?.pd_consent && progress?.offer_signed
              ? t('verification.consentsVkHint')
              : t('verification.consentsHint')}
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
                {t('verification.pdConsentPrefix')}{' '}
                {pdDoc && (
                  <Link to={legalDocViewPath(pdDoc)} className="text-primary underline" onClick={(e) => e.stopPropagation()}>
                    {t('verification.pdConsentLink')}
                  </Link>
                )}
                {t('verification.pdConsentSuffix')}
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
                {t('verification.offerPrefix')}{' '}
                {offerDoc && (
                  <Link to={legalDocViewPath(offerDoc)} className="text-primary underline" onClick={(e) => e.stopPropagation()}>
                    {t('verification.offerLink')}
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
                {t('verification.pepPrefix')}{' '}
                {pepDoc && (
                  <Link to={legalDocViewPath(pepDoc)} className="text-primary underline" onClick={(e) => e.stopPropagation()}>
                    {t('verification.pepLink')}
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
            {progress?.offer_signed || offerAccepted ? t('verification.acceptContinue') : t('verification.acceptAndSignOffer')}
          </GradientButton>
        </div>
      )}

      {step === 3 && userLevel < 2 && (
        <>
          {docStatus === 'pending' && (
            <div className="rounded-xl border border-primary/30 bg-primary/10 p-4 text-sm text-on-surface">
              {t('verification.docPending')}
            </div>
          )}
          {docStatus === 'rejected' && (
            <div className="rounded-xl border border-red-500/30 bg-red-500/10 p-4 text-sm text-red-200">
              {t('verification.docRejected')}
            </div>
          )}
          {docStatus === 'verified' && (
            <div className="rounded-xl border border-secondary/30 bg-secondary/10 p-4 text-sm text-secondary">
              <p className="font-semibold">{t('verification.docApproved')}</p>
            </div>
          )}
          {docStatus !== 'pending' && docStatus !== 'verified' && (
            <div className="glass-panel rounded-xl p-md space-y-3">
              <p className="text-sm text-on-surface-variant">
                {t('verification.docStepHint', { max: VERIFICATION_MAX_FILES })}
              </p>
              {!progress?.can_submit_document && (
                <div className="rounded-lg border border-amber-500/30 bg-amber-500/10 p-3 space-y-2">
                  <p className="text-xs font-semibold text-amber-200">{t('verification.finishFirst')}</p>
                  <ul className="text-xs text-amber-100/90 list-disc pl-4 space-y-0.5">
                    {(progress?.submit_blockers?.length
                      ? progress.submit_blockers
                      : [t('verification.finishPreviousSteps')]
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
                    <span className="text-xs font-semibold text-on-surface text-center">{t('verification.photo')}</span>
                  </button>
                  <button
                    type="button"
                    disabled={files.length >= VERIFICATION_MAX_FILES}
                    onClick={() => pdfInputRef.current?.click()}
                    className="flex flex-col items-center gap-2 p-4 rounded-xl border-2 border-dashed border-white/10 bg-surface-container-highest hover:border-primary/40 transition-colors disabled:opacity-40"
                  >
                    <Icon name="picture_as_pdf" size={28} className="text-primary" />
                    <span className="text-xs font-semibold text-on-surface text-center">{t('verification.pdf')}</span>
                  </button>
                </div>
                {files.length > 0 && (
                  <div className="space-y-2">
                    <p className="text-xs text-on-surface-variant">
                      {t('verification.selectedFiles', { count: files.length, max: VERIFICATION_MAX_FILES })}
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
                            {t('verification.remove')}
                          </button>
                        </div>
                        {filePreviewUrls[index] && (
                          <img
                            src={filePreviewUrls[index]!}
                            alt={t('verification.previewAlt')}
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
                  {loading ? t('verification.submitting') : t('verification.submitDoc')}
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
        {t('verification.legalDocsLink')}
      </Link>
    </div>
  )
}
