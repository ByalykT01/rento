import { api, isSuccess } from './api'
import { Alert, Button } from '@mantine/core'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate } from '@tanstack/react-router'
import { ListingPhotoImage } from './ListingPhotoImage'
import { StayEstimate, type StayEstimateProps } from './StayEstimate'
import { useRenterSession, type RenterSession } from './renterSession'

export function ListingDetails({ id, checkIn, checkOut }: StayEstimateProps) {
  const listing = useQuery({
    queryKey: ['listing', id],
    gcTime: 0,
    queryFn: async ({ signal }) => {
      const response = await api.listing(id, signal)
      if (response.status === 404 || response.status === 400) return null
      if (!isSuccess(response.status)) throw new Error('Could not load listing')
      return response.data
    },
  })

  const rental = listing.data

  return (
    <main>
      <Link to="/">Browse rentals</Link>
      {listing.isPending && <p role="status">Loading rental…</p>}
      {listing.isError && <Alert color="red">Rental details could not be loaded.</Alert>}
      {listing.isSuccess && (rental ? (
        <article>
          <h1>{rental.title}</h1>
          {rental.photos.length > 0 && <ul aria-label="Listing photos" className="listing-photo-grid">
            {rental.photos.map((photo, index) => <li key={photo.id}>
              <ListingPhotoImage photo={photo} src={api.listingPhotoUrl(id, photo.id)}
                alt={`${rental.title}, photo ${index + 1}`} />
            </li>)}
          </ul>}
          {rental.maxGuests !== null && <p>Guest capacity: {rental.maxGuests}</p>}
          {rental.description && <p>{rental.description}</p>}
          {rental.ownerContactAvailable && <ContactOwner listingId={id} />}
          <StayEstimate key={JSON.stringify([id, checkIn, checkOut])} id={id} checkIn={checkIn} checkOut={checkOut} />
        </article>
      ) : <h1>Rental unavailable</h1>)}
    </main>
  )
}

function ContactOwner({ listingId }: { listingId: string }) {
  const session = useRenterSession()
  const navigate = useNavigate()
  const client = useQueryClient()
  const open = useMutation({
    mutationFn: async (renter: RenterSession) => {
      const response = await api.openConversation(listingId, renter)
      if (response.status === 401 || response.status === 403) throw new Error('Sign in again to contact the owner.')
      if (!isSuccess(response.status)) throw new Error('Could not contact the owner for this listing.')
      return response.data
    },
    onSuccess: async conversation => {
      await client.invalidateQueries({ queryKey: ['inbox'] })
      await navigate({ to: '/messages', search: { conversation: conversation.id } })
    },
  })

  if (session.data === 'signed-out') return <p><a href="/login">Sign in to contact the owner</a></p>
  const renter = session.data
  if (!renter) return null
  return (
    <>
      <Button loading={open.isPending} onClick={() => open.mutate(renter)}>Contact owner</Button>
      {open.isError && <Alert color="red">{open.error.message}</Alert>}
    </>
  )
}
