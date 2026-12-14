import { api, isSuccess } from './api'
import { Alert, Button } from '@mantine/core'
import { DatePickerInput } from '@mantine/dates'
import { propertyDay } from './propertyDay'
import { useEffect, useRef, useState, type SubmitEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useRouter } from '@tanstack/react-router'
import { Map, Marker, NavigationControl } from 'maplibre-gl'
import { warsawMapStyle } from './warsawMapStyle'
import 'maplibre-gl/dist/maplibre-gl.css'
import './discovery.css'
import type { components, operations } from './api.generated'

type Viewport = Omit<operations['searchListings']['parameters']['query'], keyof StayDates>
type StayDates = components['schemas']['StayDates']
type Listing = components['schemas']['ListingSearchResult']['listings'][number]

const initialViewport: Viewport = { west: 20.95, south: 52.17, east: 21.10, north: 52.29 }
const emptyListings: Listing[] = []

export function Discovery() {
  const router = useRouter()
  const container = useRef<HTMLDivElement>(null)
  const map = useRef<Map | null>(null)
  const [viewport, setViewport] = useState(initialViewport)
  const [dates, setDates] = useState<StayDates | null>(null)
  const [checkIn, setCheckIn] = useState<string | null>(null)
  const [checkOut, setCheckOut] = useState<string | null>(null)
  const [dateError, setDateError] = useState(false)
  const [mapUnavailable, setMapUnavailable] = useState(false)
  const search = useQuery({
    queryKey: ['listings', viewport, dates],
    queryFn: async ({ signal }) => {
      const response = await api.searchListings({ ...viewport, ...dates }, signal)
      if (!isSuccess(response.status)) throw new Error('Search unavailable')
      return response.data
    },
  })
  const listings = search.data?.listings ?? emptyListings

  useEffect(() => {
    if (!container.current) return

    let instance: Map
    try {
      instance = new Map({
        container: container.current,
        bounds: [initialViewport.west, initialViewport.south, initialViewport.east, initialViewport.north],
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

    instance.addControl(new NavigationControl({ showCompass: false }))
    map.current = instance
    const updateViewport = () => {
      const bounds = instance.getBounds()
      setViewport({
        west: bounds.getWest(),
        south: bounds.getSouth(),
        east: bounds.getEast(),
        north: bounds.getNorth(),
      })
    }
    instance.on('moveend', updateViewport)
    updateViewport()

    return () => {
      map.current = null
      instance.remove()
    }
  }, [])

  useEffect(() => {
    const instance = map.current
    if (!instance) return

    const markers = listings.map(listing => {
      const pin = document.createElement('a')
      pin.className = 'listing-pin'
      pin.href = router.buildLocation({ to: '/listings/$id', params: { id: listing.id }, search: dates ?? {} }).href
      pin.setAttribute('aria-label', listing.title)
      pin.title = listing.title
      const marker = new Marker({ element: pin }).setLngLat([listing.longitude, listing.latitude])
      return marker.addTo(instance)
    })
    return () => markers.forEach(marker => marker.remove())
  }, [dates, listings, router])

  function applyDates(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!checkIn || checkIn < propertyDay() || !checkOut || checkIn >= checkOut) {
      setDateError(true)
      return
    }
    setDateError(false)
    if (dates?.checkIn === checkIn && dates.checkOut === checkOut) {
      void search.refetch()
    } else {
      setDates({ checkIn, checkOut })
    }
  }

  function clearDates() {
    setCheckIn(null)
    setCheckOut(null)
    setDates(null)
    setDateError(false)
  }

  return (
    <section className="discovery" aria-label="Find a rental">
      <form className="discovery-dates" aria-label="Stay dates" onSubmit={applyDates}
        onReset={clearDates}>
        <DatePickerInput label="Check-in" placeholder="Select date" minDate={propertyDay()} maxDate="9999-12-31" withAsterisk
          value={checkIn} onChange={setCheckIn} />
        <DatePickerInput label="Checkout" placeholder="Select date" maxDate="9999-12-31" withAsterisk
          value={checkOut} onChange={setCheckOut} />
        <Button type="submit">Search dates</Button>
        <Button type="reset">Clear dates</Button>
        {dateError && <Alert color="red" className="discovery-date-error">Choose check-in today or later in Warsaw and a later checkout date.</Alert>}
      </form>
      <div className="discovery-map" ref={container} aria-label="Rental map" hidden={mapUnavailable} />
      <div aria-live="polite">
        <h2>Rentals in this area</h2>
        {!mapUnavailable && <p>Map detail is limited to parts of Warsaw.</p>}
        {mapUnavailable && <p>The map is unavailable. Showing rentals in the initial area.</p>}
        {search.isPending && <p>Finding rentals…</p>}
        {search.isError && <Alert color="red">Rentals could not be loaded.</Alert>}
        {search.isSuccess && listings.length === 0 && <p>{dates ? 'No rentals available for these dates in this area.' : 'No rentals in this area.'}</p>}
        {search.data?.truncated && <p>Showing 100 rentals. Zoom in to narrow the search.</p>}
        {listings.length > 0 && <ul>{listings.map(listing => (
          <li key={listing.id}>
            <Link to="/listings/$id" params={{ id: listing.id }} search={dates ?? {}}>{listing.title}</Link>
          </li>
        ))}</ul>}
      </div>
    </section>
  )
}
