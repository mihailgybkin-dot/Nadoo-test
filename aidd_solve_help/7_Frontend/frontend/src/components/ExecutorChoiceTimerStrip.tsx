import { useTranslation } from 'react-i18next'

/** Жёлтая полоса с таймером выбора исполнителя (как в списке заданий и на карточке задания). */
export function ExecutorChoiceTimerStrip({
  countdownText,
  idleHint,
}: {
  countdownText: string | null
  idleHint?: string
}) {
  const { t } = useTranslation()
  return (
    <div className="flex gap-2 items-start rounded-[10px] px-3 py-2.5 mb-2 border border-amber-400/35 bg-[#fff9db] dark:bg-amber-400/[0.12] dark:border-amber-400/25">
      <span className="text-lg leading-none shrink-0 select-none" aria-hidden>
        ⏳
      </span>
      <div className="flex-1 min-w-0 space-y-0.5">
        <p className="text-[10px] font-bold uppercase tracking-wider text-on-surface-variant">
          {t('task.executorChoiceTitle')}
        </p>
        {countdownText ? (
          <p className="text-[18px] font-black tabular-nums leading-tight text-[#e67700] dark:text-amber-400">
            {countdownText}
          </p>
        ) : (
          <>
            <p className="text-[18px] font-black tabular-nums leading-tight text-on-surface-variant/70">— : —</p>
            <p className="text-[10px] text-on-surface-variant leading-snug">
              {idleHint ?? t('task.executorChoiceIdle')}
            </p>
          </>
        )}
      </div>
    </div>
  )
}
