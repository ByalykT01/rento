import { api, isSuccess } from './api'
import { Alert, Button } from '@mantine/core'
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
    <section className={showMap ? 'discovery with-map' : 'discovery'} aria-label="Find a rental">
      <form className="discovery-dates" aria-label="Stay dates" onSubmit={applyDates}
        onReset={clearDates}>
        <DatePickerInput name="checkIn" label="Check-in" placeholder="Select date" minDate={propertyDay()} maxDate="9999-12-31" withAsterisk
          value={checkIn} onChange={setCheckIn} />
        <DatePickerInput name="checkOut" label="Checkout" placeholder="Select date" maxDate="9999-12-31" withAsterisk
          value={checkOut} onChange={setCheckOut} />
        <Button type="submit">Search dates</Button>
        <Button variant="default" type="reset">Clear dates</Button>
        {dateError && <Alert color="red" className="discovery-date-error">Choose check-in today or later in Warsaw and a later checkout date.</Alert>}
      </form>
      {narrow && !mapUnavailable && <Button variant="default"
        onClick={() => {
          setOverview(false)
          setMobileMap(!mobileMap)
        }}>
        {mobileMap ? 'Show list' : 'Show map'}
      </Button>}
      {showMap && <Suspense fallback={<p role="status">Loading map…</p>}>
        <RentalMap viewport={viewport} features={features} dates={dates} overview={overview}
          setOverview={setOverview} setMapUnavailable={setMapUnavailable} />
      </Suspense>}
      <div className="rental-results" aria-live="polite">
        {overview ? <p>Select a cluster or search dates to see rentals in that area.</p> : <>
          <h2>Rentals in this area{snapshot && <span> ({snapshot.total})</span>}</h2>
          {mapUnavailable && <p>The map is unavailable. Choose a rental from the list.</p>}
          {search.isPending && <p>Finding rentals…</p>}
          {search.isError && !search.isFetchNextPageError && <Alert color="red">Rentals could not be loaded.{' '}
            <Button variant="subtle" size="sm" onClick={() => void search.refetch()}>Try again</Button>
          </Alert>}
          {search.isSuccess && listings.length === 0 && <p>{dates ? 'No rentals available for these dates in this area.' : 'No rentals in this area.'}</p>}
          {showList && snapshot && snapshot.total > listings.length && <p>Showing {listings.length} of {snapshot.total} rentals.</p>}
          {showList && listings.length > 0 && <ul>{listings.map(listing => (
            <li key={listing.id}>
              <Link to="/listings/$id" params={{ id: listing.id }} search={dates ?? {}}>{listing.title}</Link>
              {listing.price && <span><strong>{pln.format(listing.price.totalGrosz / 100)}</strong> for {listing.price.nights} {listing.price.nights === 1 ? 'night' : 'nights'}</span>}
            </li>
          ))}</ul>}
          {search.isFetchNextPageError && <Alert color="red">More rentals could not be loaded.</Alert>}
          {showList && search.hasNextPage && <Button loading={search.isFetchingNextPage} onClick={() => void search.fetchNextPage()}>
            Load more
          </Button>}
        </>}
      </div>
    </section>
  )
}
