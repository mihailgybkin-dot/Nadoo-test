import { useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { useFamilyChatUnread } from '../hooks/useFamilyChatUnread'
import { ensureFamilyChatId, markChatNotificationsRead } from '../lib/familyChatUnread'
import { heroImg } from '../lib/childProfile'
import { Icon } from '../ui/Icon'

type Child = {
  id: string
  first_name: string
  last_name: string
  child_mascot?: string | null
}

export function FamilyChildChatButton({ child }: { child: Child }) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { chatId, unread, refresh } = useFamilyChatUnread(child.id, true)
  const name = [child.first_name, child.last_name].filter(Boolean).join(' ') || t('family.childFallback')
  const hImg = heroImg(child.child_mascot)

  const openChat = async () => {
    await refresh()
    if (chatId) {
      navigate(`/app/chats/${chatId}`)
      return
    }
    try {
      const id = await ensureFamilyChatId(child.id)
      if (id) {
        await markChatNotificationsRead(id)
        navigate(`/app/chats/${id}`)
      }
    } catch {
      /* ignore */
    }
  }

  return (
    <button
      type="button"
      onClick={() => void openChat()}
      className="w-full glass-panel rounded-xl p-md flex items-center gap-3 active:scale-[0.98] text-left"
    >
      <div className="w-11 h-11 rounded-full overflow-hidden border border-primary/30 bg-primary/10 shrink-0 flex items-center justify-center">
        {hImg ? (
          <img src={hImg} alt="" className="w-full h-full object-cover" />
        ) : (
          <Icon name="child_care" size={22} className="text-primary" />
        )}
      </div>
      <div className="flex-1 min-w-0">
        <p className="text-sm font-bold text-on-surface truncate">{t('family.chatWith', { name })}</p>
        <p className="text-[11px] text-on-surface-variant">{t('family.chatMessagesHint')}</p>
      </div>
      <div className="relative shrink-0">
        <Icon name="chat" size={24} className="text-primary" />
        {unread > 0 && (
          <span className="absolute -top-1 -right-1 min-w-[18px] h-[18px] px-1 rounded-full bg-red-500 text-white text-[10px] font-bold flex items-center justify-center">
            {unread > 99 ? '99+' : unread}
          </span>
        )}
      </div>
    </button>
  )
}
