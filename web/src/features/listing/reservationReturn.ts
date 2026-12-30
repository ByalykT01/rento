import type { components } from '../../api.generated'
import { listingSearch, type ListingSearch } from './listingSearch'

const key = 'rento-reservation-return'
type SearchContext = Omit<ListingSearch, keyof components['schemas']['StayDates']>

export function rememberReservation(listingId: string, dates: components['schemas']['StayDates'], context: SearchContext) {
  try {
    sessionStorage.setItem(key, JSON.stringify({ listingId, ...dates, ...context, createdAt: Date.now() }))
  } catch {
    // Sign-in remains possible when browser storage is disabled.
  }
}

export function takeReservation() {
  try {
    const raw = sessionStorage.getItem(key)
    sessionStorage.removeItem(key)
    if (!raw) return
    const saved: Record<string, unknown> = JSON.parse(raw)
    if (typeof saved.listingId !== 'string' || typeof saved.createdAt !== 'number') return
    const age = Date.now() - saved.createdAt
    if (age < 0 || age > 15 * 60_000) return
    const search = listingSearch(saved)
    if (search.checkIn && search.checkOut) return { listingId: saved.listingId, search }
  } catch {
    return undefined
  }
}
