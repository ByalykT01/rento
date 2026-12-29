import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, isAuthError, isSuccess } from '../../api'
import { invalidateListing } from '../listing/listingQuery'
import { invalidateRentalSearch } from '../discovery/useRentalSearch'
import type { components } from '../../api.generated'

export type Session = components['schemas']['Session']
export type Listing = components['schemas']['OwnerListing']
export type Draft = components['schemas']['ListingDraft']
type Change = { id?: string; draft: Draft } | { id: string; published: boolean }

export function hasMapPin(listing: Listing) {
  return listing.longitude != null && listing.latitude != null
}

function listingsKey(session: Session) {
  return ['owner-listings', session.username] as const
}

export function useListings(session: Session) {
  return useQuery({
    queryKey: listingsKey(session),
    gcTime: 0,
    retry: false,
    queryFn: async ({ signal }) => {
      const response = await api.ownerListings(signal)
      if (!isSuccess(response.status)) throw new Error('Could not load your listings.')
      return response.data
    },
  })
}

async function changeListing(session: Session, change: Change) {
  const response = 'published' in change
    ? await api.setPublication(change.id, { published: change.published }, session)
    : change.id
      ? await api.editListing(change.id, change.draft, session)
      : await api.createListing(change.draft, session)

  if (isAuthError(response.status)) throw new Error('Sign in again to make changes.')
  if (response.status === 404) throw new Error('This listing has changed or is no longer available. Reload your listings.')
  if (response.status === 409) {
    throw new Error('published' in change
      ? 'Set a public location before publishing.'
      : 'The private address and pin cannot change during an active booking or hold.')
  }
  if (response.status === 400) throw new Error('Check the title, guest capacity, nightly rate and coordinates.')
  if (!isSuccess(response.status)) throw new Error('Could not save your listing. Please try again.')
  return response.data
}

export const listingChangeKey = (session: Session, id?: string) => ['owner-listing-change', session.username, id]

export function useListingChange(session: Session, id?: string) {
  const client = useQueryClient()
  return useMutation({
    mutationKey: listingChangeKey(session, id),
    mutationFn: (change: Change) => changeListing(session, change),
    onSuccess: async listing => {
      const key = listingsKey(session)
      await client.cancelQueries({ queryKey: key })
      client.setQueryData<Listing[]>(key, current => {
        if (!current) return current
        if (!current.some(row => row.id === listing.id)) return [listing, ...current]
        return current.map(row => row.id === listing.id ? listing : row)
      })
      await Promise.all([
        invalidateRentalSearch(client),
        invalidateListing(client, listing.id),
      ])
    },
  })
}
