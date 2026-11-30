import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import './owner.css'

type Session = { username: string; csrfHeader: string; csrfToken: string }
type Draft = {
  title: string
  description: string | null
  maxGuests: number | null
  longitude: number | null
  latitude: number | null
}
type Listing = Draft & { id: string; status: 'DRAFT' | 'PUBLISHED' }
type Edit = { id?: string; draft: Draft }
type Command = { edit: Edit } | { id: string; published: boolean }

export function OwnerDashboard() {
  const session = useQuery({
    queryKey: ['owner-session'],
    retry: false,
    queryFn: async ({ signal }): Promise<Session | 'disabled' | 'signed-out'> => {
      const response = await fetch('/api/owner/session', { signal })
      if (response.status === 401) return 'signed-out'
      if (response.status === 404) return 'disabled'
      if (!response.ok) throw new Error('Could not check the owner session.')
      return response.json()
    },
  })

  return (
    <main className="owner">
      <Link to="/">Browse rentals</Link>
      <h1>Your listings</h1>
      {session.isPending && <p role="status">Checking your session…</p>}
      {session.isError && <p role="alert">Could not check your session.</p>}
      {session.data === 'disabled' && <p>Owner tools are unavailable.</p>}
      {session.data === 'signed-out' && <a href="/login">Sign in as an owner</a>}
      {session.data && typeof session.data !== 'string' && <OwnedListings session={session.data} />}
    </main>
  )
}

function OwnedListings({ session }: { session: Session }) {
  const client = useQueryClient()
  const [edit, setEdit] = useState<Edit | null>(null)
  const listings = useQuery({
    queryKey: ['owner-listings', session.username],
    queryFn: async ({ signal }): Promise<Listing[]> => {
      const response = await fetch('/api/owner/listings', { signal })
      if (!response.ok) throw new Error('Could not load your listings.')
      return response.json()
    },
  })
  const save = useMutation({
    mutationFn: async (command: Command) => {
      const id = 'edit' in command ? command.edit.id : command.id
      const base = id ? `/api/owner/listings/${id}` : '/api/owner/listings'
      const response = await fetch('published' in command ? `${base}/publication` : base, {
        method: id ? 'PUT' : 'POST',
        headers: { 'Content-Type': 'application/json', [session.csrfHeader]: session.csrfToken },
        body: JSON.stringify('edit' in command ? command.edit.draft : { published: command.published }),
      })
      if (response.status === 409) throw new Error('Set a public location before publishing.')
      if (response.status === 400) throw new Error('Check the title, guest capacity, and coordinates.')
      if (response.status === 401 || response.status === 403) throw new Error('Sign in again to make changes.')
      if (!response.ok) throw new Error('Could not save your listing.')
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

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const numberOrNull = (field: string) => {
      const value = fields.get(field)
      return typeof value === 'string' && value !== '' ? Number(value) : null
    }
    save.mutate({ edit: {
      id: edit?.id,
      draft: {
        title: String(fields.get('title')),
        description: String(fields.get('description')),
        maxGuests: numberOrNull('maxGuests'),
        longitude: numberOrNull('longitude'),
        latitude: numberOrNull('latitude'),
      },
    } })
  }

  return (
    <>
      <p>Signed in as {session.username} · <a href="/logout">Sign out</a></p>
      {edit ? (
        <form key={edit.id ?? 'new'} onSubmit={submit}>
          <h2>{edit.id ? 'Edit draft' : 'New draft'}</h2>
          <label>Title <input name="title" defaultValue={edit.draft.title} maxLength={120} required /></label>
          <label>Description <textarea name="description" defaultValue={edit.draft.description ?? ''} maxLength={4000} /></label>
          <label>Guest capacity <input name="maxGuests" type="number" min={1} max={2147483647} defaultValue={edit.draft.maxGuests ?? ''} /></label>
          <fieldset>
            <legend>Public map location</legend>
            <p>Use an approximate point near the property. These coordinates will appear on the public map.</p>
            <label>Longitude <input name="longitude" type="number" min={-180} max={180} step="any" defaultValue={edit.draft.longitude ?? ''} /></label>
            <label>Latitude <input name="latitude" type="number" min={-90} max={90} step="any" defaultValue={edit.draft.latitude ?? ''} /></label>
          </fieldset>
          <div className="owner-actions">
            <button type="submit" disabled={save.isPending}>Save draft</button>
            <button type="button" disabled={save.isPending} onClick={() => { save.reset(); setEdit(null) }}>Cancel</button>
          </div>
        </form>
      ) : (
        <button type="button" disabled={save.isPending} onClick={() => {
          save.reset()
          setEdit({ draft: { title: '', description: '', maxGuests: null, longitude: null, latitude: null } })
        }}>New draft</button>
      )}
      {save.isError && <p role="alert">{save.error.message}</p>}
      {listings.isPending && <p role="status">Loading your listings…</p>}
      {listings.isError && <p role="alert">Could not load your listings.</p>}
      {listings.data?.length === 0 && <p>You have no listings yet.</p>}
      {listings.data && listings.data.length > 0 && (
        <ul className="owner-list">
          {listings.data.map(listing => (
            <li key={listing.id}>
              <h2>{listing.title}</h2>
              <p>{listing.status === 'DRAFT' ? 'Draft' : 'Published'}</p>
              <div className="owner-actions">
                {listing.status === 'DRAFT'
                  ? <button type="button" disabled={save.isPending || edit !== null} onClick={() => {
                    save.reset()
                    setEdit({ id: listing.id, draft: listing })
                  }}>Edit draft</button>
                  : <Link to="/listings/$id" params={{ id: listing.id }}>View listing</Link>}
                <button type="button" disabled={save.isPending || edit !== null}
                  onClick={() => save.mutate({ id: listing.id, published: listing.status === 'DRAFT' })}>
                  {listing.status === 'DRAFT' ? 'Publish' : 'Unpublish'}
                </button>
              </div>
            </li>
          ))}
        </ul>
      )}
    </>
  )
}
