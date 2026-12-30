import { Alert, Button, Stack, Text, Title } from '@mantine/core'
import { Link } from '@tanstack/react-router'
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
    <Stack className="rental-results" gap="sm" aria-live="polite">
      {overview ? <Text>Select a cluster or search dates to see rentals in that area.</Text> : <>
        <Title order={2}>Rentals in this area{total !== undefined && <span> ({total})</span>}</Title>
        {mapUnavailable && <Text>The map is unavailable. Choose a rental from the list.</Text>}
        {search.isPending && <Text>Finding rentals…</Text>}
        {search.isError && !search.isFetchNextPageError && <Alert color="red">
          Rentals could not be loaded.{' '}
          <Button variant="subtle" size="sm" onClick={() => void search.refetch()}>Try again</Button>
        </Alert>}
        {search.isSuccess && !listings.length &&
          <Text>{applied.checkIn ? 'No rentals available for these dates in this area.' : 'No rentals in this area.'}</Text>}
        {showList && total !== undefined && total > listings.length && <Text size="sm" c="var(--muted)">
          Showing {listings.length} of {total} rentals.
        </Text>}
        {showList && listings.length > 0 && <ul>
          {listings.map(({ id, title, price }) => (
            <li key={id}>
              <Link to="/listings/$id" params={{ id }} search={{ ...applied, fromDiscovery: true }}>{title}</Link>
              {price && <div className="rental-price">
                <strong>{formatGrosz(price.totalGrosz)}</strong> for {price.nights} {price.nights === 1 ? 'night' : 'nights'}
                {price.nights > 1 && <span>{formatGrosz(price.nightlyRateGrosz)} / night</span>}
              </div>}
            </li>
          ))}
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
