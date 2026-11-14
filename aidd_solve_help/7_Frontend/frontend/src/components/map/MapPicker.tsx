import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Map2GIS, type Map2GISMarker } from './Map2GIS'
import { Icon } from '../../ui/Icon'

type Props = {
  latitude: number
  longitude: number
  onChange: (lat: number, lng: number) => void
  height?: number
  tone?: 'primary' | 'secondary'
}

/** Карта-выбиралка точки: тап по карте устанавливает маркер и сообщает координаты наверх. */
export function MapPicker({
  latitude,
  longitude,
  onChange,
  height = 220,
  tone = 'primary',
}: Props) {
  const { t } = useTranslation()
  const [center, setCenter] = useState<[number, number]>([latitude, longitude])
  useEffect(() => {
    setCenter([latitude, longitude])
  }, [latitude, longitude])
  const markers: Map2GISMarker[] = [
    { id: 'self', latitude, longitude, kind: tone === 'primary' ? 'task' : 'rental' },
  ]
  const setHere = (lat: number, lng: number) => {
    onChange(lat, lng)
    setCenter([lat, lng])
  }
  return (
    <div className="relative rounded-card overflow-hidden border border-outline-variant/30 bg-surface-container-highest">
      <Map2GIS
        center={center}
        zoom={14}
        markers={markers}
        onMapClick={setHere}
        onMarkerClick={(m) => setHere(m.latitude, m.longitude)}
        height={height}
      />
      <div className="absolute top-2 left-2 right-2 px-3 py-2 rounded-inner bg-surface/85 text-[11px] text-on-surface-variant flex items-center gap-2 pointer-events-none">
        <Icon name="touch_app" size={16} className="text-primary shrink-0" />
        <span>{t('ui.mapTapHint')}</span>
      </div>
      <div
        className={`absolute bottom-2 left-2 right-2 px-3 py-1.5 rounded-inner bg-surface/85 text-[11px] font-mono ${
          tone === 'primary' ? 'text-primary' : 'text-secondary'
        } pointer-events-none`}
      >
        {latitude.toFixed(5)}, {longitude.toFixed(5)}
      </div>
    </div>
  )
}
