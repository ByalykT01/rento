import { skipToken, useQuery } from '@tanstack/react-query'
import { api, isSuccess } from './api'
import type { RenterSession } from './session'

export class ActiveHoldsError extends Error {
  constructor(readonly status: number) {
    super(status === 401 || status === 403 ? 'Sign in again to check your holds.' : 'Could not load your holds.')
  }
}

export function activeHoldsKey(username?: string) {
  return ['active-holds', username] as const
}

export function useActiveHolds(session?: RenterSession) {
  return useQuery({
    queryKey: activeHoldsKey(session?.username),
    queryFn: session ? async ({ signal }) => {
      const response = await api.holds(signal)
      if (!isSuccess(response.status)) throw new ActiveHoldsError(response.status)
      return response.data
    } : skipToken,
    retry: (count, error) => !(error instanceof ActiveHoldsError && [401, 403].includes(error.status)) && count < 3,
    refetchInterval: query => {
      const holds = query.state.data
      if (!holds?.length) return false
      const nextExpiry = Math.min(...holds.map(hold => Date.parse(hold.expiresAt)))
      return Math.max(1000, nextExpiry - Date.now())
    },
  })
}
