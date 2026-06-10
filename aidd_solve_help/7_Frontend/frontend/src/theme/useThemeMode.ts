import { useCallback, useEffect, useState } from 'react'

const STORAGE_KEY = 'nadoo-theme-mode'
const MANTINE_KEY = 'nadoo-color-scheme'
export type ThemeMode = 'dark' | 'light'

function getInitial(): ThemeMode {
  if (typeof window === 'undefined') return 'dark'
  try {
    const saved = window.localStorage.getItem(STORAGE_KEY) as ThemeMode | null
    if (saved === 'dark' || saved === 'light') return saved
  } catch {
    /* ignore */
  }
  return 'dark'
}

let currentMode: ThemeMode = getInitial()
const listeners = new Set<(m: ThemeMode) => void>()

function applyTheme(mode: ThemeMode) {
  if (typeof document === 'undefined') return
  const root = document.documentElement
  root.dataset.theme = mode
  root.classList.toggle('dark', mode === 'dark')
  root.classList.toggle('light', mode === 'light')
  /* Mantine: переключаем и атрибут, и сохранённый ключ менеджера. */
  root.setAttribute('data-mantine-color-scheme', mode)
  try {
    window.localStorage.setItem(STORAGE_KEY, mode)
    window.localStorage.setItem(MANTINE_KEY, mode)
  } catch {
    /* ignore */
  }
  const meta = document.querySelector('meta[name="theme-color"]') as HTMLMetaElement | null
  if (meta) meta.content = mode === 'dark' ? '#0c0e17' : '#f5f5fa'
}

function setModeGlobal(mode: ThemeMode) {
  if (mode === currentMode) return
  currentMode = mode
  applyTheme(mode)
  listeners.forEach((fn) => fn(mode))
}

if (typeof window !== 'undefined') {
  applyTheme(currentMode)
}

export function useThemeMode() {
  const [mode, setLocal] = useState<ThemeMode>(currentMode)

  useEffect(() => {
    const onChange = (m: ThemeMode) => setLocal(m)
    listeners.add(onChange)
    /* Синхронизируемся, если уже изменилось до подписки. */
    setLocal(currentMode)
    return () => {
      listeners.delete(onChange)
    }
  }, [])

  const setMode = useCallback((m: ThemeMode) => setModeGlobal(m), [])
  const toggle = useCallback(() => setModeGlobal(currentMode === 'dark' ? 'light' : 'dark'), [])

  return { mode, setMode, toggle, isDark: mode === 'dark' }
}
