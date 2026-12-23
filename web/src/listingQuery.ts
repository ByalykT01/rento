import { useQuery } from '@tanstack/react-query'
import { api, isSuccess } from './api'

export function useListing(id: string) {
  return useQuery({
    queryKey: ['listing', id],
    gcTime: 0,
    queryFn: async ({ signal }) => {
      const response = await api.listing(id, signal)
      if (response.status === 404 || response.status === 400) return null
      if (!isSuccess(response.status)) throw new Error('Could not load listing')
      return response.data
    },
  })
}
