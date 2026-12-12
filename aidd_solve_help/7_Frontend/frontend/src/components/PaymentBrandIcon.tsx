/** Иконки платёжных систем для выбора способа оплаты (карта / СБП). */

type Props = {
  brand?: string | null
  size?: number
  className?: string
}

function normalizeBrand(raw?: string | null): 'mir' | 'visa' | 'mastercard' | 'sbp' | 'card' {
  const b = (raw ?? '').trim().toLowerCase()
  if (b === 'sbp' || b === 'сбп') return 'sbp'
  if (b === 'mir' || b === 'мир' || b.includes('mir')) return 'mir'
  if (b === 'visa' || b.includes('visa')) return 'visa'
  if (b === 'mastercard' || b === 'mc' || b === 'maestro' || b.includes('master')) return 'mastercard'
  return 'card'
}

export function PaymentBrandIcon({ brand, size = 28, className = '' }: Props) {
  const kind = normalizeBrand(brand)
  const h = size
  const w = Math.round(size * 1.45)

  if (kind === 'sbp') {
    return (
      <span
        className={`inline-flex items-center justify-center rounded overflow-hidden bg-white shrink-0 ${className}`}
        style={{ width: h, height: h }}
        aria-hidden
      >
        <img src="/brand/sbp.png" alt="" width={h} height={h} className="block w-full h-full object-contain" />
      </span>
    )
  }

  if (kind === 'mir') {
    return (
      <svg
        width={w}
        height={h}
        viewBox="0 0 54 36"
        className={className}
        aria-hidden
        focusable="false"
      >
        <title>МИР</title>
        <rect width="54" height="36" rx="4" fill="#0F754E" />
        <text
          x="27"
          y="23"
          textAnchor="middle"
          fill="#fff"
          fontSize="12"
          fontWeight="800"
          fontFamily="Arial, Helvetica, sans-serif"
        >
          МИР
        </text>
      </svg>
    )
  }

  if (kind === 'visa') {
    return (
      <svg
        width={w}
        height={h}
        viewBox="0 0 54 36"
        className={className}
        aria-hidden
        focusable="false"
      >
        <title>Visa</title>
        <rect width="54" height="36" rx="4" fill="#1A1F71" />
        <text
          x="27"
          y="23"
          textAnchor="middle"
          fill="#fff"
          fontSize="12"
          fontWeight="800"
          fontFamily="Arial, Helvetica, sans-serif"
          fontStyle="italic"
        >
          VISA
        </text>
      </svg>
    )
  }

  if (kind === 'mastercard') {
    return (
      <svg
        width={w}
        height={h}
        viewBox="0 0 54 36"
        className={className}
        aria-hidden
        focusable="false"
      >
        <title>Mastercard</title>
        <rect width="54" height="36" rx="4" fill="#252525" />
        <circle cx="22" cy="18" r="9" fill="#EB001B" />
        <circle cx="32" cy="18" r="9" fill="#F79E1B" />
        <path
          d="M27 11.2a9 9 0 0 1 0 13.6 9 9 0 0 1 0-13.6z"
          fill="#FF5F00"
        />
      </svg>
    )
  }

  return (
    <svg
      width={w}
      height={h}
      viewBox="0 0 54 36"
      className={className}
      aria-hidden
      focusable="false"
    >
      <title>Карта</title>
      <rect width="54" height="36" rx="4" fill="#3A3F4B" />
      <rect x="6" y="10" width="14" height="10" rx="1.5" fill="#C9A227" opacity="0.9" />
      <rect x="6" y="26" width="28" height="3" rx="1" fill="#fff" opacity="0.55" />
    </svg>
  )
}
