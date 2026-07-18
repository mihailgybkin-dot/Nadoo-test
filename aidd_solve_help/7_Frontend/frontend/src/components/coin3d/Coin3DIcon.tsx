import { coinImg } from '../../lib/childProfile'

type Props = {
  coinId?: string | null
  /** Tailwind size class: e.g. "w-6 h-6" */
  sizeClassName?: string
}

/** Иконка игровой монеты (PNG-превью из stitch_nadoo/Монетки). */
export function Coin3DIcon({ coinId, sizeClassName = 'w-6 h-6' }: Props) {
  return (
    <img
      src={coinImg(coinId)}
      alt=""
      className={`${sizeClassName} object-contain shrink-0`}
      draggable={false}
    />
  )
}
