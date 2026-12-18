import { api, isSuccess } from './api'
import { Alert, Button } from '@mantine/core'
import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'

import type { components } from './api.generated'
import type { RenterSession } from './renterSession'

type Booking = components['schemas']['Booking']
type DemoPayment = components['schemas']['DemoPayment']

const bookingLabels = {
  CAPTURE_PENDING: 'Processing demo payment…',
  CONFIRMED: 'Confirmed',
  CANCELLED: 'Cancelled',
  PAYMENT_FAILED: 'Payment failed',
}

function amount(stay: Pick<Booking, 'currency' | 'totalGrosz'>) {
  return new Intl.NumberFormat('en', { style: 'currency', currency: stay.currency }).format(stay.totalGrosz / 100)
}

type Hold = components['schemas']['Hold']

export function ActiveHolds({ session }: { session: RenterSession }) {
  const { username } = session
  const client = useQueryClient()
  const holds = useQuery({
    queryKey: ['active-holds', username],
    queryFn: async ({ signal }): Promise<Hold[]> => {
      const response = await api.holds(signal)
      if (!isSuccess(response.status)) throw new Error('Could not load your holds.')
      return response.data
    },
    refetchInterval: query => {
      const first = query.state.data?.[0]
      return first ? Math.max(1000, Date.parse(first.expiresAt) - Date.now()) : false
    },
  })
  const bookings = useQuery({
    queryKey: ['bookings', username],
    queryFn: async ({ signal }): Promise<Booking[]> => {
      const response = await api.bookings(signal)
      if (!isSuccess(response.status)) throw new Error('Could not load your bookings.')
      return response.data
    },
    refetchInterval: query => query.state.data?.some(row => row.status === 'CAPTURE_PENDING') ? 1000 : false,
  })
  const checkout = useMutation({
    mutationFn: async ({ id, outcome }: { id: string } & DemoPayment) => {
      const response = await api.payBooking(id, { outcome }, session)
      if (response.status === 402) throw new Error('Demo payment declined. You can retry while the hold is active.')
      if (response.status === 409) throw new Error('The owner withdrew this listing before payment.')
      if (response.status === 503) throw new Error('Your booking could not be verified. Check your bookings before trying again.')
      if (response.status === 410 || response.status === 404) throw new Error('Your hold is no longer available.')
      if (!isSuccess(response.status)) throw new Error('Could not confirm payment. Check your bookings or try again.')
    },
    onSettled: async () => {
      await Promise.all([
        client.invalidateQueries({ queryKey: ['active-holds', username] }),
        client.invalidateQueries({ queryKey: ['bookings', username] }),
      ])
    },
  })
  const cancellation = useMutation({
    mutationFn: async (id: string) => {
      const response = await api.cancelBooking(id, session)
      if (response.status === 409) throw new Error('This booking can no longer be cancelled.')
      if (response.status === 401 || response.status === 403) throw new Error('Sign in again to cancel your booking.')
      if (!isSuccess(response.status)) throw new Error('Could not cancel your booking. Check your bookings or try again.')
    },
    onSettled: async () => {
      await Promise.all([
        client.invalidateQueries({ queryKey: ['bookings', username] }),
        client.invalidateQueries({ queryKey: ['owner-bookings'] }),
        client.invalidateQueries({ queryKey: ['listings'] }),
        client.invalidateQueries({ queryKey: ['listing'] }),
      ])
    },
  })

  function cancelBooking(booking: Booking) {
    if (window.confirm(`Cancel your booking for ${booking.title} from ${booking.checkIn} to ${booking.checkOut}?`)) {
      cancellation.mutate(booking.id)
    }
  }

  return <>
    {holds.isError && <Alert color="red">Could not load your holds.</Alert>}
    {!!holds.data?.length && <section><h2>Your active holds</h2><ul>{holds.data.map(hold => (
      <li key={hold.quoteId}>
        <Link to="/listings/$id" params={{ id: hold.unitId }} search={{ checkIn: hold.checkIn, checkOut: hold.checkOut }}>
          {hold.checkIn} to {hold.checkOut}
        </Link>
        {' · '}{amount(hold)}{' · Held until '}{new Date(hold.expiresAt).toLocaleTimeString()}{' '}
        <Button type="button" disabled={checkout.isPending} onClick={() => checkout.mutate({ id: hold.quoteId, outcome: 'APPROVE' })}>Pay with demo funds</Button>{' '}
        <Button type="button" disabled={checkout.isPending} onClick={() => checkout.mutate({ id: hold.quoteId, outcome: 'DECLINE' })}>Simulate decline</Button>
      </li>
    ))}</ul></section>}
    {checkout.isError && <Alert color="red">{checkout.error.message}</Alert>}
    {bookings.isError && <Alert color="red">Could not load your bookings.</Alert>}
    {cancellation.isError && <Alert color="red">{cancellation.error.message}</Alert>}
    {!!bookings.data?.length && <section aria-live="polite"><h2>Your bookings</h2><ul>{bookings.data.map(booking => (
      <li key={booking.id}>
        {booking.title} · {booking.checkIn} to {booking.checkOut} · {amount(booking)} · {bookingLabels[booking.status]}
        {booking.status === 'CONFIRMED' && <BookingLocation key={booking.id} id={booking.id} username={username} />}
        {booking.cancellable && <>{' '}<Button type="button" variant="subtle" color="red" disabled={cancellation.isPending}
          aria-label={`Cancel booking for ${booking.title} from ${booking.checkIn} to ${booking.checkOut}`}
          onClick={() => cancelBooking(booking)}>Cancel booking</Button></>}
      </li>
    ))}</ul></section>}
  </>
}


function BookingLocation({ id, username }: { id: string; username: string }) {
  const [visible, setVisible] = useState(false)
  const location = useQuery({
    queryKey: ['booking-location', username, id],
    enabled: visible,
    gcTime: 0,
    retry: false,
    queryFn: async ({ signal }) => {
      const response = await api.bookingLocation(id, signal)
      if (response.status === 404) return null
      if (!isSuccess(response.status)) throw new Error('Could not load the booking location.')
      return response.data
    },
  })
  return <>
    {' '}<Button type="button" variant="subtle" aria-expanded={visible} onClick={() => setVisible(!visible)}>
      {visible ? 'Hide address' : 'Show address'}
    </Button>
    {visible && <div aria-live="polite">
      {location.isFetching ? <p>Loading address…</p>
        : location.isError ? <Alert color="red">{location.error.message}</Alert>
          : location.data ? <p>{location.data.address} · {location.data.latitude}, {location.data.longitude}</p>
            : <p>No private address is available for this stay.</p>}
    </div>}
  </>
}
