import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { Icon } from '../ui/Icon'

type HubCard = {
  to: string
  titleKey: string
  subtitleKey: string
  imgSrc: string
  tone: 'primary' | 'secondary' | 'tertiary'
  glow: 'cyan' | 'purple' | 'pink'
  badgeKey?: string
}

const CARDS: HubCard[] = [
  {
    to: '/app/listings/task/create',
    titleKey: 'createHub.taskTitle',
    subtitleKey: 'createHub.taskSubtitle',
    imgSrc: '/icons/nav-tasks.png',
    tone: 'primary',
    glow: 'purple',
  },
  {
    to: '/app/listings/rental/create',
    titleKey: 'createHub.rentalTitle',
    subtitleKey: 'createHub.rentalSubtitle',
    imgSrc: '/icons/nav-rentals.png',
    tone: 'secondary',
    glow: 'cyan',
  },
  {
    to: '/app/family',
    titleKey: 'createHub.familyTitle',
    subtitleKey: 'createHub.familySubtitle',
    imgSrc: '/icons/nav-family.png',
    tone: 'tertiary',
    glow: 'pink',
  },
]

const TONE_CLASSES: Record<HubCard['tone'], { iconText: string; titleHover: string; chip: string }> = {
  primary: {
    iconText: 'text-primary',
    titleHover: 'group-hover:text-primary',
    chip: 'text-primary',
  },
  secondary: {
    iconText: 'text-secondary',
    titleHover: 'group-hover:text-secondary',
    chip: 'text-secondary',
  },
  tertiary: {
    iconText: 'text-tertiary',
    titleHover: 'group-hover:text-tertiary',
    chip: 'text-tertiary',
  },
}

const GLOW_CLASS: Record<HubCard['glow'], string> = {
  cyan: 'glow-cyan',
  purple: 'glow-purple',
  pink: '',
}

export default function CreateListingHub() {
  const { t } = useTranslation()

  return (
    <div className="px-4 pt-4 pb-8">
      <section className="grid grid-cols-1 gap-3">
        {CARDS.map((card) => {
          const tone = TONE_CLASSES[card.tone]
          const Tag = Link
          return (
            <Tag
              key={card.to}
              to={card.to}
              className={`glass-panel ${GLOW_CLASS[card.glow]} rounded-card p-5 flex flex-col items-start gap-3 relative overflow-hidden group min-h-[120px] hover:bg-white/[0.05] transition-colors`}
            >
              <img
                src={card.imgSrc}
                alt=""
                width={48}
                height={48}
                className="w-12 h-12 object-contain shrink-0"
                draggable={false}
              />
              <div className="flex flex-col gap-1 relative z-10">
                <h3 className={`headline text-xl font-extrabold text-on-surface tracking-tight transition-colors ${tone.titleHover}`}>
                  {t(card.titleKey)}
                </h3>
                <p className="text-on-surface-variant text-sm line-clamp-2 leading-tight">
                  {t(card.subtitleKey)}
                </p>
              </div>
              {card.badgeKey && (
                <span className={`inline-flex items-center gap-1.5 px-3 py-1 rounded-full bg-surface-container-highest font-semibold text-[11px] uppercase tracking-wider ${tone.chip}`}>
                  <span className={`w-1.5 h-1.5 rounded-full bg-current animate-pulse`} />
                  {t(card.badgeKey)}
                </span>
              )}
              <Icon
                name="arrow_forward"
                size={20}
                className={`absolute right-4 bottom-4 ${tone.iconText} opacity-0 group-hover:opacity-100 group-hover:translate-x-1 transition-all`}
              />
            </Tag>
          )
        })}
      </section>
    </div>
  )
}
