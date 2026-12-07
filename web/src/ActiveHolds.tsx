import { Alert, Button } from '@mantine/core'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'

import type { RenterSession } from './renterSession'

type Booking = {
  id: string; title: string; checkIn: string; checkOut: string; currency: string; totalGrosz: number;
  status: 'CAPTURE_PENDING' | 'CONFIRMED' | 'CANCELLED'; cancellable: boolean;
}

const bookingLabels = {
  CAPTURE_PENDING: 'Processing demo payment…',
  CONFIRMED: 'Confirmed',
  CANCELLED: 'Cancelled',
}

function amount(stay: Pick<Hold, 'currency' | 'totalGrosz'>) {
  return new Intl.NumberFormat('en', { style: 'currency', currency: stay.currency }).format(stay.totalGrosz / 100)
}

export type Hold = { quoteId: string; unitId: string; checkIn: string; checkOut: string; expiresAt: string; currency: string; totalGrosz: number }

export function ActiveHolds({ session }: { session: RenterSession }) {
  const { username } = session
  const client = useQueryClient()
  const holds = useQuery({
    queryKey: ['active-holds', username],
    queryFn: async ({ signal }): Promise<Hold[]> => {
      const response = await fetch('/api/renter/holds', { signal })
      if (!response.ok) throw new Error('Could not load your holds.')
      return response.json()
    },
    refetchInterval: query => {
      const first = query.state.data?.[0]
      return first ? Math.max(1000, Date.parse(first.expiresAt) - Date.now()) : false
    },
  })
  const bookings = useQuery({
    queryKey: ['bookings', username],
    queryFn: async ({ signal }): Promise<Booking[]> => {
      const response = await fetch('/api/renter/bookings', { signal })
      if (!response.ok) throw new Error('Could not load your bookings.')
      return response.json()
    },
    refetchInterval: query => query.state.data?.some(row => row.status === 'CAPTURE_PENDING') ? 1000 : false,
  })
  const checkout = useMutation({
    mutationFn: async ({ id, outcome }: { id: string; outcome: 'APPROVE' | 'DECLINE' }) => {
      const response = await fetch(`/api/renter/bookings/${id}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json', [session.csrfHeader]: session.csrfToken },
        body: JSON.stringify({ outcome }),
      })
      if (response.status === 402) throw new Error('Demo payment declined. You can retry while the hold is active.')
      if (response.status === 410 || response.status === 404) throw new Error('Your hold is no longer available.')
      if (!response.ok) throw new Error('Could not confirm payment. Check your bookings or try again.')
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
      const response = await fetch(`/api/renter/bookings/${id}/cancellation`, {
        method: 'PUT',
        headers: { [session.csrfHeader]: session.csrfToken },
      })
      if (response.status === 409) throw new Error('This booking can no longer be cancelled.')
      if (response.status === 401 || response.status === 403) throw new Error('Sign in again to cancel your booking.')
      if (!response.ok) throw new Error('Could not cancel your booking. Check your bookings or try again.')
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
        {booking.cancellable && <>{' '}<Button type="button" variant="subtle" color="red" disabled={cancellation.isPending}
          aria-label={`Cancel booking for ${booking.title} from ${booking.checkIn} to ${booking.checkOut}`}
          onClick={() => cancelBooking(booking)}>Cancel booking</Button></>}
      </li>
    ))}</ul></section>}
  </>
}
