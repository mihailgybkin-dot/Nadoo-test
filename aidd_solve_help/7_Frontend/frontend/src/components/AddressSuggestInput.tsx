import { useEffect, useRef, useState } from 'react'
import { api } from '../auth'
import { parseGeocodeItems, type GeocodeSuggestion } from '../lib/geocode2gis'

type Props = {
  value: string
  onChange: (v: string) => void
  /** Подставляется в начало запроса: «Город, …ввод» */
  cityPrefix: string
  onPick: (s: GeocodeSuggestion) => void
  placeholder?: string
  className?: string
  inputClassName?: string
  minChars?: number
}

/**
 * Поле ввода с автоподсказками адреса через бэкенд-прокси 2GIS (`/v1/geocode/forward`).
 */
export function AddressSuggestInput({
  value,
  onChange,
  cityPrefix,
  onPick,
  placeholder,
  className = '',
  inputClassName = '',
  minChars = 2,
}: Props) {
  const [open, setOpen] = useState(false)
  const [items, setItems] = useState<GeocodeSuggestion[]>([])
  const [loading, setLoading] = useState(false)
  const debounceRef = useRef<number | null>(null)
  const wrapRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    const qBase = value.trim()
    if (qBase.length < minChars) {
      setItems([])
      setOpen(false)
      return
    }
    const q = cityPrefix.trim() ? `${cityPrefix.trim()}, ${qBase}` : qBase
    if (debounceRef.current != null) window.clearTimeout(debounceRef.current)
    debounceRef.current = window.setTimeout(() => {
      setLoading(true)
      void api
        .get<unknown>(`/v1/geocode/forward?q=${encodeURIComponent(q)}`)
        .then((raw) => {
          const list = parseGeocodeItems(raw).slice(0, 8)
          setItems(list)
          setOpen(list.length > 0)
        })
        .catch(() => {
          setItems([])
          setOpen(false)
        })
        .finally(() => setLoading(false))
    }, 380)
    return () => {
      if (debounceRef.current != null) window.clearTimeout(debounceRef.current)
    }
  }, [value, cityPrefix, minChars])

  useEffect(() => {
    const onDoc = (e: MouseEvent) => {
      if (!wrapRef.current?.contains(e.target as Node)) setOpen(false)
    }
    document.addEventListener('mousedown', onDoc)
    return () => document.removeEventListener('mousedown', onDoc)
  }, [])

  return (
    <div ref={wrapRef} className={`relative ${className}`.trim()}>
      <input
        value={value}
        onChange={(e) => onChange(e.target.value)}
        onFocus={() => items.length > 0 && setOpen(true)}
        placeholder={placeholder}
        autoComplete="off"
        className={inputClassName}
      />
      {loading && (
        <div className="absolute right-3 top-1/2 -translate-y-1/2 text-[10px] uppercase tracking-widest text-on-surface-variant pointer-events-none">
          …
        </div>
      )}
      {open && items.length > 0 && (
        <ul className="absolute z-50 left-0 right-0 mt-1 max-h-56 overflow-y-auto rounded-card border border-outline-variant/40 bg-surface shadow-xl py-1 text-sm">
          {items.map((s, idx) => (
            <li key={`${s.lat}-${s.lon}-${idx}`}>
              <button
                type="button"
                className="w-full text-left px-3 py-2 hover:bg-surface-container-high/80 text-on-surface active:bg-surface-container-high"
                onClick={() => {
                  onPick(s)
                  setOpen(false)
                }}
              >
                {s.label}
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}
