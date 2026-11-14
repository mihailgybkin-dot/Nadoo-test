import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { resolveApiBaseUrl } from '../../auth'
import { adminAuthHeaders } from '../../lib/adminApi'

type Props = {
  docId: string
  index?: number
}

export function AdminVerificationDocPreview({ docId, index = 0 }: Props) {
  const { t } = useTranslation()
  const [blobUrl, setBlobUrl] = useState<string | null>(null)
  const [isPdf, setIsPdf] = useState(false)
  const [error, setError] = useState(false)

  useEffect(() => {
    let revoked: string | null = null
    setBlobUrl(null)
    setError(false)
    void (async () => {
      try {
        const url = `${resolveApiBaseUrl()}/v1/admin/verification/${docId}/file?index=${index}`
        const res = await fetch(url, { headers: adminAuthHeaders() })
        if (!res.ok) {
          setError(true)
          return
        }
        const ct = res.headers.get('content-type') ?? ''
        setIsPdf(ct.includes('pdf'))
        const blob = await res.blob()
        revoked = URL.createObjectURL(blob)
        setBlobUrl(revoked)
      } catch {
        setError(true)
      }
    })()
    return () => {
      if (revoked) URL.revokeObjectURL(revoked)
    }
  }, [docId, index])

  if (error) {
    return <p className="p-4 text-sm text-red-300">{t('admin.documentLoadError')}</p>
  }
  if (!blobUrl) {
    return <p className="p-4 text-sm text-on-surface-variant">{t('admin.loadingDocument')}</p>
  }
  if (isPdf) {
    return <iframe title={t('admin.documentTitle')} src={blobUrl} className="w-full h-[320px]" />
  }
  return <img src={blobUrl} alt={t('admin.documentTitle')} className="max-w-full mx-auto" />
}
