import { useCallback, useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { GradientButton } from '../ui/GradientButton'

type LegalStatus = {
  filled?: boolean
  complete?: boolean
  company_name?: string
  inn?: string
  ogrn?: string
  legal_address?: string
  signatory_title?: string
  signatory_name?: string
  checklist?: Record<string, string>
}

type Props = {
  onSaved?: () => void
}

export function LegalEntityForm({ onSaved }: Props) {
  const { t } = useTranslation()
  const [status, setStatus] = useState<LegalStatus | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [success, setSuccess] = useState<string | null>(null)

  const [companyName, setCompanyName] = useState('')
  const [inn, setInn] = useState('')
  const [ogrn, setOgrn] = useState('')
  const [legalAddress, setLegalAddress] = useState('')
  const [signatoryTitle, setSignatoryTitle] = useState(() => t('legal.defaultTitle'))
  const [signatoryName, setSignatoryName] = useState('')

  const reload = useCallback(async () => {
    const st = await api.get<LegalStatus>('/v1/legal-entity/profile').catch(() => null)
    setStatus(st)
    if (st?.filled) {
      setCompanyName(st.company_name || '')
      setInn((st.inn || '').replace(/\D/g, ''))
      setOgrn((st.ogrn || '').replace(/\D/g, ''))
      setLegalAddress(st.legal_address || '')
      setSignatoryTitle(st.signatory_title || t('legal.defaultTitle'))
      setSignatoryName(st.signatory_name || '')
    }
  }, [t])

  useEffect(() => {
    void reload()
  }, [reload])

  const save = async () => {
    setBusy(true)
    setError(null)
    setSuccess(null)
    try {
      const res = await api.post<{ ok?: boolean; message?: string; error?: string }>(
        '/v1/legal-entity/profile',
        {
          company_name: companyName.trim(),
          inn: inn.replace(/\D/g, ''),
          ogrn: ogrn.replace(/\D/g, ''),
          legal_address: legalAddress.trim(),
          signatory_title: signatoryTitle.trim(),
          signatory_name: signatoryName.trim(),
        },
      )
      if (res.error) {
        setError(res.message || res.error)
        return
      }
      setSuccess(res.message || t('legal.saved'))
      await reload()
      onSaved?.()
    } catch (e) {
      setError(e instanceof Error ? e.message : t('legal.saveFailed'))
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="space-y-3">
      <div className="glass-panel rounded-xl p-md space-y-2">
        <p className="text-sm font-bold text-on-surface">{t('legal.entityTitle')}</p>
        <p className="text-xs text-on-surface-variant leading-relaxed">{t('legal.entityHint')}</p>
        {status?.complete && (
          <p className="text-xs text-secondary font-semibold">{t('legal.entityComplete')}</p>
        )}
      </div>

      <div className="glass-panel rounded-xl p-md space-y-3">
        <input
          value={companyName}
          onChange={(e) => setCompanyName(e.target.value)}
          placeholder={t('legal.companyPlaceholder')}
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
        />
        <input
          value={inn}
          onChange={(e) => setInn(e.target.value.replace(/\D/g, '').slice(0, 12))}
          placeholder={t('legal.innPlaceholder')}
          inputMode="numeric"
          maxLength={12}
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
        />
        <input
          value={ogrn}
          onChange={(e) => setOgrn(e.target.value.replace(/\D/g, '').slice(0, 15))}
          placeholder={t('legal.ogrnPlaceholder')}
          inputMode="numeric"
          maxLength={15}
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
        />
        <textarea
          value={legalAddress}
          onChange={(e) => setLegalAddress(e.target.value)}
          placeholder={t('legal.addressPlaceholder')}
          rows={2}
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
        />
        <input
          value={signatoryTitle}
          onChange={(e) => setSignatoryTitle(e.target.value)}
          placeholder={t('legal.titlePlaceholder')}
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
        />
        <input
          value={signatoryName}
          onChange={(e) => setSignatoryName(e.target.value)}
          placeholder={t('legal.signatoryPlaceholder')}
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
        />
      </div>

      {error && (
        <div className="rounded-xl bg-red-500/10 border border-red-500/30 p-3 text-sm text-red-300">{error}</div>
      )}
      {success && (
        <div className="rounded-xl bg-secondary/10 border border-secondary/30 p-3 text-sm text-secondary">{success}</div>
      )}

      <GradientButton fullWidth variant="cta" disabled={busy} onClick={() => void save()}>
        {busy ? t('legal.saving') : t('legal.saveEntity')}
      </GradientButton>
    </div>
  )
}
