import { useQuery } from '@tanstack/react-query'

export type RenterSession = { username: string; csrfHeader: string; csrfToken: string }

export function useRenterSession() {
  return useQuery({
    queryKey: ['renter-session'],
    retry: false,
    queryFn: async ({ signal }): Promise<RenterSession | 'signed-out' | null> => {
      const response = await fetch('/api/renter/session', { signal })
      if (response.status === 401) return 'signed-out'
      if (response.status === 403 || response.status === 404) return null
      if (!response.ok) throw new Error('Could not check renter sign-in.')
      return response.json()
    },
  })
}
