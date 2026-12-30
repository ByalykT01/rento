import { discoverySearch, type DiscoverySearch } from '../discovery/discoverySearch'

export type ListingSearch = DiscoverySearch & { fromDiscovery?: boolean }

// Keep invalid date strings so the listing can explain how to correct them.
export function listingSearch(raw: Record<string, unknown>): ListingSearch {
  return {
    ...discoverySearch(raw),
    checkIn: typeof raw.checkIn === 'string' ? raw.checkIn : undefined,
    checkOut: typeof raw.checkOut === 'string' ? raw.checkOut : undefined,
    fromDiscovery: raw.fromDiscovery === true || undefined,
  }
}
