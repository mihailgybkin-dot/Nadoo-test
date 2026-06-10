type SpinnerSize = 'xs' | 'sm' | 'md' | 'lg'

const SIZE: Record<SpinnerSize, string> = {
  xs: 'w-4 h-4 border-2',
  sm: 'w-5 h-5 border-2',
  md: 'w-7 h-7 border-2',
  lg: 'w-10 h-10 border-[3px]',
}

export function Spinner({ size = 'md', className = '' }: { size?: SpinnerSize; className?: string }) {
  return (
    <span
      className={`inline-block rounded-full border-primary/20 border-t-primary ${SIZE[size]} ${className}`}
      style={{ animation: 'spin 0.9s linear infinite' }}
      role="status"
      aria-label="Загрузка"
    />
  )
}
