import { useInfiniteQuery, type QueryClient } from '@tanstack/react-query'
import { api, isSuccess } from '../../api'
import type { components } from '../../api.generated'
import type { Viewport } from './discoverySearch'

type SearchResult = components['schemas']['ListingSearchResult']
type Dates = components['schemas']['StayDates'] | null
const emptyFeatures: SearchResult['features'] = []
const searchKey = ['listings'] as const

export function invalidateRentalSearch(client: QueryClient) {
  return client.invalidateQueries({ queryKey: searchKey })
}

export function useRentalSearch(viewport: Viewport, dates: Dates, overview: boolean) {
  const search = useInfiniteQuery({
    retry: false,
    enabled: !overview,
    queryKey: [...searchKey, viewport, dates],
    initialPageParam: null as string | null,
    queryFn: async ({ signal, pageParam }): Promise<SearchResult> => {
      const response = await api.searchListings({ ...viewport, ...dates, cursor: pageParam ?? undefined }, signal)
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
