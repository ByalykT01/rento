// @vitest-environment jsdom
import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryHistory, createRouter, RouterProvider } from '@tanstack/react-router'
import { afterEach, expect, it, vi } from 'vitest'
import { api } from '../../api'
import { router } from '../../router'
import { sessionClient } from '../../session'
import { renderWithProviders } from '../../test/render'
import { response } from '../../test/response'
import { budgetField, discoverySearch, initialViewport, parseBudget } from './discoverySearch'

const camera = vi.hoisted(() => vi.fn())
vi.mock('maplibre-gl', () => ({
  Map: class {
    constructor(options: { bounds: number[] }) { camera(options.bounds) }
    once() {}
    on() {}
    addControl() {}
    remove() {}
    fitBounds(bounds: number[]) { camera(bounds) }
  },
  NavigationControl: class {},
}))

const area = { ...initialViewport, zoom: 12 }
const dates = { checkIn: '2099-06-01', checkOut: '2099-06-03' }
const first = {
  listings: [{ id: 'one', title: 'Garden flat', longitude: 21, latitude: 52.2, maxGuests: 4, coverPhoto: null, price: null }],
  total: 2, truncated: true, features: [], nextCursor: 'second',
}

afterEach(() => {
  cleanup()
  sessionClient.clear()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function openSearch(stay: Record<string, string> = dates, viewport: typeof area | null = area, mobile = true) {
  sessionClient.setQueryData(['session'], { renter: 'signed-out', owner: null })
  const params = new URLSearchParams(stay)
  if (viewport) params.set('area', JSON.stringify(viewport))
  const history = createMemoryHistory({ initialEntries: ['/?' + params] })
  const testRouter = createRouter({ routeTree: router.routeTree, history })
  renderWithProviders(<RouterProvider router={testRouter} />)
  if (mobile) vi.stubGlobal('matchMedia', () => ({ matches: true, addEventListener() {}, removeEventListener() {} }))
  return userEvent.setup()
}

it.each([dates, {}])('returns to mobile results without opening the map for %j', async stay => {
  vi.spyOn(api, 'searchListings').mockResolvedValue(response(first))
  vi.spyOn(api, 'listing').mockResolvedValue(response({
    id: 'one', title: 'Garden flat', description: null, maxGuests: null, ownerContactAvailable: false, photos: [],
  }))
  vi.spyOn(api, 'estimateStay').mockResolvedValue(response({
    nights: 2, currency: 'PLN', nightlyRateGrosz: 25000, totalGrosz: 50000,
    breakdown: [{ nights: 2, nightlyRateGrosz: 25000 }],
  }))
  const user = openSearch(stay, null)
  await user.click(await screen.findByRole('link', { name: 'Garden flat' }))
  const back = await screen.findByRole('link', { name: 'Back to search results' })
  await user.click(back)
  const result = await screen.findByRole('link', { name: 'Garden flat' })
  const params = new URL(result.getAttribute('href')!, location.href).searchParams
  expect(params.get('checkIn')).toBe('checkIn' in stay ? stay.checkIn : null)
  expect(params.has('area')).toBe(false)
  expect(screen.queryByLabelText('Rental map')).toBeNull()
})

it('resets the map and results together when the brand link clears a shared area', async () => {
  const read = vi.spyOn(api, 'searchListings').mockResolvedValue(response(first))
  const user = openSearch(dates, { ...area, west: 18, east: 18.1 }, false)
  await screen.findByLabelText('Rental map')
  await user.click(screen.getByRole('link', { name: 'Rento' }))
  await waitFor(() => expect(read.mock.calls.at(-1)?.[0].west).toBe(initialViewport.west))
  const { west, south, east, north } = initialViewport
  expect(camera).toHaveBeenLastCalledWith([west, south, east, north])
})

it('keeps the valid viewport when a shared link contains impossible dates', () => {
  expect(discoverySearch({ ...dates, checkIn: '2099-02-29', area })).toEqual({ area })
})

it('keeps the stay when a shared map area is outside the supported bounds', () => {
  expect(discoverySearch({ ...dates, area: { ...area, west: 25 } })).toEqual(dates)
})

it('drops an undated budget and ignores invalid or unrelated search parameters', () => {
  expect(discoverySearch({ minGuests: 4, maxTotalGrosz: 100, cursor: 'old' })).toEqual({ minGuests: 4 })
  expect(discoverySearch({ ...dates, minGuests: 2.5, maxTotalGrosz: Number.MAX_SAFE_INTEGER + 1 })).toEqual(dates)
})

it.each([['0.01', 1], ['1,1', 110], ['599.99', 59999], ['90071992547409.91', Number.MAX_SAFE_INTEGER]] as const)(
  'round-trips an exact budget of %s PLN', (text, total) => {
    expect(parseBudget(text)).toBe(total)
    expect(parseBudget(budgetField(total))).toBe(total)
  })

it('can search by capacity alone, then remove the minimum', async () => {
  const read = vi.spyOn(api, 'searchListings').mockResolvedValue(response(first))
  const user = openSearch({})
  await screen.findByText('Up to 4 guests')
  const guests = screen.getByLabelText('Guests')
  const search = screen.getByRole('button', { name: 'Search rentals' })
  await user.type(guests, '4')
  await user.click(search)
  await waitFor(() => expect(read.mock.calls.at(-1)?.[0]).toEqual({ ...area, minGuests: 4 }))
  expect(document.activeElement).toBe(search)
  await user.clear(guests)
  await user.click(search)
  await waitFor(() => expect(read.mock.calls.at(-1)?.[0]).toEqual(area))
})

it('applies a whole-stay budget only after correcting fractional grosz', async () => {
  const read = vi.spyOn(api, 'searchListings').mockResolvedValue(response(first))
  const user = openSearch()
  const budget = await screen.findByLabelText('Max total (PLN)')
  const search = screen.getByRole('button', { name: 'Search rentals' })
  await user.type(budget, '599.999')
  await user.click(search)
  expect(screen.getByText(/at most two decimal places/)).toBeTruthy()
  expect(read).toHaveBeenCalledTimes(1)
  await user.clear(budget)
  await user.type(budget, '599,99')
  await user.click(search)
  await waitFor(() => expect(read.mock.calls.at(-1)?.[0].maxTotalGrosz).toBe(59999))
})

it('keeps the result link available after its cover photo is withdrawn', async () => {
  const coverPhoto = { id: 'cover', width: 640, height: 480 }
  vi.spyOn(api, 'searchListings').mockResolvedValue(response({
    ...first, listings: [{ ...first.listings[0], coverPhoto }],
  }))
  openSearch()
  const image = await screen.findByRole('presentation')
  expect(image.getAttribute('src')).toBe('/api/listings/one/photos/cover?thumbnail=true')
  fireEvent.error(image)
  expect(await screen.findByText('Photo unavailable')).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Garden flat' })).toBeTruthy()
})

it('retries a failed page with the same cursor and keeps the first result', async () => {
  const read = vi.spyOn(api, 'searchListings')
    .mockResolvedValueOnce(response(first))
    .mockResolvedValueOnce(response(first, 503))
    .mockResolvedValueOnce(response({
      ...first, listings: [{ ...first.listings[0], id: 'two', title: 'River view' }],
      nextCursor: null, truncated: false,
    }))
  const user = openSearch({ ...dates, minGuests: '4', maxTotalGrosz: '60000' })
  await user.click(await screen.findByRole('button', { name: 'Load more' }))
  const retry = await screen.findByRole('button', { name: 'Retry loading more' })
  expect(screen.getByRole('link', { name: 'Garden flat' })).toBeTruthy()
  await user.click(retry)
  await screen.findByRole('link', { name: 'River view' })
  expect(read.mock.calls.map(([params]) => params.cursor)).toEqual([undefined, 'second', 'second'])
  expect(read.mock.calls.at(-1)?.[0]).toMatchObject({ ...dates, minGuests: 4, maxTotalGrosz: 60000 })
  expect(screen.getAllByRole('link', { name: 'Garden flat' })).toHaveLength(1)
})

it('clears dates and budget while retaining guest capacity and the map area', async () => {
  const read = vi.spyOn(api, 'searchListings').mockResolvedValue(response(first))
  const user = openSearch({ ...dates, minGuests: '4', maxTotalGrosz: '60000' })
  const link = await screen.findByRole('link', { name: 'Garden flat' })
  expect(link.getAttribute('href')).toContain('checkIn=' + dates.checkIn)
  expect(JSON.parse(new URL(link.getAttribute('href')!, location.href).searchParams.get('area')!)).toEqual(area)
  await user.click(screen.getByRole('button', { name: 'Clear dates' }))
  await screen.findByRole('link', { name: 'Garden flat' })
  expect(screen.getByLabelText('Max total (PLN)').hasAttribute('disabled')).toBe(true)
  expect(read.mock.calls.map(([params]) => params)).toEqual([
    { ...area, ...dates, minGuests: 4, maxTotalGrosz: 60000 }, { ...area, minGuests: 4 },
  ])
})

it('advances the checkout calendar across a year boundary with the keyboard', async () => {
  vi.spyOn(api, 'searchListings').mockResolvedValue(response(first))
  const user = openSearch({ checkIn: '2099-12-30', checkOut: '2099-12-31' })
  const checkout = await screen.findByRole('button', { name: /Checkout/ })
  checkout.focus()
  await user.keyboard('{Enter}')
  const next = await screen.findByRole('button', { name: 'Next month' })
  next.focus()
  await user.keyboard('{Enter}')
  const january = await screen.findByRole('button', { name: '1 January 2100' })
  january.focus()
  await user.keyboard('{Enter}')
  await user.click(screen.getByRole('button', { name: 'Search rentals' }))
  const link = await screen.findByRole('link', { name: 'Garden flat' })
  expect(link.getAttribute('href')).toContain('checkOut=2100-01-01')
})
