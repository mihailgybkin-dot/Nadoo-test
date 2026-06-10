export type DemoTaskReview = {
  author: string
  stars: number
  text: string
  date: string
}

export type DemoExecutor = {
  id: string
  name: string
  initial: string
  color: string
  rating: number
  reviewsCount: number
  memberSince: string
  dealsCount: number
  bio: string
  specializations: string[]
  reviews: DemoTaskReview[]
}

export type DemoTaskListing = {
  id: string
  customer_id: string
  description: string
  latitude: number
  longitude: number
  reward_amount: number
  executor: DemoExecutor
  status: 'active' | 'completed'
  scheduledDate: string
}

/** Пусто: данные только из API после регистрации пользователей. */
export const DEMO_TASK_LISTINGS: DemoTaskListing[] = []

export const DEMO_TASK_IDS = new Set(DEMO_TASK_LISTINGS.map((d) => d.id))
