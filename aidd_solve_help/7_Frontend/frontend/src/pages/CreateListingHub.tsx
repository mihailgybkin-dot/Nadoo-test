import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { Icon } from '../ui/Icon'

type HubCard = {
  to: string
  titleKey: string
  subtitleKey: string
  icon: string
  tone: 'primary' | 'secondary' | 'tertiary'
  glow: 'cyan' | 'purple' | 'pink'
  badgeKey?: string
}

const CARDS: HubCard[] = [
  {
    to: '/app/listings/task/create',
    titleKey: 'createHub.taskTitle',
    subtitleKey: 'createHub.taskSubtitle',
    icon: 'assignment_add',
    tone: 'primary',
    glow: 'purple',
  },
  {
    to: '/app/listings/rental/create',
    titleKey: 'createHub.rentalTitle',
    subtitleKey: 'createHub.rentalSubtitle',
    icon: 'shopping_basket',
    tone: 'secondary',
    glow: 'cyan',
  },
  {
    to: '/app/family',
    titleKey: 'createHub.familyTitle',
    subtitleKey: 'createHub.familySubtitle',
    icon: 'supervisor_account',
    tone: 'tertiary',
    glow: 'pink',
  },
]

const TONE_CLASSES: Record<HubCard['tone'], { iconWrap: string; iconText: string; titleHover: string; chip: string }> = {
  primary: {
    iconWrap: 'bg-primary/20',
    iconText: 'text-primary',
    titleHover: 'group-hover:text-primary',
    chip: 'text-primary',
  },
  secondary: {
    iconWrap: 'bg-secondary/20',
    iconText: 'text-secondary',
    titleHover: 'group-hover:text-secondary',
    chip: 'text-secondary',
  },
  tertiary: {
    iconWrap: 'bg-tertiary/20',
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
              <div className={`p-3 rounded-inner flex items-center justify-center backdrop-blur-md ${tone.iconWrap}`}>
                <Icon name={card.icon} size={24} filled className={tone.iconText} />
              </div>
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
