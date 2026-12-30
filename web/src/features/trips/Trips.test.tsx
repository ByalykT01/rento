// @vitest-environment jsdom
import { cleanup, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryHistory, createRouter, RouterProvider } from '@tanstack/react-router'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api } from '../../api'
import type { components } from '../../api.generated'
import { router } from '../../router'
import { sessionClient } from '../../session'
import { renderWithProviders } from '../../test/render'
import { response } from '../../test/response'
import { rememberCheckout } from './checkoutReturn'
import * as tripRequest from './tripRequest'

const renter = { username: 'Ola', csrfHeader: 'X-CSRF', csrfToken: 'test-token' }
const id = '11111111-2222-4333-8444-555555555555'
const stay = { currency: 'PLN' as const, checkIn: '2099-06-01', checkOut: '2099-06-03', totalGrosz: 50000 }
const hold: components['schemas']['Hold'] = {
  ...stay, quoteId: id, unitId: 'flat', expiresAt: '2099-05-01T10:00:00Z', checkoutMode: 'DEMO',
}
const booking: components['schemas']['Booking'] = {
  ...stay, id, title: 'Garden flat', status: 'CONFIRMED', cancellable: true, checkoutMode: 'DEMO',
}

beforeEach(() => {
  sessionClient.setQueryData(['session'], { renter, owner: null })
  vi.spyOn(api, 'holds').mockResolvedValue(response([]))
  vi.spyOn(api, 'bookings').mockResolvedValue(response([]))
  vi.spyOn(api, 'listing').mockResolvedValue(response({
    id: 'flat', title: booking.title, description: null, maxGuests: null, ownerContactAvailable: false, photos: [],
  }))
})

afterEach(() => {
  cleanup()
  sessionClient.clear()
  sessionStorage.clear()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function openTrips() {
  const history = createMemoryHistory({ initialEntries: ['/trips'] })
  const testRouter = createRouter({ routeTree: router.routeTree, history })
  renderWithProviders(<RouterProvider router={testRouter} />)
  return userEvent.setup()
}

it('recovers the booking after a lost payment response without paying twice', async () => {
  vi.mocked(api.holds).mockResolvedValue(response([hold]))
  const pay = vi.spyOn(api, 'payBooking').mockImplementation(async () => {
    vi.mocked(api.bookings).mockResolvedValue(response([booking]))
    throw new Error('Connection interrupted')
  })
  const user = openTrips()
  await user.click(await screen.findByRole('button', { name: 'Pay with demo funds' }))
  await screen.findByText('Confirmed')
  expect(pay).toHaveBeenCalledOnce()
  expect(screen.queryByRole('button', { name: 'Pay with demo funds' })).toBeNull()
  expect(screen.queryByText(/Payment could not be verified/)).toBeNull()
})

it('keeps bookings private when a denied read is followed by a network failure', async () => {
  vi.spyOn(tripRequest, 'retryTripRequest').mockReturnValue(false)
  const bookings = vi.mocked(api.bookings).mockResolvedValue(response([booking]))
  const user = openTrips()
  await screen.findByText('Confirmed')
  const refresh = screen.getByRole('button', { name: 'Refresh trips' })

  bookings.mockResolvedValue(response([], 403))
  await user.click(refresh)
  await screen.findByRole('link', { name: 'Sign in again' })
  bookings.mockRejectedValue(new Error('Offline'))
  await user.click(refresh)
  await screen.findByRole('button', { name: 'Check again' })
  expect(screen.queryByText(booking.title)).toBeNull()
})

it('waits for new bookings on returning to a previously payable hold', async () => {
  vi.mocked(api.holds).mockResolvedValue(response([hold]))
  const user = openTrips()
  await screen.findByText('Pay with demo funds')
  await user.click(screen.getByRole('link', { name: booking.title }))
  await screen.findByText('Your reservation')

  let confirm!: () => void
  const pending = new Promise<void>(resolve => { confirm = resolve })
  vi.mocked(api.bookings).mockImplementation(async () => {
    await pending
    return response([booking])
  })
  await user.click(screen.getByRole('link', { name: 'Trips' }))
  await screen.findByText('Refresh trips')
  expect(screen.queryByText('Pay with demo funds')).toBeNull()
  confirm()
  await screen.findByText('Confirmed')
})

it('suspends checkout while a failed bookings refresh is retrying', async () => {
  vi.mocked(api.holds).mockResolvedValue(response([hold]))
  const user = openTrips()
  await screen.findByText('Pay with demo funds')
  vi.mocked(api.bookings).mockResolvedValue(response([], 503))
  await user.click(screen.getByText('Refresh trips'))
  await waitFor(() => expect(screen.queryByText('Pay with demo funds')).toBeNull())
})

it('keeps stale holds out of checkout until bookings can be verified again', async () => {
  const otherHold = { ...hold, quoteId: 'other', checkoutMode: 'PROVIDER' as const }
  vi.mocked(api.holds).mockResolvedValue(response([hold, otherHold]))
  const bookings = vi.mocked(api.bookings).mockResolvedValue(response([booking]))
  vi.spyOn(api, 'paymentAttempt').mockResolvedValue(response({
    bookingId: otherHold.quoteId, status: 'AWAITING_AUTHORIZATION', currency: 'PLN',
    totalGrosz: stay.totalGrosz, checkoutUrl: 'https://example.com/checkout',
  }))
  const user = openTrips()
  await screen.findByText('Confirmed')
  await screen.findByRole('link', { name: 'Continue to payment' })
  bookings.mockResolvedValue(response([], 403))
  await user.click(screen.getByText('Refresh trips'))
  await screen.findByText(/Could not load your bookings/)
  expect(screen.queryByText('Pay with demo funds')).toBeNull()
  expect(screen.queryByText('Continue to payment')).toBeNull()

  bookings.mockResolvedValue(response([booking]))
  await user.click(screen.getByText('Refresh trips'))
  await screen.findByRole('link', { name: 'Continue to payment' })
  expect(screen.queryByText('Pay with demo funds')).toBeNull()
})

it('checks the provider result after returning to an expired hold', async () => {
  rememberCheckout(renter.username, id)
  const attempt = vi.spyOn(api, 'paymentAttempt').mockResolvedValue(response({
    bookingId: id, status: 'EXPIRED', currency: 'PLN', totalGrosz: stay.totalGrosz,
  }))
  openTrips()
  await screen.findByText('Payment expired')
  expect(attempt).toHaveBeenCalledWith(id, expect.any(AbortSignal))
  expect(screen.queryByRole('button', { name: 'Start checkout' })).toBeNull()
})

it('ignores a payment return saved by another account', async () => {
  rememberCheckout('Jan', id)
  const attempt = vi.spyOn(api, 'paymentAttempt')
  openTrips()
  await screen.findByText(/No trips yet/)
  expect(attempt).not.toHaveBeenCalled()
})

it('keeps the past booking summary visible without revealing its private address', async () => {
  vi.mocked(api.bookings).mockResolvedValue(response([{ ...booking,
    checkIn: '2020-06-01', checkOut: '2020-06-03', cancellable: false,
  }]))
  const address = vi.spyOn(api, 'bookingLocation')
  openTrips()
  await screen.findByText('Past and unsuccessful stays')
  expect(screen.getByText('Confirmed')).toBeTruthy()
  expect(screen.getByText(/2020-06-03/).textContent).toContain('500')
  expect(screen.queryByRole('button', { name: 'Show address' })).toBeNull()
  expect(address).not.toHaveBeenCalled()
})
