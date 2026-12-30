import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, isAuthError, isSuccess } from '../../api'
import { invalidateListing } from '../listing/listingQuery'
import { invalidateRentalSearch } from '../discovery/useRentalSearch'
import type { components } from '../../api.generated'

export type Session = components['schemas']['Session']
export type Listing = components['schemas']['OwnerListing']
export type Draft = components['schemas']['ListingDraft']
type Change = { listing?: Listing; draft: Draft } | { listing: Listing; published: boolean }

export class ListingChanged extends Error {
  constructor() {
    super('This listing changed. Review the latest details and photos before trying again.')
  }
}

export function hasMapPin(listing: Listing) {
  return listing.longitude != null && listing.latitude != null
}

export function listingsKey(session: Session) {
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
    ? await api.setPublication(change.listing.id, { published: change.published, expectedRevision: change.listing.revision }, session)
    : change.listing
      ? await api.editListing(change.listing.id, { ...change.draft, expectedRevision: change.listing.revision }, session)
      : await api.createListing(change.draft, session)

  if (isAuthError(response.status)) throw new Error('Sign in again to make changes.')
  if (response.status === 404) throw new Error('This listing has changed or is no longer available. Reload your listings.')
  if (response.status === 409) {
    const problem = response.data
    if (problem && typeof problem === 'object' && 'type' in problem &&
        problem.type === 'https://github.com/ByalykT01/rento#listing-changed') throw new ListingChanged()
    throw new Error('published' in change
      ? 'Set a public location before publishing.'
      : 'The private address and pin cannot change during an active booking or hold.')
  }
  if (response.status === 400) throw new Error('Check the title, guest capacity, nightly rate and coordinates.')
  if (!isSuccess(response.status) || !('revision' in response.data)) throw new Error('Could not save your listing. Please try again.')
  return response.data
}

export const listingChangeKey = (session: Session, id?: string) => ['owner-listing-change', session.username, id]
export const ratesKey = (session: Session, id?: string) => ['owner-rates', session.username, id]

export function useListingChange(session: Session, id?: string) {
  const client = useQueryClient()
  return useMutation({
    mutationKey: listingChangeKey(session, id),
    mutationFn: (change: Change) => changeListing(session, change),
    onError: async error => {
      if (error instanceof ListingChanged) {
        await Promise.all([
          client.invalidateQueries({ queryKey: listingsKey(session) }),
          client.invalidateQueries({ queryKey: ['owner-photos', session.username, id] }),
          client.invalidateQueries({ queryKey: ratesKey(session, id) }),
        ])
      }
    },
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
        client.invalidateQueries({ queryKey: ratesKey(session, listing.id) }),
      ])
    },
  })
}
