import { Icon } from '../../ui/Icon'

export const CAPTURE_W = 1080
export const CAPTURE_H = 1920

export function ListingCard({
  title,
  price,
  tone = 'primary',
}: {
  title: string
  price: string
  tone?: 'primary' | 'secondary'
}) {
  return (
    <div className="w-[300px] shrink-0 overflow-hidden rounded-[28px] border border-white/10 bg-surface-container-low/95 shadow-lg">
      <div
        className={`relative h-[180px] bg-gradient-to-br ${
          tone === 'primary' ? 'from-primary/30 to-surface-container-high' : 'from-secondary/25 to-surface-container-high'
        }`}
      >
        <span className="absolute inset-0 flex items-center justify-center opacity-40">
          <Icon name={tone === 'primary' ? 'assignment' : 'inventory_2'} size={64} />
        </span>
        <span
          className={`absolute bottom-3 right-3 rounded-full px-4 py-1.5 text-sm font-bold text-white ${
            tone === 'primary' ? 'bg-primary/90' : 'bg-secondary/90'
          }`}
        >
          {price}
        </span>
      </div>
      <p className="px-4 py-4 text-lg font-bold uppercase tracking-wide text-on-surface line-clamp-2">{title}</p>
    </div>
  )
}

export function MapBackdrop() {
  return (
    <div
      className="absolute inset-0"
      style={{
        background:
          'radial-gradient(circle at 30% 20%, rgba(0,236,236,0.18) 0%, transparent 45%), radial-gradient(circle at 70% 60%, rgba(120,80,255,0.15) 0%, transparent 40%), linear-gradient(180deg, #1a1f35 0%, #0c0e17 55%, #080a12 100%)',
      }}
    >
      <div
        className="absolute inset-0 opacity-20"
        style={{
          backgroundImage:
            'linear-gradient(rgba(255,255,255,.08) 1px, transparent 1px), linear-gradient(90deg, rgba(255,255,255,.08) 1px, transparent 1px)',
          backgroundSize: '48px 48px',
        }}
      />
      {[
        { top: '28%', left: '22%', color: '#00ecec' },
        { top: '42%', left: '58%', color: '#a78bfa' },
        { top: '55%', left: '35%', color: '#34d399' },
        { top: '38%', left: '78%', color: '#f472b6' },
      ].map((pin, i) => (
        <span
          key={i}
          className="absolute h-5 w-5 -translate-x-1/2 -translate-y-1/2 rounded-full border-2 border-white shadow-lg"
          style={{ top: pin.top, left: pin.left, backgroundColor: pin.color }}
        />
      ))}
    </div>
  )
}
