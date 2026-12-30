import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, isAuthError, isSuccess } from '../../api'
import type { components } from '../../api.generated'
import { invalidateRentalSearch } from '../discovery/useRentalSearch'
import { invalidateListing } from '../listing/listingQuery'
import { ListingChanged, listingChangeKey, listingsKey, ratesKey, type Session } from './listings'

export type Rate = components['schemas']['ListingRates']['rates'][number]
type Change = { id: string; set: components['schemas']['RateChange'] } | { id: string; removeAtRevision: number }

export function useRates(id: string, session: Session) {
  const client = useQueryClient()
  const key = ratesKey(session, id)
  const refresh = () => Promise.all([
    client.invalidateQueries({ queryKey: key }),
    client.invalidateQueries({ queryKey: listingsKey(session) }),
  ])
  const sheet = useQuery({
    queryKey: key,
    gcTime: 0,
    retry: false,
    queryFn: async ({ signal }) => {
      const result = await api.listingRates(id, signal)
      if (!isSuccess(result.status)) throw new Error('Could not load rates.')
      return result.data
    },
  })
  const change = useMutation({
    mutationKey: listingChangeKey(session, id),
    mutationFn: async (command: Change) => {
      const result = 'set' in command
        ? await api.setListingRate(id, command.id, command.set, session)
        : await api.removeListingRate(id, command.id, command.removeAtRevision, session)
      if (isSuccess(result.status)) return
      if (isAuthError(result.status)) throw new Error('Sign in again to change rates.')
      if (result.status === 409 && result.data?.type?.endsWith('#listing-changed')) throw new ListingChanged()
      if (result.status === 409) throw new Error('Check the base rate and choose dates that do not overlap an existing rate.')
      if (result.status === 400) throw new Error('Check the date range and price.')
      throw new Error('Could not change this rate. Review the current rates before retrying.')
    },
    // Even a lost response may have changed the price.
    onSettled: () => Promise.all([
      refresh(),
      invalidateListing(client, id),
      invalidateRentalSearch(client),
    ]),
  })

  return { sheet, change, refresh }
}
