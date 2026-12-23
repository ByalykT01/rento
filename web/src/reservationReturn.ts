import type { components } from './api.generated'

const key = 'rento-reservation-return'
type ReservationReturn = components['schemas']['StayDates'] & { listingId: string; createdAt: number }

export function rememberReservation(listingId: string, dates: components['schemas']['StayDates']) {
  try {
    sessionStorage.setItem(key, JSON.stringify({ listingId, ...dates, createdAt: Date.now() }))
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
    return { listingId: saved.listingId, checkIn: saved.checkIn, checkOut: saved.checkOut, createdAt: saved.createdAt }
  } catch {
    return undefined
  }
}
