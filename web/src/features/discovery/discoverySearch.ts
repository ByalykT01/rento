import type { components, operations } from '../../api.generated'
import { propertyDay } from '../../propertyDay'

type StayDates = components['schemas']['StayDates']
export type Viewport = Omit<operations['searchListings']['parameters']['query'], keyof StayDates | 'cursor'>
export type DiscoverySearch = Partial<StayDates> & { area?: Viewport }

export const initialViewport: Viewport = { west: 20.95, south: 52.17, east: 21.10, north: 52.29 }

function validDay(value: unknown): value is string {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false
  const date = new Date(value)
  return Number.isFinite(date.getTime()) && date.toISOString().startsWith(value)
}

export function discoverySearch(raw: Record<string, unknown>): DiscoverySearch {
  const { area, checkIn, checkOut } = raw
  const search: DiscoverySearch = {}
  if (validDay(checkIn) && validDay(checkOut) && checkIn >= propertyDay() && checkOut > checkIn) {
    search.checkIn = checkIn
    search.checkOut = checkOut
  }
  if (area && typeof area === 'object') {
    const { west, east, south, north, zoom } = area as Viewport
    if ([west, east, south, north].every(Number.isFinite)
      && west >= 13.5 && west < east && east <= 24.5
      && south >= 48.5 && south < north && north <= 55.5
      && zoom !== undefined && Number.isInteger(zoom) && zoom >= 0 && zoom <= 22) {
      search.area = { west, east, south, north, zoom }
    }
  }
  return search
}
