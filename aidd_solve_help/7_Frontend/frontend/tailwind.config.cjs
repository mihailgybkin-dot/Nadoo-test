/**
 * Tailwind 3.x — дизайн-система Stitch (макеты stitch_nadoo).
 * Цвета через CSS-переменные для поддержки light/dark тем.
 */
/* global module, require */
/* eslint-disable @typescript-eslint/no-require-imports */
/** @type {import('tailwindcss').Config} */
const cssVar = (v) => `rgb(var(${v}) / <alpha-value>)`

module.exports = {
  darkMode: 'class',
  content: ['./index.html', './src/**/*.{ts,tsx,js,jsx,html}'],
  theme: {
    extend: {
      colors: {
        background: cssVar('--c-bg'),
        surface: cssVar('--c-surface'),
        primary: cssVar('--c-primary'),
        'on-primary': cssVar('--c-on-primary'),
        'primary-container': cssVar('--c-primary-container'),
        'on-primary-container': cssVar('--c-on-primary-container'),
        'on-background': cssVar('--c-on-bg'),
        'on-surface': cssVar('--c-on-surface'),
        'on-surface-variant': cssVar('--c-on-surface-variant'),
        'surface-container-lowest': cssVar('--c-surface-container-lowest'),
        'surface-container-low': cssVar('--c-surface-container-low'),
        'surface-container': cssVar('--c-surface-container'),
        'surface-container-high': cssVar('--c-surface-container-high'),
        'surface-container-highest': cssVar('--c-surface-container-highest'),
        outline: cssVar('--c-outline'),
        'outline-variant': cssVar('--c-outline-variant'),
        secondary: cssVar('--c-secondary'),
        'on-secondary': cssVar('--c-on-secondary'),
        'secondary-container': cssVar('--c-secondary-container'),
        tertiary: cssVar('--c-tertiary'),
        'on-tertiary': cssVar('--c-on-tertiary'),
        warning: cssVar('--c-warning'),
        success: cssVar('--c-success'),
        danger: cssVar('--c-danger'),
      },
      borderRadius: {
        DEFAULT: '1rem',
        lg: '2rem',
        xl: '3rem',
        // Радиус-токены (эталон — карточки объявлений внизу карты на Home: rounded-2xl)
        card: '1rem',
        inner: '0.75rem',
        sheet: '1.5rem',
        full: '9999px',
      },
      fontFamily: {
        headline: ['"Plus Jakarta Sans"', 'system-ui', 'sans-serif'],
        body: ['Manrope', 'system-ui', 'sans-serif'],
        inter: ['Inter', 'system-ui', 'sans-serif'],
      },
      fontSize: {
        h1: ['32px', { lineHeight: '1.2', letterSpacing: '-0.02em', fontWeight: '700' }],
        h2: ['24px', { lineHeight: '1.3', letterSpacing: '-0.01em', fontWeight: '700' }],
        'body-lg': ['18px', { lineHeight: '1.5' }],
        'body-md': ['16px', { lineHeight: '1.5' }],
        'label-sm': ['12px', { lineHeight: '1', letterSpacing: '0.05em', fontWeight: '600' }],
      },
      spacing: {
        unit: '4px',
        xs: '4px',
        sm: '8px',
        gutter: '12px',
        md: '16px',
        lg: '24px',
        xl: '32px',
        'container-padding': '20px',
      },
      backgroundImage: {
        'gradient-cta': 'linear-gradient(135deg, #7c3aed 0%, #3b82f6 100%)',
        'gradient-emerald': 'linear-gradient(135deg, #00ecec 0%, #009393 100%)',
        'gradient-warning': 'linear-gradient(135deg, #ff7a59 0%, #ff51fa 100%)',
      },
      boxShadow: {
        cta: '0 8px 32px rgba(106, 17, 203, 0.4)',
        'glow-cyan': '0 0 20px rgba(0, 236, 236, 0.18)',
        'nav-top': '0 -10px 25px -5px rgba(0,0,0,0.5)',
      },
      keyframes: {
        'fade-in': {
          '0%': { opacity: '0' },
          '100%': { opacity: '1' },
        },
      },
      animation: {
        'fade-in': 'fade-in 0.2s ease-out',
      },
    },
  },
  plugins: [require('@tailwindcss/forms')],
}
