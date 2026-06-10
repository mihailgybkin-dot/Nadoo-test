import { useComputedColorScheme } from '@mantine/core'
import { NADOO } from '../theme/nadooTokens'

export function useAppTheme() {
  const colorScheme = useComputedColorScheme('dark')
  const isDark = colorScheme === 'dark'

  return {
    isDark,
    /** Бренд — mint / лесной градиент (Neon Glade) */
    brandPrimary: NADOO.mint,
    brandOnPrimary: NADOO.onMint,
    brandGradient: NADOO.gradient,
    brandGradient90: NADOO.gradient90,
    accentViolet: NADOO.violet,
    // Page / section backgrounds
    pageBg:       isDark ? NADOO.bg : '#f0f7f4',
    cardBg:       isDark ? NADOO.surface : '#ffffff',
    cardBorder:   isDark ? 'rgba(132,149,138,0.35)' : '#e9ecef',
    sectionBg:    isDark ? NADOO.surfaceHigh : '#ffffff',
    headerBg:     isDark ? 'rgba(12,21,17,0.85)' : '#ffffff',
    headerBorder: isDark ? 'rgba(255,255,255,0.08)' : '#f1f3f5',
    inputBg:      isDark ? 'rgba(255,255,255,0.06)' : '#f1f3f5',
    inputBorder:  isDark ? 'rgba(255,255,255,0.12)' : '#dee2e6',
    divider:      isDark ? 'rgba(132,149,138,0.25)' : '#f1f3f5',
    // Text
    textMain:     isDark ? NADOO.onSurface : '#212529',
    textSub:      isDark ? NADOO.onSurfaceVariant : '#495057',
    textMuted:    isDark ? 'rgba(219,229,222,0.55)' : '#868e96',
    // Chips
    chipActive:   NADOO.mint,
    chipActiveTxt: NADOO.onMint,
    chipInactive: isDark ? 'rgba(255,255,255,0.06)' : '#f1f3f5',
    chipInactiveTxt: isDark ? 'rgba(219,229,222,0.65)' : '#495057',
    chipInactiveBorder: isDark ? 'rgba(255,255,255,0.1)' : '#dee2e6',
    // Nav
    navBg:         isDark ? 'rgba(12,21,17,0.92)' : '#ffffff',
    navBorder:     isDark ? 'rgba(255,255,255,0.08)' : '#f1f3f5',
    navItemActive: isDark ? 'rgba(7,251,180,0.12)' : 'rgba(7,251,180,0.14)',
    navShadow:     isDark
      ? '0 -2px 16px rgba(0,0,0,0.45)'
      : '0 -2px 12px rgba(0,0,0,0.08)',
    headerShadow:  isDark
      ? '0 2px 20px rgba(0,0,0,0.35)'
      : '0 1px 4px rgba(0,0,0,0.06)',
    /** Стеклянная панель (blur + полупрозрачность) */
    glass:
      isDark
        ? 'rgba(24,34,29,0.72)'
        : 'rgba(255,255,255,0.85)',
    glassBorder: isDark ? 'rgba(255,255,255,0.1)' : 'rgba(0,0,0,0.06)',
  }
}
