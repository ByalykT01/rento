import { Alert, Button } from '@mantine/core'
import { DatePickerInput } from '@mantine/dates'
import { useEffect, useRef, useState, type SubmitEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useRouter } from '@tanstack/react-router'
import { Map, Marker } from 'maplibre-gl'
import 'maplibre-gl/dist/maplibre-gl.css'
import './discovery.css'

type Viewport = { west: number; south: number; east: number; north: number }
type Listing = { id: string; title: string; longitude: number; latitude: number }
type StayDates = { checkIn: string; checkOut: string }
type SearchResult = { listings: Listing[]; truncated: boolean }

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
    queryFn: async ({ signal }): Promise<SearchResult> => {
      const { west, south, east, north } = viewport
      const params = new URLSearchParams({
        west: String(west), south: String(south), east: String(east), north: String(north),
      })
      if (dates) {
        params.set('checkIn', dates.checkIn)
        params.set('checkOut', dates.checkOut)
      }
      const response = await fetch(`/api/listings?${params}`, { signal })
      if (!response.ok) throw new Error('Search unavailable')
      return response.json()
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
        style: {
          version: 8,
          sources: {},
          layers: [{ id: 'background', type: 'background', paint: { 'background-color': '#e7eef4' } }],
        },
      })
    } catch {
      // eslint-disable-next-line react-hooks/set-state-in-effect -- MapLibre initialization can fail after mounting.
      setMapUnavailable(true)
      return
    }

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
    if (!checkIn || !checkOut || checkIn >= checkOut) {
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
        <DatePickerInput label="Check-in" placeholder="Select date" maxDate="9999-12-31" withAsterisk
          value={checkIn} onChange={setCheckIn} />
        <DatePickerInput label="Checkout" placeholder="Select date" maxDate="9999-12-31" withAsterisk
          value={checkOut} onChange={setCheckOut} />
        <Button type="submit">Search dates</Button>
        <Button type="reset">Clear dates</Button>
        {dateError && <Alert color="red" className="discovery-date-error">Choose both dates, with checkout after check-in.</Alert>}
      </form>
      <div className="discovery-map" ref={container} aria-label="Rental map" hidden={mapUnavailable} />
      <div aria-live="polite">
        <h2>Rentals in this area</h2>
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
