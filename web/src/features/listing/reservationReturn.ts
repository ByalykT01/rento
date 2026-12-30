import type { components } from '../../api.generated'
import { readArea, type Viewport } from '../discovery/discoverySearch'

const key = 'rento-reservation-return'
type SearchContext = { area?: Viewport; fromDiscovery?: boolean }
type ReservationReturn = components['schemas']['StayDates'] & SearchContext & { listingId: string; createdAt: number }

export function rememberReservation(listingId: string, dates: components['schemas']['StayDates'], context: SearchContext) {
  try {
    sessionStorage.setItem(key, JSON.stringify({ listingId, ...dates, ...context, createdAt: Date.now() }))
  } catch {
    // Sign-in remains possible when browser storage is disabled.
  }
}

export function takeReservation(): ReservationReturn | undefined {
  try {
    const raw = sessionStorage.getItem(key)
    sessionStorage.removeItem(key)
    if (!raw) return
    const saved: Partial<ReservationReturn> = JSON.parse(raw)
    if (typeof saved.listingId !== 'string'
        || typeof saved.checkIn !== 'string' || typeof saved.checkOut !== 'string'
        || typeof saved.createdAt !== 'number'
        || Date.now() - saved.createdAt > 15 * 60_000) return
    return { listingId: saved.listingId, checkIn: saved.checkIn, checkOut: saved.checkOut,
      area: readArea(saved.area), fromDiscovery: saved.fromDiscovery === true || undefined, createdAt: saved.createdAt }
  } catch {
    return undefined
  }
}
