import { api, isSuccess } from './api'
import { useQuery } from '@tanstack/react-query'
import type { components } from './api.generated'

export type RenterSession = components['schemas']['Session']

export function useRenterSession() {
  return useQuery({
    queryKey: ['renter-session'],
    retry: false,
    queryFn: async ({ signal }): Promise<RenterSession | 'signed-out' | null> => {
      const response = await api.renterSession(signal)
      if (response.status === 401) return 'signed-out'
      if (response.status === 403 || response.status === 404) return null
      if (!isSuccess(response.status)) throw new Error('Could not check renter sign-in.')
      return response.data
    },
  })
}
