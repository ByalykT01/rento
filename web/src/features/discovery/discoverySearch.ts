import type { components, operations } from '../../api.generated'
import { validStayDates } from '../../stayDates'

type StayDates = components['schemas']['StayDates']
export type Viewport = Omit<operations['searchListings']['parameters']['query'], keyof StayDates | 'cursor'>
export type DiscoverySearch = Partial<StayDates> & { area?: Viewport }

export const initialViewport: Viewport = { west: 20.95, south: 52.17, east: 21.10, north: 52.29 }

export function discoverySearch(raw: Record<string, unknown>): DiscoverySearch {
  const { area, checkIn, checkOut } = raw
  const dates = typeof checkIn === 'string' && typeof checkOut === 'string'
    ? validStayDates(checkIn, checkOut) : null
  const search: DiscoverySearch = dates ?? {}
  const viewport = readArea(area)
  if (viewport) search.area = viewport
  return search
}

export function readArea(area: unknown): Viewport | undefined {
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
