import { ActiveHoldsError, activeHoldsKey, useActiveHolds } from './activeHoldsQuery'
import { EmptyState, Loading } from './PageState'
import { api, isAuthError, isSuccess } from './api'
import { Alert, Button, Card, Group, Stack, Text, Title } from '@mantine/core'
import { useEffect, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { formatExpiry, formatGrosz } from './stayFormatting'
import { useListing } from './listingQuery'

import type { components } from './api.generated'
import type { RenterSession } from './session'

type Booking = components['schemas']['Booking']
type DemoPayment = components['schemas']['DemoPayment']

const bookingLabels = {
  CAPTURE_PENDING: 'Payment pending…',
  CONFIRMED: 'Confirmed',
  CANCELLED: 'Cancelled',
  PAYMENT_FAILED: 'Payment failed',
}

function amount(stay: Pick<Booking, 'totalGrosz'>) {
  return formatGrosz(stay.totalGrosz)
}

type Hold = components['schemas']['Hold']

export function ActiveHolds({ session, selectedHold }: { session: RenterSession; selectedHold?: string }) {
  const { username } = session
  const client = useQueryClient()
  const holds = useActiveHolds(session)
  const visibleHolds = holds.isSuccess ? holds.data.filter(hold => !selectedHold || hold.quoteId === selectedHold) : []
  const bookings = useQuery({
    queryKey: ['bookings', username],
    queryFn: async ({ signal }): Promise<Booking[]> => {
      const response = await api.bookings(signal)
      if (!isSuccess(response.status)) throw new Error('Could not load your bookings.')
      return response.data
    },
    refetchInterval: query => query.state.data?.some(row => row.status === 'CAPTURE_PENDING' || row.refund?.status === 'PENDING') ? 1000 : false,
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
        client.invalidateQueries({ queryKey: activeHoldsKey(username) }),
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
    if (window.confirm(`Cancel your booking for ${booking.title} from ${booking.checkIn} to ${booking.checkOut}?${booking.checkoutMode === 'PROVIDER' ? ` A full refund of ${amount(booking)} will be requested.` : ''}`)) {
      cancellation.mutate(booking.id)
    }
  }

  return <>
    {(holds.isPending || bookings.isPending) && <Loading />}
    {holds.data?.length === 0 && bookings.data?.length === 0 &&
      <EmptyState>No trips yet. <Link to="/">Find a rental</Link> to reserve your dates.</EmptyState>}
    {holds.isError && <Alert color="red">
      <Stack gap="xs">
        <Text>Could not load your holds.</Text>
        {holds.error instanceof ActiveHoldsError && isAuthError(holds.error.status)
          ? <a href="/login">Sign in again</a>
          : <Button variant="light" onClick={() => void holds.refetch()}>Check again</Button>}
      </Stack>
    </Alert>}
    {selectedHold && <Group justify="space-between">
      <Title order={2}>Selected reservation</Title>
      <Link to="/trips" search={{}}>View all holds</Link>
    </Group>}
    {selectedHold && holds.isSuccess && visibleHolds.length === 0 &&
      <Alert color="yellow">This reservation is no longer active. Check your bookings below or view all holds.</Alert>}
    {!!visibleHolds.length && <Stack component="section" gap="md">{!selectedHold && <Title order={2}>Your active holds</Title>}<Stack component="ul" gap="sm" p={0} m={0} style={{ listStyle: 'none' }}>{visibleHolds.map(hold => (
      <Card component="li" key={hold.quoteId} withBorder padding="md">
        <HoldListing hold={hold} />
        <Text size="sm">{hold.checkIn} to {hold.checkOut}</Text>
        <Text fw={600}>{amount(hold)}</Text>
        <Text size="sm" c="var(--muted)">Held until <Text component="time" inherit dateTime={hold.expiresAt}>{formatExpiry(hold.expiresAt)}</Text> (Warsaw time)</Text>
        {hold.checkoutMode === 'DEMO' ? <Group gap="sm" mt="sm">
          <Button type="button" disabled={checkout.isPending} onClick={() => checkout.mutate({ id: hold.quoteId, outcome: 'APPROVE' })}>Pay with demo funds</Button>
          <Button type="button" variant="default" disabled={checkout.isPending} onClick={() => checkout.mutate({ id: hold.quoteId, outcome: 'DECLINE' })}>Simulate decline</Button>
        </Group> : <Stack gap="sm" mt="sm"><ProviderCheckout hold={hold} session={session} /></Stack>}
      </Card>
    ))}</Stack></Stack>}
    {checkout.isError && <Alert color="red">{checkout.error.message}</Alert>}
    {bookings.isError && <Alert color="red">Could not load your bookings.</Alert>}
    {cancellation.isError && <Alert color="red">{cancellation.error.message}</Alert>}
    {!!bookings.data?.length && <Stack component="section" gap="md" aria-live="polite"><Title order={2}>Your bookings</Title><Stack component="ul" gap="sm" p={0} m={0} style={{ listStyle: 'none' }}>{bookings.data.map(booking => (
      <Card component="li" key={booking.id} withBorder padding="md">
        <Title order={3}>{booking.title}</Title>
        <Text size="sm">{booking.checkIn} to {booking.checkOut} · {amount(booking)}</Text>
        <Text fw={600}>{booking.checkoutMode === 'DEMO' && booking.status === 'CAPTURE_PENDING'
          ? 'Processing demo payment…' : booking.refund?.purpose === 'FAILED_BOOKING' ? 'Booking could not be fulfilled' : bookingLabels[booking.status]}</Text>
        {booking.refund && <Text size="sm">Refund {amount(booking.refund)} · {({ PENDING: 'Pending', REFUNDED: 'Refunded', REVIEW: 'Under review' })[booking.refund.status]}</Text>}
        {booking.status === 'CONFIRMED' && <BookingLocation key={booking.id} id={booking.id} username={username} />}
        {booking.cancellable && <>{' '}<Button type="button" variant="subtle" color="red" disabled={cancellation.isPending}
          aria-label={`Cancel booking for ${booking.title} from ${booking.checkIn} to ${booking.checkOut}`}
          onClick={() => cancelBooking(booking)}>Cancel booking</Button></>}
      </Card>
    ))}</Stack></Stack>}
  </>
}


function HoldListing({ hold }: { hold: Hold }) {
  const listing = useListing(hold.unitId)
  return <Link to="/listings/$id" params={{ id: hold.unitId }} search={{ checkIn: hold.checkIn, checkOut: hold.checkOut }}>
    {listing.data?.title ?? `Rental ${hold.unitId}`}
  </Link>
}

const attemptLabels: Record<components['schemas']['PaymentAttempt']['status'], string> = {
  CREATING: 'Starting checkout…',
  AWAITING_AUTHORIZATION: 'Awaiting payment authorization…',
  CAPTURE_PENDING: 'Payment pending…',
  CAPTURED: 'Payment complete',
  FAILED: 'Payment failed. Request a fresh quote.',
  EXPIRED: 'Payment expired. Request a fresh quote.',
}

function ProviderCheckout({ hold, session }: { hold: Hold, session: RenterSession }) {
  const client = useQueryClient()
  const key = ['payment-attempt', session.username, hold.quoteId]
  const attempt = useQuery({
    queryKey: key,
    gcTime: 0,
    queryFn: async ({ signal }) => {
      const response = await api.paymentAttempt(hold.quoteId, signal)
      if (response.status === 404) return null
      if (!isSuccess(response.status)) throw new Error('Could not check your payment.')
      return response.data
    },
    refetchInterval: query => {
      const status = query.state.data?.status
      return !status || status === 'CREATING' || status === 'AWAITING_AUTHORIZATION' || status === 'CAPTURE_PENDING'
        ? 1000 : false
    },
  })
  const start = useMutation({
    mutationFn: async () => {
      const response = await api.startPaymentAttempt(hold.quoteId, session)
      if (response.status === 410) throw new Error('Your hold expired. Request a fresh quote.')
      if (response.status === 409) throw new Error('Checkout is no longer available for this hold.')
      if (!isSuccess(response.status)) throw new Error('Could not start checkout. Check payment status before retrying.')
      return response.data
    },
    onSuccess: data => client.setQueryData(key, data),
    onSettled: () => client.invalidateQueries({ queryKey: key }),
  })
  const paymentStatus = attempt.data?.status
  useEffect(() => {
    if (paymentStatus === 'CAPTURE_PENDING' || paymentStatus === 'CAPTURED'
        || paymentStatus === 'FAILED' || paymentStatus === 'EXPIRED') {
      void client.invalidateQueries({ queryKey: activeHoldsKey(session.username) })
      void client.invalidateQueries({ queryKey: ['bookings', session.username] })
    }
  }, [client, paymentStatus, session.username])

  return <>
    {attempt.isPending && <span role="status">Checking checkout…</span>}
    {attempt.isError && <Alert color="red">Could not check payment status. <Button onClick={() => void attempt.refetch()}>Retry</Button></Alert>}
    {!attempt.isError && attempt.data === null &&
      <Button type="button" disabled={start.isPending} onClick={() => start.mutate()}>Start checkout</Button>}
    {!attempt.isError && paymentStatus && <span role="status">{attemptLabels[paymentStatus]}</span>}
    {!attempt.isError && paymentStatus === 'AWAITING_AUTHORIZATION' && attempt.data?.checkoutUrl &&
      <Button component="a" href={attempt.data.checkoutUrl}>Continue to payment</Button>}
    {start.isError && !paymentStatus && <Alert color="red">{start.error.message}</Alert>}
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
      {location.isFetching ? <Text>Loading address…</Text>
        : location.isError ? <Alert color="red">{location.error.message}</Alert>
          : location.data ? <Text>{location.data.address} · {location.data.latitude}, {location.data.longitude}</Text>
            : <Text>No private address is available for this stay.</Text>}
    </div>}
  </>
}
