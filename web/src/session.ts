import { QueryClient, useQuery } from '@tanstack/react-query'
import { api, isSuccess } from './api'
import type { components } from './api.generated'

export type RenterSession = components['schemas']['Session']

// Keep identity outside the per-account cache so a switch can discard the whole workspace.
export const sessionClient = new QueryClient()

async function readSession(request: typeof api.renterSession, signal: AbortSignal): Promise<RenterSession | 'signed-out' | null> {
  const response = await request(signal)
  if (response.status === 401) return 'signed-out'
  if (response.status === 403 || response.status === 404) return null
  if (!isSuccess(response.status)) throw new Error('Could not check sign-in.')
  return response.data
}

export function useSession() {
  return useQuery({
    queryKey: ['session'],
    retry: false,
    staleTime: Infinity,
    refetchOnWindowFocus: 'always',
    refetchOnReconnect: 'always',
    queryFn: async ({ signal }) => {
      const renter = await readSession(api.renterSession, signal)
      if (renter && renter !== 'signed-out') return { renter, owner: null }
      const owner = await readSession(api.ownerSession, signal)
      return { renter: owner && owner !== 'signed-out' ? null : renter, owner }
    },
  }, sessionClient)
}

export function useRenterSession() {
  return useSession().data?.renter
}
