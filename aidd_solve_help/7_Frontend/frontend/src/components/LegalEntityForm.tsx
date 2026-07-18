import { useCallback, useEffect, useState } from 'react'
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
  const [status, setStatus] = useState<LegalStatus | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [success, setSuccess] = useState<string | null>(null)

  const [companyName, setCompanyName] = useState('')
  const [inn, setInn] = useState('')
  const [ogrn, setOgrn] = useState('')
  const [legalAddress, setLegalAddress] = useState('')
  const [signatoryTitle, setSignatoryTitle] = useState('Директор')
  const [signatoryName, setSignatoryName] = useState('')

  const reload = useCallback(async () => {
    const st = await api.get<LegalStatus>('/v1/legal-entity/profile').catch(() => null)
    setStatus(st)
    if (st?.filled) {
      setCompanyName(st.company_name || '')
      setInn((st.inn || '').replace(/\D/g, ''))
      setOgrn((st.ogrn || '').replace(/\D/g, ''))
      setLegalAddress(st.legal_address || '')
      setSignatoryTitle(st.signatory_title || 'Директор')
      setSignatoryName(st.signatory_name || '')
    }
  }, [])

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
      setSuccess(res.message || 'Сохранено')
      await reload()
      onSaved?.()
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Не удалось сохранить')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="space-y-3">
      <div className="glass-panel rounded-xl p-md space-y-2">
        <p className="text-sm font-bold text-on-surface">Реквизиты юрлица / ИП</p>
        <p className="text-xs text-on-surface-variant leading-relaxed">
          Для уровня 3 нужны данные организации (152-ФЗ, идентификация контрагента, банковский KYC):
          наименование, ИНН, ОГРН/ОГРНИП, юрадрес и подписант. Расчётный счёт — в шаге выплат.
        </p>
        {status?.complete && (
          <p className="text-xs text-secondary font-semibold">Карточка юрлица заполнена.</p>
        )}
      </div>

      <div className="glass-panel rounded-xl p-md space-y-3">
        <input
          value={companyName}
          onChange={(e) => setCompanyName(e.target.value)}
          placeholder="Полное наименование / ФИО ИП"
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
        />
        <input
          value={inn}
          onChange={(e) => setInn(e.target.value.replace(/\D/g, '').slice(0, 12))}
          placeholder="ИНН (10 или 12 цифр)"
          inputMode="numeric"
          maxLength={12}
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
        />
        <input
          value={ogrn}
          onChange={(e) => setOgrn(e.target.value.replace(/\D/g, '').slice(0, 15))}
          placeholder="ОГРН (13) или ОГРНИП (15)"
          inputMode="numeric"
          maxLength={15}
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
        />
        <textarea
          value={legalAddress}
          onChange={(e) => setLegalAddress(e.target.value)}
          placeholder="Юридический адрес"
          rows={2}
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
        />
        <input
          value={signatoryTitle}
          onChange={(e) => setSignatoryTitle(e.target.value)}
          placeholder="Должность (Директор / ИП)"
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
        />
        <input
          value={signatoryName}
          onChange={(e) => setSignatoryName(e.target.value)}
          placeholder="ФИО подписанта"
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
        {busy ? 'Сохраняем…' : 'Сохранить реквизиты юрлица'}
      </GradientButton>
    </div>
  )
}
