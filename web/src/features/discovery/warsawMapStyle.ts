import type { StyleSpecification } from 'maplibre-gl'

export const warsawMapStyle: StyleSpecification = {
  version: 8,
  sources: {
    warsaw: {
      type: 'geojson',
      data: '/maps/warsaw.geojson',
      attribution: '© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>',
    },
  },
  layers: [
    { id: 'land', type: 'background', paint: { 'background-color': '#f2efe9' } },
    {
      id: 'parks',
      type: 'fill',
      source: 'warsaw',
      filter: ['==', ['get', 'kind'], 'park'],
      paint: { 'fill-color': '#cbdcc3' },
    },
    {
      id: 'water',
      type: 'fill',
      source: 'warsaw',
      filter: ['==', ['get', 'kind'], 'water'],
      paint: { 'fill-color': '#abcfe4' },
    },
    {
      id: 'river',
      type: 'line',
      source: 'warsaw',
      filter: ['==', ['get', 'kind'], 'river'],
      layout: { 'line-cap': 'round', 'line-join': 'round' },
      paint: {
        'line-color': '#abcfe4',
        'line-width': ['interpolate', ['exponential', 2], ['zoom'], 10, 4, 17, 256],
      },
    },
    {
      id: 'streets',
      type: 'line',
      source: 'warsaw',
      filter: ['==', ['get', 'kind'], 'street'],
      minzoom: 12,
      layout: { 'line-cap': 'round', 'line-join': 'round' },
      paint: { 'line-color': '#fff', 'line-width': ['interpolate', ['linear'], ['zoom'], 12, 1, 16, 5] },
    },
    {
      id: 'main-roads',
      type: 'line',
      source: 'warsaw',
      filter: ['==', ['get', 'kind'], 'main-road'],
      layout: { 'line-cap': 'round', 'line-join': 'round' },
      paint: { 'line-color': '#ceb18c', 'line-width': ['interpolate', ['linear'], ['zoom'], 10, 1, 16, 5] },
    },
    {
      id: 'river-label',
      type: 'symbol',
      source: 'warsaw',
      filter: ['==', ['get', 'kind'], 'river'],
      layout: { 'symbol-placement': 'line', 'text-field': ['get', 'name'], 'text-font': ['sans-serif'], 'text-size': 14 },
      paint: { 'text-color': '#245675', 'text-halo-color': '#e8f4fa', 'text-halo-width': 1 },
    },
    {
      id: 'street-labels',
      type: 'symbol',
      source: 'warsaw',
      minzoom: 14,
      filter: ['in', ['get', 'kind'], ['literal', ['street', 'main-road']]],
      layout: { 'symbol-placement': 'line', 'text-field': ['get', 'name'], 'text-font': ['sans-serif'], 'text-size': 12 },
      paint: { 'text-color': '#55493c', 'text-halo-color': '#fff', 'text-halo-width': 1 },
    },
  ],
}
