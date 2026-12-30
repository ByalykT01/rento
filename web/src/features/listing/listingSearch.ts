import { readArea, type DiscoverySearch } from '../discovery/discoverySearch'

export type ListingSearch = DiscoverySearch & { fromDiscovery?: boolean }

// Keep invalid date strings so the listing can explain how to correct them.
export function listingSearch(raw: Record<string, unknown>): ListingSearch {
  return {
    checkIn: typeof raw.checkIn === 'string' ? raw.checkIn : undefined,
    checkOut: typeof raw.checkOut === 'string' ? raw.checkOut : undefined,
    area: readArea(raw.area),
    fromDiscovery: raw.fromDiscovery === true || undefined,
  }
}
