import { Alert } from '@mantine/core'
import { useQuery } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { StayEstimate, type StayEstimateProps } from './StayEstimate'

type Details = {
  id: string
  title: string
  description: string | null
  maxGuests: number | null
}

export function ListingDetails({ id, checkIn, checkOut }: StayEstimateProps) {
  const listing = useQuery({
    queryKey: ['listing', id],
    gcTime: 0,
    queryFn: async ({ signal }): Promise<Details | null> => {
      const response = await fetch(`/api/listings/${encodeURIComponent(id)}`, { signal })
      if (response.status === 404 || response.status === 400) return null
      if (!response.ok) throw new Error('Could not load listing')
      return response.json()
    },
  })

  return (
    <main>
      <Link to="/">Browse rentals</Link>
      {listing.isPending && <p role="status">Loading rental…</p>}
      {listing.isError && <Alert color="red">Rental details could not be loaded.</Alert>}
      {listing.isSuccess && (listing.data ? (
        <article>
          <h1>{listing.data.title}</h1>
          {listing.data.maxGuests !== null && <p>Guest capacity: {listing.data.maxGuests}</p>}
          {listing.data.description && <p>{listing.data.description}</p>}
          <StayEstimate key={JSON.stringify([id, checkIn, checkOut])} id={id} checkIn={checkIn} checkOut={checkOut} />
        </article>
      ) : <h1>Rental unavailable</h1>)}
    </main>
  )
}
