import { useInfiniteQuery, type QueryClient } from '@tanstack/react-query'
import { api, isSuccess } from '../../api'
import type { components } from '../../api.generated'
import { initialViewport, type DiscoverySearch } from './discoverySearch'

type SearchResult = components['schemas']['ListingSearchResult']
const emptyFeatures: SearchResult['features'] = []
const searchKey = ['listings'] as const

export function invalidateRentalSearch(client: QueryClient) {
  return client.invalidateQueries({ queryKey: searchKey })
}

export function useRentalSearch(applied: DiscoverySearch, overview: boolean) {
  const { area = initialViewport, ...filters } = applied
  const search = useInfiniteQuery({
    retry: false,
    enabled: !overview,
    queryKey: [...searchKey, area, filters],
    initialPageParam: null as string | null,
    queryFn: async ({ signal, pageParam }): Promise<SearchResult> => {
      const response = await api.searchListings({ ...area, ...filters, cursor: pageParam ?? undefined }, signal)
      if (!isSuccess(response.status)) throw new Error('Search unavailable')
      return response.data
    },
    getNextPageParam: (page, _pages, _cursor, cursors) => {
      const next = page.nextCursor
      return next && !cursors.includes(next) ? next : undefined
    },
  })
  // The first page describes the full viewport. Later pages only extend the list.
  const snapshot = search.data?.pages[0]
  const features = snapshot?.features ?? emptyFeatures
  const listings = search.data?.pages.flatMap(page => page.listings) ?? []

  return { search, features, listings, total: snapshot?.total }
}
