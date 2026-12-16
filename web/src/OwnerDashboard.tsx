import { api, isSuccess } from './api'
import { Alert, Button, Fieldset, Textarea, TextInput } from '@mantine/core'
import { DatePickerInput } from '@mantine/dates'
import { useState, type SubmitEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { OwnerListingPhotos } from './OwnerListingPhotos'
import './owner.css'
import type { components } from './api.generated'

type Session = components['schemas']['Session']
type Draft = components['schemas']['ListingDraft']
type BlockDates = components['schemas']['StayDates']
type Edit = { id?: string; draft: Draft }
type Command = { edit: Edit } | { id: string; published: boolean }

export function OwnerDashboard() {
  const session = useQuery({
    queryKey: ['owner-session'],
    retry: false,
    queryFn: async ({ signal }): Promise<Session | 'disabled' | 'signed-out'> => {
      const response = await api.ownerSession(signal)
      if (response.status === 401) return 'signed-out'
      if (response.status === 403 || response.status === 404) return 'disabled'
      if (!isSuccess(response.status)) throw new Error('Could not check the owner session.')
      return response.data
    },
  })

  return (
    <main className="owner">
      <Link to="/">Browse rentals</Link>
      <h1>Your listings</h1>
      {session.isPending && <p role="status">Checking your session…</p>}
      {session.isError && <Alert color="red">Could not check your session.</Alert>}
      {session.data === 'disabled' && <p>Owner tools are unavailable.</p>}
      {session.data === 'signed-out' && <a href="/login">Sign in as an owner</a>}
      {session.data && typeof session.data !== 'string' && <OwnedListings session={session.data} />}
    </main>
  )
}

function OwnedListings({ session }: { session: Session }) {
  const client = useQueryClient()
  const [calendarId, setCalendarId] = useState<string | null>(null)
  const [photosId, setPhotosId] = useState<string | null>(null)
  const [locationError, setLocationError] = useState(false)
  const [edit, setEdit] = useState<Edit | null>(null)
  const listings = useQuery({
    queryKey: ['owner-listings', session.username],
    queryFn: async ({ signal }) => {
      const response = await api.ownerListings(signal)
      if (!isSuccess(response.status)) throw new Error('Could not load your listings.')
      return response.data
    },
  })
  const save = useMutation({
    mutationFn: async (command: Command) => {
      const response = 'published' in command
        ? await api.setPublication(command.id, { published: command.published }, session)
        : command.edit.id
          ? await api.editListing(command.edit.id, command.edit.draft, session)
          : await api.createListing(command.edit.draft, session)
      if (response.status === 409) {
        throw new Error('published' in command
          ? 'Set a public location before publishing.'
          : 'The private address and pin cannot change during an active booking.')
      }
      if (response.status === 400) throw new Error('Check the title, guest capacity, nightly rate, and coordinates.')
      if (response.status === 401 || response.status === 403) throw new Error('Sign in again to make changes.')
      if (!isSuccess(response.status)) throw new Error('Could not save your listing.')
    },
    onSuccess: async (_result, command) => {
      if ('edit' in command) setEdit(null)
      await Promise.all([
        client.invalidateQueries({ queryKey: ['owner-listings'] }),
        client.invalidateQueries({ queryKey: ['listings'] }),
        client.invalidateQueries({ queryKey: ['listing'] }),
      ])
    },
  })

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const numberOrNull = (field: string) => {
      const value = fields.get(field)
      return typeof value === 'string' && value !== '' ? Number(value) : null
    }
    const address = String(fields.get('privateAddress') ?? '').trim()
    const exactLongitude = numberOrNull('exactLongitude')
    const exactLatitude = numberOrNull('exactLatitude')
    if ((address || exactLongitude !== null || exactLatitude !== null)
        && (!address || exactLongitude === null || exactLatitude === null)) {
      setLocationError(true)
      return
    }
    setLocationError(false)
    save.mutate({ edit: {
      id: edit?.id,
      draft: {
        title: String(fields.get('title')),
        description: String(fields.get('description')),
        maxGuests: numberOrNull('maxGuests'),
        longitude: numberOrNull('longitude'),
        latitude: numberOrNull('latitude'),
        nightlyRatePln: numberOrNull('nightlyRatePln'),
        privateLocation: address && exactLongitude !== null && exactLatitude !== null
          ? { address, longitude: exactLongitude, latitude: exactLatitude } : {},
      },
    } })
  }

  return (
    <>
      <p>Signed in as {session.username} · <Link to="/messages" search={{}}>Messages</Link> · <a href="/logout">Sign out</a></p>
      {edit ? (
        <form key={edit.id ?? 'new'} onSubmit={submit}>
          <h2>{edit.id ? 'Edit draft' : 'New draft'}</h2>
          <TextInput label="Title" name="title" defaultValue={edit.draft.title} maxLength={120} required />
          <Textarea label="Description" name="description" defaultValue={edit.draft.description ?? ''} maxLength={4000} rows={3} />
          <TextInput label="Guest capacity" name="maxGuests" type="number" min={1} max={2147483647} defaultValue={edit.draft.maxGuests ?? ''} />
          <TextInput label="Nightly rate (PLN)" name="nightlyRatePln" type="number" min="0.01" max="21474836.47" step="0.01" defaultValue={edit.draft.nightlyRatePln ?? ''} />
          <Fieldset legend="Private location">
            <p>Optional. Confirmed renters can see this until checkout day. Rento uses the exact pin to place an approximate public pin.</p>
            <TextInput label="Private address" name="privateAddress" maxLength={300}
              defaultValue={edit.draft.privateLocation?.address ?? ''} />
            <TextInput label="Exact longitude" name="exactLongitude" type="number" min={-180} max={180} step="any"
              defaultValue={edit.draft.privateLocation?.longitude ?? ''} />
            <TextInput label="Exact latitude" name="exactLatitude" type="number" min={-90} max={90} step="any"
              defaultValue={edit.draft.privateLocation?.latitude ?? ''} />
            {locationError && <Alert color="red">Enter the private address and both exact coordinates.</Alert>}
          </Fieldset>
          <Fieldset legend="Public map location">
            <p>If you skip the private location, enter an approximate point near the property here.</p>
            <TextInput label="Longitude" name="longitude" type="number" min={-180} max={180} step="any" defaultValue={edit.draft.longitude ?? ''} />
            <TextInput label="Latitude" name="latitude" type="number" min={-90} max={90} step="any" defaultValue={edit.draft.latitude ?? ''} />
          </Fieldset>
          <div className="owner-actions">
            <Button type="submit" disabled={save.isPending}>Save draft</Button>
            <Button type="button" disabled={save.isPending} onClick={() => { save.reset(); setLocationError(false); setEdit(null) }}>Cancel</Button>
          </div>
        </form>
      ) : (
        <Button type="button" disabled={save.isPending} onClick={() => {
          save.reset()
          setEdit({ draft: { title: '', description: '', maxGuests: null, longitude: null, latitude: null, nightlyRatePln: null } })
        }}>New draft</Button>
      )}
      {save.isError && <Alert color="red">{save.error.message}</Alert>}
      {listings.isPending && <p role="status">Loading your listings…</p>}
      {listings.isError && <Alert color="red">Could not load your listings.</Alert>}
      {listings.data?.length === 0 && <p>You have no listings yet.</p>}
      {listings.data && listings.data.length > 0 && (
        <ul className="owner-list">
          {listings.data.map(listing => (
            <li key={listing.id}>
              <h2>{listing.title}</h2>
              <p>{listing.status === 'DRAFT' ? 'Draft' : 'Published'}</p>
              {listing.privateLocation && <details>
                <summary>Private location</summary>
                <p>{listing.privateLocation.address} · {listing.privateLocation.latitude}, {listing.privateLocation.longitude}</p>
              </details>}
              <div className="owner-actions">
                {listing.status === 'DRAFT'
                  ? <Button type="button" disabled={save.isPending || edit !== null} onClick={() => {
                    save.reset()
                    setEdit({ id: listing.id, draft: listing })
                  }}>Edit draft</Button>
                  : <Link to="/listings/$id" params={{ id: listing.id }}>View listing</Link>}
                <Button type="button" disabled={save.isPending || edit !== null}
                  onClick={() => save.mutate({ id: listing.id, published: listing.status === 'DRAFT' })}>
                  {listing.status === 'DRAFT' ? 'Publish' : 'Unpublish'}
                </Button>
                <Button type="button" aria-expanded={photosId === listing.id}
                  onClick={() => setPhotosId(photosId === listing.id ? null : listing.id)}>
                  {photosId === listing.id ? 'Hide photos' : 'Manage photos'}
                </Button>
                <Button type="button" aria-expanded={calendarId === listing.id}
                  onClick={() => setCalendarId(calendarId === listing.id ? null : listing.id)}>
                  {calendarId === listing.id ? 'Hide calendar' : 'Manage calendar'}
                </Button>
              </div>
              {photosId === listing.id && <OwnerListingPhotos
                session={session} listingId={listing.id} draft={listing.status === 'DRAFT'} />}
              {calendarId === listing.id && <OwnerCalendar session={session} listingId={listing.id} />}
            </li>
          ))}
        </ul>
      )}
    </>
  )
}

function OwnerCalendar({ session, listingId }: { session: Session; listingId: string }) {
  const client = useQueryClient()
  const stays = useQuery({
    queryKey: ['owner-bookings', session.username, listingId],
    queryFn: async ({ signal }) => {
      const response = await api.confirmedStays(listingId, signal)
      if (!isSuccess(response.status)) throw new Error('Could not load confirmed bookings.')
      return response.data
    },
  })
  const queryKey = ['owner-blocks', session.username, listingId]
  const blocks = useQuery({
    queryKey,
    queryFn: async ({ signal }) => {
      const response = await api.calendarBlocks(listingId, signal)
      if (!isSuccess(response.status)) throw new Error('Could not load blocked dates.')
      return response.data
    },
  })
  const change = useMutation({
    mutationFn: async (command: BlockDates | { remove: string }) => {
      const removing = 'remove' in command
      if (!removing && (!command.checkIn || !command.checkOut || command.checkIn >= command.checkOut)) {
        throw new Error('Choose both dates, with checkout after check-in.')
      }
      const response = removing
        ? await api.deleteCalendarBlock(listingId, command.remove, session)
        : await api.createCalendarBlock(listingId, command, session)
      if (response.status === 409) throw new Error('These dates are already unavailable.')
      if (response.status === 400) throw new Error('Choose a checkout date after check-in.')
      if (response.status === 401 || response.status === 403) throw new Error('Sign in again to make changes.')
      if (!isSuccess(response.status)) throw new Error('Could not update blocked dates.')
    },
    onSuccess: async () => {
      await Promise.all([
        client.invalidateQueries({ queryKey }),
        client.invalidateQueries({ queryKey: ['listings'] }),
        client.invalidateQueries({ queryKey: ['listing', listingId] }),
      ])
    },
  })

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    change.mutate({ checkIn: String(fields.get('checkIn') ?? ''), checkOut: String(fields.get('checkOut') ?? '') })
  }

  return (
    <section aria-label="Listing calendar">
      <h3>Manual blocks</h3>
      <form onSubmit={submit}>
        <DatePickerInput label="Check-in" placeholder="Select date" name="checkIn" maxDate="9999-12-31" withAsterisk />
        <DatePickerInput label="Checkout" placeholder="Select date" name="checkOut" maxDate="9999-12-31" withAsterisk />
        <Button type="submit" disabled={change.isPending}>Block dates</Button>
      </form>
      {change.isError && <Alert color="red">{change.error.message}</Alert>}
      {blocks.isPending && <p role="status">Loading blocked dates…</p>}
      {blocks.isError && <Alert color="red">{blocks.error.message}</Alert>}
      {blocks.data?.length === 0 && <p>No manual blocks.</p>}
      {blocks.data && blocks.data.length > 0 && (
        <ul>
          {blocks.data.map(block => (
            <li key={block.id}>
              {block.checkIn} to {block.checkOut}{' '}
              <Button type="button" disabled={change.isPending}
                aria-label={`Remove block from ${block.checkIn} to ${block.checkOut}`}
                onClick={() => change.mutate({ remove: block.id })}>Remove</Button>
            </li>
          ))}
        </ul>
      )}
      <h3>Confirmed bookings</h3>
      {stays.isPending && <p role="status">Loading confirmed bookings…</p>}
      {stays.isError && <Alert color="red">{stays.error.message}</Alert>}
      {stays.data?.length === 0 && <p>No confirmed bookings.</p>}
      {!!stays.data?.length && (
        <ul>
          {stays.data.map(stay => (
            <li key={stay.checkIn}>
              {stay.checkIn} to {stay.checkOut}
              {' · '}{new Intl.NumberFormat('en', { style: 'currency', currency: stay.currency }).format(stay.totalGrosz / 100)}
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
