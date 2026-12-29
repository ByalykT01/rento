import { useQuery, type QueryClient } from '@tanstack/react-query'
import { api, isSuccess } from '../../api'

const listings = ['listing'] as const
const listingKey = (id: string) => [...listings, id] as const

export function invalidateListing(client: QueryClient, id?: string) {
  return client.invalidateQueries({ queryKey: id === undefined ? listings : listingKey(id) })
}

export function stayEstimateKey(id: string) {
  return [...listingKey(id), 'stay-estimate'] as const
}

export function useListing(id: string) {
  return useQuery({
    queryKey: listingKey(id),
    gcTime: 0,
    queryFn: async ({ signal }) => {
      const response = await api.listing(id, signal)
      if (response.status === 404 || response.status === 400) return null
      if (!isSuccess(response.status)) throw new Error('Could not load listing')
      return response.data
    },
  })
}
