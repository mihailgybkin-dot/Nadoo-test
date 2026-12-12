/**
 * Дизайн-токены «Neon Glade» (stitch_nadoo/neon_glade_2/DESIGN.md).
 * Единая точка для брендовых цветов и градиентов в приложении.
 */
export const NADOO = {
  /** Electric Mint — основной акцент */
  mint: '#07fbb4',
  mintDim: '#00e1a1',
  onMint: '#003825',
  /** Deep Forest — второй стоп градиента */
  forest: '#3e8465',
  /** Градиент CTA из гайда */
  gradient: 'linear-gradient(135deg, #3e8465 0%, #07fbb4 100%)',
  gradient90: 'linear-gradient(90deg, #3e8465, #07fbb4)',
  /** Фон и поверхности (тёмная тема) */
  bg: '#0c1511',
  surface: '#18221d',
  surfaceHigh: '#232c27',
  surfaceHighest: '#2d3732',
  onSurface: '#dbe5de',
  onSurfaceVariant: '#b9cbbf',
  outline: '#84958a',
  /** Solar Gold — семейный / тёплый акцент */
  gold: '#ffda5e',
  goldDim: '#ffd958',
  /** Фиолетовый — статусы «ожидание», вторичный акцент (как в макетах Stitch) */
  violet: '#7950f2',
  /** Карта / маркеры аренды — mint флагмана */
  mapRental: '#07fbb4',
  /** Карточки кошелька, графики */
  gradientMintViolet135: 'linear-gradient(135deg, #3e8465 0%, #07fbb4 50%, #7950f2 100%)',
  gradientMintViolet90: 'linear-gradient(90deg, #07fbb4, #7950f2)',
} as const
