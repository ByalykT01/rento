import { ContactOwner } from '../messaging/ContactOwner'
import { Alert, Button, Container, Grid, Group, Stack, Title, Text } from '@mantine/core'
import { Link, useParams, useSearch } from '@tanstack/react-router'
import { useListing } from './listingQuery'
import { ListingGallery } from './ListingGallery'
import { StayEstimate } from './StayEstimate'
import { listingSearch } from './listingSearch'

export function ListingPage() {
  const { id } = useParams({ from: '/listings/$id' })
  const search = useSearch({ from: '/listings/$id', select: listingSearch, structuralSharing: true })
  const { fromDiscovery, ...results } = search
  const { checkIn, checkOut, area } = results
  const listing = useListing(id)

  const rental = listing.data

  return (
    <Container className="page-content" px={0} size={rental?.photos.length ? '76rem' : '60rem'}>
      <Stack gap="lg">
        {(fromDiscovery || area) && rental !== null && <Link to="/" search={results}>Back to search results</Link>}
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
                <StayEstimate key={JSON.stringify([rental.id, checkIn, checkOut])} id={rental.id} search={search} />
              </Grid.Col>
            </Grid>
          </Stack>
        ) : <Stack align="flex-start" gap="md">
          <Title order={1}>Rental unavailable</Title>
          <Text>This rental is no longer available to browse.</Text>
          <Button renderRoot={props => <Link {...props} to="/" search={results} />}>Browse rentals</Button>
        </Stack>)}
      </Stack>
    </Container>
  )
}
