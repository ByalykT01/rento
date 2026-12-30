// @vitest-environment jsdom
import { cleanup, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryHistory, createRouter, RouterProvider } from '@tanstack/react-router'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api } from '../../api'
import { router } from '../../router'
import { sessionClient } from '../../session'
import { renderWithProviders } from '../../test/render'
import { response } from '../../test/response'
import { rememberReservation, takeReservation } from './reservationReturn'

const dates = { checkIn: '2099-12-31', checkOut: '2100-01-01' }
const area = { west: 20.95, south: 52.17, east: 21.1, north: 52.29, zoom: 12 }
const price = { currency: 'PLN' as const, nights: 1, nightlyRateGrosz: 25000, totalGrosz: 25000,
  breakdown: [{ nights: 1, nightlyRateGrosz: 25000 }] }
const renter = { username: 'Ola', csrfHeader: 'X-CSRF', csrfToken: 'test-token' }
const quote = { ...dates, listingId: 'flat', id: 'quote', price, expiresAt: '2099-12-25T10:00:00Z' }

beforeEach(() => {
  sessionClient.setQueryData(['session'], { renter, owner: null })
  vi.spyOn(api, 'holds').mockResolvedValue(response([]))
  vi.spyOn(api, 'listing').mockResolvedValue(response({
    id: 'flat', title: 'Garden flat', description: null, maxGuests: null, ownerContactAvailable: false, photos: [],
  }))
  vi.spyOn(api, 'estimateStay').mockResolvedValue(response(price))
  vi.spyOn(api, 'issueQuote').mockResolvedValue(response(quote))
})

afterEach(() => {
  cleanup()
  sessionClient.clear()
  sessionStorage.clear()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function openListing(stay: Record<string, string> = dates) {
  const search = new URLSearchParams({ ...stay, area: JSON.stringify(area) })
  const history = createMemoryHistory({ initialEntries: ['/listings/flat?' + search] })
  const testRouter = createRouter({ routeTree: router.routeTree, history })
  renderWithProviders(<RouterProvider router={testRouter} />)
  return userEvent.setup()
}

it('explains each rate in the quote across the new year without displaying an average', async () => {
  const stay = { ...dates, checkOut: '2100-01-02' }
  const mixed = { ...price, nights: 2, nightlyRateGrosz: null, totalGrosz: 60000,
    breakdown: [...price.breakdown, { nights: 1, nightlyRateGrosz: 35000 }] }
  vi.mocked(api.estimateStay).mockResolvedValue(response(mixed))
  vi.mocked(api.issueQuote).mockResolvedValue(response({ ...quote, ...stay, price: mixed }))
  const user = openListing(stay)
  await user.click(await screen.findByRole('button', { name: 'Get a price quote' }))
  await screen.findByText('Quoted total')
  expect(screen.getByText(/31 Dec 2099.*250.00/)).toBeTruthy()
  expect(screen.getByText(/1 Jan 2100.*350.00/)).toBeTruthy()
  expect(screen.getByText(/600.00/)).toBeTruthy()
})

it('uses the displayed rental for estimates and quotes even with a conflicting query ID', async () => {
  const user = openListing({ ...dates, id: 'wrong' })
  await screen.findByText('Garden flat')
  await user.click(await screen.findByRole('button', { name: 'Get a price quote' }))
  await screen.findByText('Quoted total')
  expect(api.estimateStay).toHaveBeenCalledWith('flat', dates, expect.any(AbortSignal))
  expect(api.issueQuote).toHaveBeenCalledWith('flat', dates)
})

it('keeps a way back to the original filtered search while retrying rental details', async () => {
  vi.mocked(api.listing).mockRejectedValue(new Error('Offline'))
  const filters = { ...dates, minGuests: '4', maxTotalGrosz: '60000' }
  openListing({ ...filters, id: 'wrong', fromDiscovery: 'true' })
  await screen.findByText('Loading rental…')
  const back = screen.getByRole('link', { name: 'Back to search results' })
  const params = new URL(back.getAttribute('href')!, location.href).searchParams
  expect(JSON.parse(params.get('area')!)).toEqual(area)
  params.delete('area')
  expect(Object.fromEntries(params)).toEqual(filters)
})

it('rejects a same-day checkout before requesting an estimate', async () => {
  openListing({ ...dates, checkOut: dates.checkIn })
  await screen.findByText(/Choose check-in today or later/)
  expect(api.estimateStay).not.toHaveBeenCalled()
})

it('retries an unconfirmed hold with the same quote across a year boundary', async () => {
  const accept = vi.spyOn(api, 'acceptQuote').mockRejectedValueOnce(new Error('Lost response'))
    .mockResolvedValueOnce(response({
      ...dates, quoteId: quote.id, unitId: 'flat', expiresAt: quote.expiresAt,
      currency: 'PLN', totalGrosz: price.totalGrosz, checkoutMode: 'DEMO',
    }))
  const user = openListing()
  await user.click(await screen.findByRole('button', { name: 'Get a price quote' }))
  await user.click(await screen.findByRole('button', { name: /Hold dates/ }))
  await screen.findByText(/Could not confirm the hold/)
  await user.click(screen.getByRole('button', { name: /Hold dates/ }))
  expect(accept.mock.calls).toEqual([[quote.id, renter], [quote.id, renter]])
  expect(api.issueQuote).toHaveBeenCalledOnce()
})

it('consumes a sign-in return once and preserves the original search area and filters', () => {
  const filters = { area, minGuests: 4, maxTotalGrosz: 60000 }
  rememberReservation('flat', dates, filters)
  expect(takeReservation()).toMatchObject({ listingId: 'flat', search: { ...dates, ...filters } })
  expect(takeReservation()).toBeUndefined()
})

it.each([-16, 1])('discards a sign-in return created %i minutes from now', minutes => {
  const now = Date.now()
  vi.spyOn(Date, 'now').mockReturnValueOnce(now + minutes * 60_000).mockReturnValue(now)
  rememberReservation('flat', dates, { area })
  expect(takeReservation()).toBeUndefined()
})

it('discards an invalid saved viewport independently of valid dates', () => {
  rememberReservation('flat', dates, { area: { ...area, west: 25 } })
  expect(takeReservation()).toEqual({ listingId: 'flat', search: dates })
})

it('preserves the mobile discovery origin through sign-in without a map area', () => {
  rememberReservation('flat', dates, { fromDiscovery: true })
  expect(takeReservation()).toMatchObject({ listingId: 'flat', search: { ...dates, fromDiscovery: true } })
})
