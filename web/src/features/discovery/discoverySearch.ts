import type { components, operations } from '../../api.generated'
import { validStayDates } from '../../stayDates'

type StayDates = components['schemas']['StayDates']
type SearchQuery = operations['searchListings']['parameters']['query']
export type Viewport = Pick<SearchQuery, 'west' | 'south' | 'east' | 'north' | 'zoom'>
export type StayFilters = Partial<StayDates> & Pick<SearchQuery, 'minGuests' | 'maxTotalGrosz'>
export type DiscoverySearch = StayFilters & { area?: Viewport }

export const initialViewport: Viewport = { west: 20.95, south: 52.17, east: 21.10, north: 52.29 }

export function discoverySearch(raw: Record<string, unknown>): DiscoverySearch {
  const { area, checkIn, checkOut, minGuests, maxTotalGrosz } = raw
  const dates = typeof checkIn === 'string' && typeof checkOut === 'string'
    ? validStayDates(checkIn, checkOut) : null
  const search: DiscoverySearch = dates ?? {}
  if (positiveInteger(minGuests) && minGuests <= 2147483647) search.minGuests = minGuests
  if (dates && positiveInteger(maxTotalGrosz)) search.maxTotalGrosz = maxTotalGrosz
  const viewport = readArea(area)
  if (viewport) search.area = viewport
  return search
}

function positiveInteger(value: unknown): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value > 0
}

export function hasFilters(search: DiscoverySearch) {
  return search.checkIn != null || search.minGuests != null
}

// Keep decimal money as text until the complete number of grosz is known.
export function parseBudget(pln: string) {
  if (!/^\d+([.,]\d{1,2})?$/.test(pln)) return
  const [whole, fraction = ''] = pln.split(/[.,]/)
  const grosz = Number(whole + fraction.padEnd(2, '0'))
  if (positiveInteger(grosz)) return grosz
}

export function budgetField(grosz?: number) {
  if (!grosz) return ''
  const cents = grosz % 100
  const whole = (grosz - cents) / 100
  return cents ? whole + '.' + String(cents).padStart(2, '0') : String(whole)
}

function readArea(area: unknown): Viewport | undefined {
  if (area && typeof area === 'object') {
    const { west, east, south, north, zoom } = area as Viewport
    if ([west, east, south, north].every(Number.isFinite)
      && west >= 13.5 && west < east && east <= 24.5
      && south >= 48.5 && south < north && north <= 55.5
      && zoom !== undefined && Number.isInteger(zoom) && zoom >= 0 && zoom <= 22) {
      return { west, east, south, north, zoom }
    }
  }
}
