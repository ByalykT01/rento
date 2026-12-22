import { api, isSuccess } from './api'
import { Alert, Button, Container, SimpleGrid, Stack, Title, Text } from '@mantine/core'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useParams, useSearch, useNavigate } from '@tanstack/react-router'
import { ListingPhotoImage } from './ListingPhotoImage'
import { StayEstimate } from './StayEstimate'
import { useRenterSession, type RenterSession } from './session'

export function ListingPage() {
  const { id } = useParams({ from: '/listings/$id' })
  const { checkIn, checkOut } = useSearch({ from: '/listings/$id' })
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
    <Container className="page-content" px={0} size="52rem">
      <Stack gap="lg">
        {listing.isPending && <Text role="status">Loading rental…</Text>}
        {listing.isError && <Alert color="red">Rental details could not be loaded.</Alert>}
        {listing.isSuccess && (rental ? (
          <Stack component="article" gap="lg">
            <Title order={1}>{rental.title}</Title>
            {rental.photos.length > 0 && <SimpleGrid component="ul" aria-label="Listing photos" cols={{ base: 1, sm: 2 }} p={0} m={0} style={{ listStyle: 'none' }}>
              {rental.photos.map((photo, index) => <li key={photo.id}>
                <ListingPhotoImage photo={photo} src={api.listingPhotoUrl(id, photo.id)}
                  alt={`${rental.title}, photo ${index + 1}`} />
              </li>)}
            </SimpleGrid>}
            {rental.maxGuests !== null && <Text>Guest capacity: {rental.maxGuests}</Text>}
            {rental.description && <Text>{rental.description}</Text>}
            {rental.ownerContactAvailable && <ContactOwner listingId={id} />}
            <StayEstimate key={JSON.stringify([id, checkIn, checkOut])} id={id} checkIn={checkIn} checkOut={checkOut} />
          </Stack>
        ) : <Title order={1}>Rental unavailable</Title>)}
      </Stack>
    </Container>
  )
}

function ContactOwner({ listingId }: { listingId: string }) {
  const renter = useRenterSession()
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

  if (renter === 'signed-out') return <Text><a href="/login">Sign in to contact the owner</a></Text>
  if (!renter) return null
  return (
    <>
      <Button loading={open.isPending} onClick={() => open.mutate(renter)}>Contact owner</Button>
      {open.isError && <Alert color="red">{open.error.message}</Alert>}
    </>
  )
}
