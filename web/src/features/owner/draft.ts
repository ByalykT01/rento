import { hasMapPin, type Draft, type Listing } from './listings'

export type LocationMode = 'later' | 'public' | 'private'

export function locationMode(listing?: Listing): LocationMode {
  if (listing?.privateLocation) return 'private'
  return listing && hasMapPin(listing) ? 'public' : 'later'
}

// The server derives the public point from an exact pin. Never copy exact
// coordinates to the public fields, even when changing the location mode.
export function readDraft(fields: FormData, mode: LocationMode): Draft {
  function text(name: string) {
    return String(fields.get(name) ?? '').trim()
  }
  function number(name: string) {
    return text(name) === '' ? null : Number(text(name))
  }
  const title = text('title')
  if (!title) throw new Error('Enter a listing title.')
  const draft: Draft = {
    title,
    description: text('description'),
    maxGuests: number('maxGuests'),
    nightlyRatePln: number('nightlyRatePln'),
    longitude: null,
    latitude: null,
    privateLocation: {},
  }
  if (mode === 'later') return draft
  if (mode === 'public') {
    const longitude = number('longitude')
    const latitude = number('latitude')
    if (longitude === null || latitude === null) throw new Error('Enter both public coordinates.')
    return { ...draft, longitude, latitude }
  }
  const address = text('privateAddress')
  const longitude = number('exactLongitude')
  const latitude = number('exactLatitude')
  if (!address || longitude === null || latitude === null) {
    throw new Error('Enter the private address and both exact coordinates.')
  }
  return { ...draft, privateLocation: { address, longitude, latitude } }
}

// Keep local edits, taking untouched fields from the new version. Treat the
// address and both pins as one edit so they can never come from different saves.
export function reapplyDraft(original: Listing, local: Draft, latest: Listing): Listing {
  const pin = local.privateLocation
  const exact = pin?.address ? { address: pin.address, latitude: pin.latitude, longitude: pin.longitude } : null
  const sameLocation = exact
    ? exact.address === original.privateLocation?.address && exact.latitude === original.privateLocation.latitude
      && exact.longitude === original.privateLocation.longitude
    : !original.privateLocation && local.longitude === (original.longitude ?? null)
      && local.latitude === (original.latitude ?? null)
  return {
    ...latest,
    title: local.title === original.title ? latest.title : local.title,
    description: local.description === (original.description ?? '') ? latest.description : local.description,
    maxGuests: local.maxGuests === (original.maxGuests ?? null) ? latest.maxGuests : local.maxGuests,
    nightlyRatePln: local.nightlyRatePln === (original.nightlyRatePln ?? null) ? latest.nightlyRatePln : local.nightlyRatePln,
    ...(!sameLocation && { privateLocation: exact, longitude: local.longitude, latitude: local.latitude }),
  }
}
