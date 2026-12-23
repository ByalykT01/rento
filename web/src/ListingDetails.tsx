import { api, isSuccess } from './api'
import { Alert, Button, Container, Grid, Group, Stack, Title, Text } from '@mantine/core'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useParams, useSearch, useNavigate } from '@tanstack/react-router'
import { ListingGallery } from './ListingGallery'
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
    <Container className="page-content" px={0} size={rental?.photos.length ? '76rem' : '60rem'}>
      <Stack gap="lg">
        {listing.isPending && <Text role="status">Loading rental…</Text>}
        {listing.isError && <Alert color="red" title="Rental details could not be loaded"><Button variant="light" color="red" onClick={() => void listing.refetch()}>Try again</Button></Alert>}
        {listing.isSuccess && (rental ? (
          <Stack component="article" gap="lg">
            <Title order={1}>{rental.title}</Title>
            {rental.maxGuests !== null && <Text c="var(--muted)">Guest capacity: {rental.maxGuests}</Text>}
            <Grid gap={{ base: 'lg', md: 'xl' }} align="flex-start">
              <Grid.Col span={{ base: 12, md: rental.photos.length ? 7 : 6 }}>
                <Stack gap="lg">
                  {rental.photos.length > 0 && <ListingGallery key={id} listing={rental} />}
                  <Stack gap="xs">
                    <Title order={2}>About this rental</Title>
                    {rental.description
                      ? <Text style={{ whiteSpace: 'pre-wrap' }}>{rental.description}</Text>
                      : <Text c="var(--muted)">The owner has not added a description yet.</Text>}
                    {rental.photos.length === 0 && <Text size="sm" c="var(--muted)">No listing photos have been added.</Text>}
                  </Stack>
                  {rental.ownerContactAvailable && <Group><ContactOwner listingId={id} /></Group>}
                </Stack>
              </Grid.Col>
              <Grid.Col span={{ base: 12, md: rental.photos.length ? 5 : 6 }}>
                <StayEstimate key={JSON.stringify([id, checkIn, checkOut])} id={id} checkIn={checkIn} checkOut={checkOut} />
              </Grid.Col>
            </Grid>
          </Stack>
        ) : <Stack align="flex-start" gap="md">
          <Title order={1}>Rental unavailable</Title>
          <Text>This rental is no longer available to browse.</Text>
          <Button component={Link} to="/">Browse rentals</Button>
        </Stack>)}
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
