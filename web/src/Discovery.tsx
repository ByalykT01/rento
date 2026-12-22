import { api, isSuccess } from './api'
import { Alert, Button } from '@mantine/core'
import { DatePickerInput } from '@mantine/dates'
import { propertyDay } from './propertyDay'
import { useEffect, useMemo, useRef, useState, type SubmitEvent } from 'react'
import { useInfiniteQuery } from '@tanstack/react-query'
import { Link, useNavigate, useRouter, useSearch } from '@tanstack/react-router'
import { Map, Marker, NavigationControl } from 'maplibre-gl'
import { warsawMapStyle } from './warsawMapStyle'
import { showCityOverview } from './cityOverview'
import 'maplibre-gl/dist/maplibre-gl.css'
import './discovery.css'
import type { components } from './api.generated'

import { initialViewport } from './discoverySearch'
type SearchResult = components['schemas']['ListingSearchResult']
type MapFeature = SearchResult['features'][number]

const emptyFeatures: MapFeature[] = []
const pln = new Intl.NumberFormat(undefined, { style: 'currency', currency: 'PLN' })

export function Discovery() {
  const router = useRouter()
  const container = useRef<HTMLDivElement>(null)
  const map = useRef<Map | null>(null)
  const navigate = useNavigate({ from: '/' })
  const applied = useSearch({ from: '/' })
  const viewport = applied.area ?? initialViewport
  const [startingArea] = useState(viewport)
  const dates = useMemo(() => applied.checkIn && applied.checkOut
    ? { checkIn: applied.checkIn, checkOut: applied.checkOut } : null, [applied.checkIn, applied.checkOut])
  const [checkIn, setCheckIn] = useState<string | null>(applied.checkIn ?? null)
  const [checkOut, setCheckOut] = useState<string | null>(applied.checkOut ?? null)
  const [dateError, setDateError] = useState(false)
  const [mapUnavailable, setMapUnavailable] = useState(false)
  const [mapReady, setMapReady] = useState(false)
  const [overview, setOverview] = useState(false)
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

  useEffect(() => {
    if (!container.current) return

    let instance: Map
    try {
      instance = new Map({
        container: container.current,
        bounds: [startingArea.west, startingArea.south, startingArea.east, startingArea.north],
        maxBounds: [13.5, 48.5, 24.5, 55.5],
        dragRotate: false,
        pitchWithRotate: false,
        style: warsawMapStyle,
      })
    } catch {
      // eslint-disable-next-line react-hooks/set-state-in-effect -- MapLibre initialization can fail after mounting.
      setMapUnavailable(true)
      return
    }

    instance.once('load', () => setMapReady(true))
    instance.addControl(new NavigationControl({ showCompass: false }))
    map.current = instance
    let settleTimer: ReturnType<typeof setTimeout>
    const updateViewport = () => {
      const bounds = instance.getBounds()
      const area = {
        west: bounds.getWest(),
        south: bounds.getSouth(),
        east: bounds.getEast(),
        north: bounds.getNorth(),
        zoom: Math.min(22, Math.floor(instance.getZoom())),
      }
      void navigate({ search: previous => ({ ...previous, area }), replace: true, resetScroll: false })
    }
    instance.on('moveend', () => {
      clearTimeout(settleTimer)
      settleTimer = setTimeout(updateViewport, 120)
    })
    if (startingArea === initialViewport) updateViewport()

    return () => {
      clearTimeout(settleTimer)
      map.current = null
      instance.remove()
    }
  }, [navigate, startingArea])

  useEffect(() => {
    const instance = map.current
    if (!instance || overview) return

    const markers = features.map(feature => {
      let pin: HTMLAnchorElement | HTMLButtonElement
      if (feature.kind === 'cluster') {
        pin = document.createElement('button')
        pin.type = 'button'
        pin.className = 'listing-pin listing-cluster'
        pin.textContent = String(feature.count)
        pin.setAttribute('aria-label', `Zoom in on ${feature.count} rentals`)
        pin.onclick = () => instance.easeTo({
          center: [feature.longitude, feature.latitude],
          zoom: Math.min(instance.getZoom() + 2, instance.getMaxZoom()),
        })
      } else {
        pin = document.createElement('a')
        pin.className = 'listing-pin'
        pin.href = router.buildLocation({ to: '/listings/$id', params: { id: feature.id }, search: dates ?? {} }).href
        const title = feature.title ?? 'Rental'
        pin.setAttribute('aria-label', title)
        pin.title = title
      }
      return new Marker({ element: pin }).setLngLat([feature.longitude, feature.latitude]).addTo(instance)
    })
    return () => markers.forEach(marker => marker.remove())
  }, [dates, features, overview, router])

  useEffect(() => {
    const instance = map.current
    if (!overview || !mapReady || !instance) return
    return showCityOverview(instance, () => setOverview(false), () => map.current === instance)
  }, [mapReady, overview])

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
    <section className="discovery" aria-label="Find a rental">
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
      <div className="discovery-map" ref={container} aria-label="Rental map" hidden={mapUnavailable} />
      <div aria-live="polite">
        {mapReady && !dates && <Button variant="default" type="button" aria-pressed={overview}
          onClick={() => setOverview(value => !value)}>City overview</Button>}
        {overview ? <p>Select a cluster or search dates to see rentals in that area.</p> : <>
          <h2>Rentals in this area</h2>
          {!mapUnavailable && <p>Map detail is limited to parts of Warsaw.</p>}
          {mapUnavailable && <p>The map is unavailable. Showing rentals in the initial area.</p>}
          {search.isPending && <p>Finding rentals…</p>}
          {search.isError && !search.isFetchNextPageError && <Alert color="red">Rentals could not be loaded.</Alert>}
          {search.isSuccess && listings.length === 0 && <p>{dates ? 'No rentals available for these dates in this area.' : 'No rentals in this area.'}</p>}
          {snapshot && snapshot.total > listings.length && <p>Showing {listings.length} of {snapshot.total} rentals.</p>}
          {listings.length > 0 && <ul>{listings.map(listing => (
            <li key={listing.id}>
              <Link to="/listings/$id" params={{ id: listing.id }} search={dates ?? {}}>{listing.title}</Link>
              {listing.price && <span> · {pln.format(listing.price.totalGrosz / 100)} for {listing.price.nights} {listing.price.nights === 1 ? 'night' : 'nights'}</span>}
            </li>
          ))}</ul>}
          {search.isFetchNextPageError && <Alert color="red">More rentals could not be loaded.</Alert>}
          {search.hasNextPage && <Button loading={search.isFetchingNextPage} onClick={() => void search.fetchNextPage()}>
            Load more
          </Button>}
        </>}
      </div>
    </section>
  )
}
