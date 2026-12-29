import type { Map, MapLayerMouseEvent } from 'maplibre-gl'

const source = 'rental-overview'
const circles = 'rental-overview-circles'
const labels = 'rental-overview-counts'

export function showCityOverview(map: Map, onSelect: () => void, mapIsMounted: () => boolean) {
  function removeTiles() {
    if (map.getLayer(labels)) map.removeLayer(labels)
    if (map.getLayer(circles)) map.removeLayer(circles)
    if (map.getSource(source)) map.removeSource(source)
  }

  function refreshTiles() {
    removeTiles()
    if (document.hidden) return

    map.addSource(source, {
      type: 'vector',
      tiles: [`${window.location.origin}/api/overview/{z}/{x}/{y}.mvt`],
      minzoom: 6,
      maxzoom: 14,
      promoteId: 'cell_id',
    })
    map.addLayer({
      id: circles,
      source,
      'source-layer': 'rentals',
      type: 'circle',
      paint: {
        'circle-radius': ['step', ['get', 'count'], 11, 10, 15, 100, 19, 1000, 23],
        'circle-color': '#184866',
        'circle-stroke-width': 1.5,
        'circle-stroke-color': '#fff',
      },
    })
    map.addLayer({
      id: labels,
      source,
      'source-layer': 'rentals',
      type: 'symbol',
      layout: { 'text-field': ['to-string', ['get', 'count']], 'text-font': ['sans-serif'], 'text-size': 12 },
      paint: { 'text-color': '#fff' },
    })
  }

  function select(event: MapLayerMouseEvent) {
    // The same buffered cell may appear in several tiles. Handle one feature per click.
    const feature = event.features?.[0]
    if (feature?.geometry.type !== 'Point') return
    const [longitude, latitude] = feature.geometry.coordinates
    onSelect()
    map.easeTo({ center: [longitude, latitude], zoom: Math.min(map.getZoom() + 2, map.getMaxZoom()) })
  }

  refreshTiles()
  map.on('click', circles, select)
  const timer = window.setInterval(refreshTiles, 20_000)
  document.addEventListener('visibilitychange', refreshTiles)
  return () => {
    window.clearInterval(timer)
    document.removeEventListener('visibilitychange', refreshTiles)
    if (mapIsMounted()) {
      map.off('click', circles, select)
      removeTiles()
    }
  }
}
