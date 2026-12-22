import { api, isSuccess } from './api'
import { Alert, Button, Card, Grid, SimpleGrid, Stack, Text, Title } from '@mantine/core'
import { DatePickerInput } from '@mantine/dates'
import { propertyDay } from './propertyDay'
import { lazy, Suspense, useEffect, useMemo, useState, type ComponentType, type SubmitEvent } from 'react'
import { useInfiniteQuery } from '@tanstack/react-query'
import { Link, useNavigate, useSearch } from '@tanstack/react-router'
import { useMediaQuery } from '@mantine/hooks'
import type { MapProps } from './RentalMap'
import './discovery.css'
import type { components } from './api.generated'
import { initialViewport } from './discoverySearch'

type SearchResult = components['schemas']['ListingSearchResult']
type MapFeature = SearchResult['features'][number]

const emptyFeatures: MapFeature[] = []
const pln = new Intl.NumberFormat(undefined, { style: 'currency', currency: 'PLN' })

function MapLoadError({ setMapUnavailable }: MapProps) {
  useEffect(() => { setMapUnavailable(true) }, [setMapUnavailable])
  return null
}

const RentalMap = lazy<ComponentType<MapProps>>(() => import('./RentalMap').catch(() => ({ default: MapLoadError })))

export function Discovery() {
  const narrow = useMediaQuery('(max-width: 48em)', false, { getInitialValueInEffect: false })
  const [mobileMap, setMobileMap] = useState(false)
  const navigate = useNavigate({ from: '/' })
  const applied = useSearch({ from: '/' })
  const viewport = applied.area ?? initialViewport
  const dates = useMemo(() => applied.checkIn && applied.checkOut
    ? { checkIn: applied.checkIn, checkOut: applied.checkOut } : null, [applied.checkIn, applied.checkOut])
  const [checkIn, setCheckIn] = useState<string | null>(applied.checkIn ?? null)
  const [checkOut, setCheckOut] = useState<string | null>(applied.checkOut ?? null)
  const [dateError, setDateError] = useState(false)
  const [mapUnavailable, setMapUnavailable] = useState(false)
  const showMap = !mapUnavailable && (!narrow || mobileMap)
  const showList = !narrow || !showMap
  const [cityMode, setOverview] = useState(false)
  const overview = cityMode && showMap && !dates
  const search = useInfiniteQuery({
    enabled: !overview,
    queryKey: ['listings', viewport, dates],
    initialPageParam: null as string | null,
    queryFn: async ({ signal, pageParam }): Promise<SearchResult> => {
      const response = await api.searchListings({ ...viewport, ...dates, cursor: pageParam ?? undefined }, signal)
      if (!isSuccess(response.status)) throw new Error('Search unavailable')
      return response.data
    },
    getNextPageParam: page => page.nextCursor ?? undefined,
  })
  const snapshot = search.data?.pages[0]
  const features = snapshot?.features ?? emptyFeatures
  const listings = search.data?.pages.flatMap(page => page.listings) ?? []

  function applyDates(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!checkIn || checkIn < propertyDay() || !checkOut || checkIn >= checkOut) {
      setDateError(true)
      return
    }
    setDateError(false)
    setOverview(false)
    if (dates?.checkIn === checkIn && dates.checkOut === checkOut) {
      void search.refetch()
    } else {
      void navigate({ search: previous => ({ ...previous, checkIn, checkOut }), replace: true, resetScroll: false })
    }
  }

  function clearDates() {
    setCheckIn(null)
    setCheckOut(null)
    void navigate({ search: { area: applied.area }, replace: true, resetScroll: false })
    setDateError(false)
  }

  return (
    <Stack component="section" gap="xl" aria-label="Find a rental">
      <form aria-label="Stay dates" onSubmit={applyDates} onReset={clearDates}>
        <SimpleGrid cols={{ base: 2, sm: 4 }} spacing="sm" className="discovery-dates">
          <DatePickerInput name="checkIn" label="Check-in" placeholder="Select date" minDate={propertyDay()} maxDate="9999-12-31" withAsterisk
            value={checkIn} onChange={setCheckIn} />
          <DatePickerInput name="checkOut" label="Checkout" placeholder="Select date" maxDate="9999-12-31" withAsterisk
            value={checkOut} onChange={setCheckOut} />
          <Button type="submit">Search dates</Button>
          <Button variant="default" type="reset">Clear dates</Button>
          {dateError && <Alert color="red" className="discovery-date-error">Choose check-in today or later in Warsaw and a later checkout date.</Alert>}
        </SimpleGrid>
      </form>
      {narrow && !mapUnavailable && <Button variant="default"
        onClick={() => {
          setOverview(false)
          setMobileMap(!mobileMap)
        }}>
        {mobileMap ? 'Show list' : 'Show map'}
      </Button>}
      <Grid gap="xl" align="flex-start">
        {showMap && <Grid.Col span={narrow ? 12 : 7} order={narrow ? 1 : 2} className="map-column"><Suspense fallback={<Text role="status">Loading map…</Text>}>
          <RentalMap viewport={viewport} features={features} dates={dates} overview={overview}
            setOverview={setOverview} setMapUnavailable={setMapUnavailable} />
        </Suspense></Grid.Col>}
        <Grid.Col span={narrow || !showMap ? 12 : 5} order={narrow ? 2 : 1}>
          <Stack className="rental-results" gap="md" aria-live="polite">
            {overview ? <Text>Select a cluster or search dates to see rentals in that area.</Text> : <>
              <Title order={2}>Rentals in this area{snapshot && <Text component="span" inherit c="var(--muted)"> ({snapshot.total})</Text>}</Title>
              {mapUnavailable && <Text>The map is unavailable. Choose a rental from the list.</Text>}
              {search.isPending && <Text>Finding rentals…</Text>}
              {search.isError && !search.isFetchNextPageError && <Alert color="red">Rentals could not be loaded.{' '}
                <Button variant="subtle" size="sm" onClick={() => void search.refetch()}>Try again</Button>
              </Alert>}
              {search.isSuccess && listings.length === 0 && <Text>{dates ? 'No rentals available for these dates in this area.' : 'No rentals in this area.'}</Text>}
              {showList && snapshot && snapshot.total > listings.length && <Text>Showing {listings.length} of {snapshot.total} rentals.</Text>}
              {showList && listings.length > 0 && <Stack component="ul" gap="xs" p={0} m={0} style={{ listStyle: 'none' }}>{listings.map(listing => (
                <Card component="li" key={listing.id} withBorder padding="md">
                  <Link to="/listings/$id" params={{ id: listing.id }} search={dates ?? {}}>{listing.title}</Link>
                  {listing.price && <Text size="sm" c="var(--muted)"><Text component="span" inherit fw={700}>{pln.format(listing.price.totalGrosz / 100)}</Text> for {listing.price.nights} {listing.price.nights === 1 ? 'night' : 'nights'}</Text>}
                </Card>
              ))}</Stack>}
              {search.isFetchNextPageError && <Alert color="red">More rentals could not be loaded.</Alert>}
              {showList && search.hasNextPage && <Button loading={search.isFetchingNextPage} onClick={() => void search.fetchNextPage()}>
                Load more
              </Button>}
            </>}
          </Stack>
        </Grid.Col>
      </Grid>
    </Stack>
  )
}
