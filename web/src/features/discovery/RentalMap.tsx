import { Box, Button, Group, Text } from '@mantine/core'
import { useEffect, useRef, useState } from 'react'
import { useNavigate, useRouter } from '@tanstack/react-router'
import type { components } from '../../api.generated'
import { initialViewport, type Viewport } from './discoverySearch'
import { Map, Marker, NavigationControl } from 'maplibre-gl'
import { warsawMapStyle } from './warsawMapStyle'
import { showCityOverview } from './cityOverview'
import 'maplibre-gl/dist/maplibre-gl.css'

export type MapProps = {
  viewport: Viewport
  features: components['schemas']['ListingSearchResult']['features']
  dates: components['schemas']['StayDates'] | null
  overview: boolean
  setOverview: (active: boolean) => void
  setMapUnavailable: (failed: boolean) => void
}

export default function RentalMap({ viewport, features, dates, overview, setOverview, setMapUnavailable }: MapProps) {
  const router = useRouter()
  const navigate = useNavigate({ from: '/' })
  const container = useRef<HTMLDivElement>(null)
  const map = useRef<Map | null>(null)
  const [startingArea] = useState(viewport)
  const cameraArea = useRef(startingArea)
  const settleTimer = useRef<ReturnType<typeof setTimeout>>(undefined)
  const [mapReady, setMapReady] = useState(false)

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
      setMapUnavailable(true)
      return
    }

    instance.once('load', () => setMapReady(true))
    instance.addControl(new NavigationControl({ showCompass: false }))
    map.current = instance
    cameraArea.current = startingArea
    const updateViewport = () => {
      // The map can finish loading while another lazy route is opening.
      if (router.history.location.pathname !== '/') return
      const bounds = instance.getBounds()
      const area = {
        west: bounds.getWest(),
        south: bounds.getSouth(),
        east: bounds.getEast(),
        north: bounds.getNorth(),
        zoom: Math.min(22, Math.floor(instance.getZoom())),
      }
      cameraArea.current = area
      void navigate({ search: previous => ({ ...previous, area }), replace: true, resetScroll: false })
    }
    function scheduleUpdate() {
      clearTimeout(settleTimer.current)
      settleTimer.current = setTimeout(updateViewport, 120)
    }
    instance.on('moveend', event => {
      if (!('fromSearch' in event)) scheduleUpdate()
    })
    if (startingArea === initialViewport) scheduleUpdate()

    return () => {
      clearTimeout(settleTimer.current)
      map.current = null
      instance.remove()
    }
  }, [navigate, router, startingArea, setMapUnavailable])

  useEffect(() => {
    const instance = map.current
    const current = cameraArea.current
    const { west, south, east, north, zoom } = viewport
    if (!instance || (current.west === west && current.south === south &&
      current.east === east && current.north === north && current.zoom === zoom)) return

    // A route change supersedes any unsettled pan. Ignore its own moveend.
    clearTimeout(settleTimer.current)
    cameraArea.current = viewport
    setOverview(false)
    instance.fitBounds([west, south, east, north], { animate: false }, { fromSearch: true })
  }, [viewport, setOverview])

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
        pin.href = router.buildLocation({ to: '/listings/$id', params: { id: feature.id },
          search: { ...dates, fromDiscovery: true, area: viewport === initialViewport ? undefined : viewport } }).href
        const title = feature.title ?? 'Rental'
        pin.setAttribute('aria-label', title)
        pin.title = title
      }
      return new Marker({ element: pin }).setLngLat([feature.longitude, feature.latitude]).addTo(instance)
    })
    return () => markers.forEach(marker => marker.remove())
  }, [dates, features, overview, router, viewport])

  useEffect(() => {
    const instance = map.current
    if (!overview || !mapReady || !instance) return
    return showCityOverview(instance, () => setOverview(false), () => map.current === instance)
  }, [mapReady, overview, setOverview])

  return (
    <Box className="map-panel">
      <div className="discovery-map" ref={container} aria-label="Rental map" />
      <Group gap="sm" mt="sm">
        {mapReady && !dates && <Button variant="default" size="sm" aria-pressed={overview}
          onClick={() => setOverview(!overview)}>City overview</Button>}
        <Text size="xs" c="var(--muted)">Map detail is limited to parts of Warsaw.</Text>
      </Group>
    </Box>
  )
}
