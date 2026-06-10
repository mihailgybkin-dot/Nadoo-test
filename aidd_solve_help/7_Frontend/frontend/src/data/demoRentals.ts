export type DemoReview = {
  author: string
  stars: number
  text: string
  date: string
}

export type DemoOwner = {
  id: string
  name: string
  initial: string
  color: string
  rating: number
  reviewsCount: number
  memberSince: string
  dealsCount: number
  bio: string
  reviews: DemoReview[]
}

export type DemoRentalListing = {
  id: string
  owner_id: string
  title: string
  latitude: number
  longitude: number
  price_per_period: number
  description: string
  owner: DemoOwner
}

/** Пусто: данные только из API после регистрации пользователей. */
export const DEMO_RENTAL_LISTINGS: DemoRentalListing[] = []

export const DEMO_IDS = new Set(DEMO_RENTAL_LISTINGS.map((d) => d.id))
