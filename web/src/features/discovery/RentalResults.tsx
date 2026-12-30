import { Alert, Button, Stack, Text, Title } from '@mantine/core'
import { Link } from '@tanstack/react-router'
import { api } from '../../api'
import { ListingPhotoImage } from '../../ListingPhotoImage'
import { formatGrosz } from '../../stayFormatting'
import type { DiscoverySearch } from './discoverySearch'
import type { useRentalSearch } from './useRentalSearch'

type Props = ReturnType<typeof useRentalSearch> & {
  applied: DiscoverySearch
  overview: boolean
  showList: boolean
  mapUnavailable: boolean
}

export function RentalResults({ search, listings, total, applied, overview, showList, mapUnavailable }: Props) {
  return (
    <Stack component="section" className="rental-results" gap="sm" aria-label="Rental results">
      {overview ? <Text role="status">Select a cluster or search dates to see rentals in that area.</Text> : <>
        <Stack gap="sm" aria-live="polite">
          <Title order={2}>Rentals in this area{total !== undefined && <span> ({total})</span>}</Title>
          {mapUnavailable && <Text>The map is unavailable. Choose a rental from the list.</Text>}
          {search.isPending && <Text>Finding rentals…</Text>}
          {search.isError && !search.isFetchNextPageError && <Alert color="red">
            Rentals could not be loaded.{' '}
            <Button variant="subtle" size="sm" onClick={() => void search.refetch()}>Try again</Button>
          </Alert>}
          {search.isSuccess && !listings.length &&
            <Text>{applied.minGuests || applied.maxTotalGrosz ? 'No rentals match these filters in this area.'
              : applied.checkIn ? 'No rentals available for these dates in this area.' : 'No rentals in this area.'}</Text>}
          {showList && total !== undefined && total > listings.length && <Text size="sm" c="var(--muted)">
            Showing {listings.length} of {total} rentals.
          </Text>}
        </Stack>
        {showList && listings.length > 0 && <ul>
          {listings.map(listing => <RentalCard key={listing.id} listing={listing} applied={applied} />)}
        </ul>}
        {showList && search.isFetchNextPageError && <Alert color="red">More rentals could not be loaded.</Alert>}
        {showList && search.hasNextPage && <Button loading={search.isFetchingNextPage}
          onClick={() => void search.fetchNextPage({ cancelRefetch: false })}>
          {search.isFetchNextPageError ? 'Retry loading more' : 'Load more'}
        </Button>}
      </>}
    </Stack>
  )
}

function RentalCard({ listing, applied }: { listing: Props['listings'][number]; applied: DiscoverySearch }) {
  const { id, title, price, maxGuests, coverPhoto } = listing
  return (
    <li>
      {coverPhoto && <div className="rental-cover">
        <ListingPhotoImage key={coverPhoto.id} photo={coverPhoto}
          src={api.listingPhotoUrl(id, coverPhoto.id, 'thumbnail')} alt="" />
      </div>}
      <div>
        <Link to="/listings/$id" params={{ id }} search={{ ...applied, fromDiscovery: true }}>{title}</Link>
        <Text size="sm" c="var(--muted)">{maxGuests
          ? `Up to ${maxGuests} ${maxGuests === 1 ? 'guest' : 'guests'}` : 'Capacity not listed'}</Text>
        {price && <div className="rental-price">
          <strong>{formatGrosz(price.totalGrosz)}</strong> for {price.nights} {price.nights === 1 ? 'night' : 'nights'}
          {price.nights > 1 && <span>{price.nightlyRateGrosz == null
            ? 'Nightly rates vary' : formatGrosz(price.nightlyRateGrosz) + ' / night'}</span>}
        </div>}
      </div>
    </li>
  )
}
