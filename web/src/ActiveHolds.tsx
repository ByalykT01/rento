import { ActiveHoldsError, activeHoldsKey, useActiveHolds } from './activeHoldsQuery'
import { EmptyState, Loading } from './PageState'
import { api, isAuthError, isSuccess } from './api'
import { Alert, Badge, Button, Card, Group, Modal, Stack, Text, Title } from '@mantine/core'
import { useEffect, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { formatExpiry, formatGrosz } from './stayFormatting'
import { invalidateListing, useListing } from './features/listing/listingQuery'
import { invalidateRentalSearch } from './features/discovery/useRentalSearch'
import { bookingStatus, refundStatuses } from './tripStatus'
import { isTripAuthError, retryTripRequest, TripsRequestError } from './tripRequest'
import { BookingLocation } from './BookingLocation'
import { ProviderCheckout } from './ProviderCheckout'
import { propertyDay } from './propertyDay'
import type { components } from './api.generated'
import type { RenterSession } from './session'

type Booking = components['schemas']['Booking']
type DemoPayment = components['schemas']['DemoPayment']
type Hold = components['schemas']['Hold']

function amount(stay: Pick<Booking, 'totalGrosz'>) {
  return formatGrosz(stay.totalGrosz)
}

export function ActiveHolds({ session, selectedHold }: { session: RenterSession; selectedHold?: string }) {
  const { username } = session
  const client = useQueryClient()
  const holds = useActiveHolds(session)
  const bookingsKey = ['bookings', username]
  const bookings = useQuery({
    queryKey: bookingsKey,
    queryFn: async ({ signal }): Promise<Booking[]> => {
      const response = await api.bookings(signal)
      if (!isSuccess(response.status)) throw new TripsRequestError(response.status, 'Could not load your bookings.')
      return response.data
    },
    retry: retryTripRequest,
    refetchOnWindowFocus: 'always',
    refetchInterval: query => !isTripAuthError(query.state.error)
      && query.state.data?.some(row => row.status === 'CAPTURE_PENDING' || row.refund?.status === 'PENDING') ? 1000 : false,
  })
  const allBookings = bookings.isSuccess ? bookings.data : []
  // The two endpoints can return snapshots from either side of payment acceptance.
  const bookedIds = new Set(allBookings.map(booking => booking.id))
  const visibleHolds = holds.isSuccess ? holds.data.filter(hold =>
    !bookedIds.has(hold.quoteId) && (!selectedHold || hold.quoteId === selectedHold)) : []
  const selectedBooking = allBookings.find(booking => booking.id === selectedHold)
  // A disappearing hold may have become a booking while the attempt observer was unmounted.
  useEffect(() => {
    void client.invalidateQueries({ queryKey: ['bookings', username] })
  }, [client, username, holds.data])

  const [refreshing, setRefreshing] = useState(false)
  async function refreshTrips() {
    setRefreshing(true)
    try {
      await Promise.all([
        client.invalidateQueries({ queryKey: activeHoldsKey(username) }),
        client.invalidateQueries({ queryKey: bookingsKey }),
        client.invalidateQueries({ queryKey: ['payment-attempt', username] }),
        client.invalidateQueries({ queryKey: ['booking-location', username] }),
      ])
    } finally {
      setRefreshing(false)
    }
  }

  const checkout = useMutation({
    networkMode: 'always',
    mutationFn: async ({ id, outcome }: { id: string } & DemoPayment) => {
      const response = await api.payBooking(id, { outcome }, session)
      if (response.status === 402) throw new TripsRequestError(response.status, 'Demo payment declined. You can retry while the hold is active.')
      if (response.status === 409) throw new TripsRequestError(response.status, 'The owner withdrew this listing before payment.')
      if (response.status === 503) throw new TripsRequestError(response.status, 'Your booking could not be verified. Check your bookings before trying again.')
      if (response.status === 410 || response.status === 404) throw new TripsRequestError(response.status, 'Your hold is no longer available.')
      if (isAuthError(response.status)) throw new TripsRequestError(response.status, 'Sign in again to continue checkout.')
      if (!isSuccess(response.status)) throw new TripsRequestError(response.status, 'Could not confirm payment. Check your bookings or try again.')
    },
    onSettled: async () => {
      await Promise.all([
        client.invalidateQueries({ queryKey: activeHoldsKey(username) }),
        client.invalidateQueries({ queryKey: bookingsKey }),
      ])
    },
  })

  const [cancellingId, setCancellingId] = useState<string>()
  const cancelling = allBookings.find(booking => booking.id === cancellingId && booking.cancellable)
  const cancellation = useMutation({
    networkMode: 'always',
    mutationFn: async (id: string) => {
      const response = await api.cancelBooking(id, session)
      if (response.status === 409) throw new TripsRequestError(response.status, 'This booking can no longer be cancelled.')
      if (isAuthError(response.status)) throw new TripsRequestError(response.status, 'Sign in again to cancel your booking.')
      if (!isSuccess(response.status)) throw new TripsRequestError(response.status, 'Could not verify cancellation. Refresh trips before trying again.')
      return response.data
    },
    onSuccess: async cancelled => {
      await client.cancelQueries({ queryKey: bookingsKey })
      client.setQueryData<Booking[]>(bookingsKey, rows => rows?.map(row => row.id === cancelled.id ? cancelled : row))
    },
    onSettled: async () => {
      setCancellingId(undefined)
      await Promise.all([
        client.invalidateQueries({ queryKey: bookingsKey }),
        client.invalidateQueries({ queryKey: ['owner-bookings'] }),
        invalidateRentalSearch(client),
        invalidateListing(client),
      ])
    },
  })

  const cancellationFailed = cancellation.isError &&
    !allBookings.some(row => row.id === cancellation.variables && row.status === 'CANCELLED')
  const today = propertyDay()
  const otherBookings = allBookings.filter(booking => booking.id !== selectedBooking?.id)
  const inProgress = otherBookings.filter(booking => booking.status === 'CAPTURE_PENDING')
  const upcoming = otherBookings.filter(booking => booking.status === 'CONFIRMED' && booking.checkOut > today)
  const history = otherBookings.filter(booking => booking.status === 'CANCELLED' || booking.status === 'PAYMENT_FAILED'
    || (booking.status === 'CONFIRMED' && booking.checkOut <= today))
  const bookingGroups = [
    { title: 'Selected booking', rows: selectedBooking ? [selectedBooking] : [] },
    { title: 'Payment in progress', rows: inProgress },
    { title: 'Upcoming and current stays', rows: upcoming },
    { title: 'Past and unsuccessful stays', rows: history },
  ]

  return <>
    <Group justify="space-between" align="center">
      <Text size="sm" c="var(--muted)">Manage reservations, payments and your stays.</Text>
      <Button variant="default" size="sm" loading={refreshing} onClick={() => void refreshTrips()}>Refresh trips</Button>
    </Group>
    {(holds.isPending || bookings.isPending) && <Loading />}
    {!selectedHold && holds.isSuccess && bookings.isSuccess && holds.data.length === 0 && bookings.data.length === 0 &&
      <EmptyState>No trips yet. <Link to="/">Find a rental</Link> to reserve your dates.</EmptyState>}
    {holds.isError && <Alert color="red">
      <Stack gap="xs">
        <Text>Could not load your holds.</Text>
        {holds.error instanceof ActiveHoldsError && isAuthError(holds.error.status)
          ? <a href="/login">Sign in again</a>
          : <Button size="sm" variant="light" onClick={() => void holds.refetch()}>Check again</Button>}
      </Stack>
    </Alert>}
    {selectedHold && <Group justify="space-between">
      <Title order={2}>Selected reservation</Title>
      <Link to="/trips" search={{}}>View all holds</Link>
    </Group>}
    {selectedHold && holds.isSuccess && bookings.isSuccess && visibleHolds.length === 0 && !selectedBooking &&
      <ProviderCheckout key={selectedHold} id={selectedHold} session={session} active={false} />}
    {!!visibleHolds.length && <Stack component="section" gap="md">
      {!selectedHold && <Title order={2}>Your active holds</Title>}
      <Stack component="ul" gap="sm" p={0} m={0} style={{ listStyle: 'none' }}>
        {visibleHolds.map(hold => <Card component="li" key={hold.quoteId} withBorder padding="lg">
          <Stack gap="sm">
            <Group justify="space-between" align="flex-start">
              <HoldListing hold={hold} />
              <Badge tt="none" color="pine" variant="light">Dates held</Badge>
            </Group>
            <Text size="sm">{hold.checkIn} to {hold.checkOut}</Text>
            <Text fw={700} size="lg">{amount(hold)}</Text>
            <Text size="sm" c="var(--muted)">Held until <Text component="time" inherit dateTime={hold.expiresAt}>{formatExpiry(hold.expiresAt)}</Text> (Warsaw time)</Text>
            {hold.checkoutMode === 'DEMO' ? <Stack gap="xs">
              <Text size="sm" c="var(--muted)">Demo checkout · no real charge</Text>
              <Group gap="sm">
                <Button type="button" disabled={checkout.isPending} onClick={() => checkout.mutate({ id: hold.quoteId, outcome: 'APPROVE' })}>Pay with demo funds</Button>
                <Button type="button" variant="default" disabled={checkout.isPending} onClick={() => checkout.mutate({ id: hold.quoteId, outcome: 'DECLINE' })}>Simulate decline</Button>
              </Group>
              {checkout.isPending && checkout.variables?.id === hold.quoteId && <Text role="status" size="sm">Checking demo payment…</Text>}
            </Stack> : <ProviderCheckout id={hold.quoteId} session={session} active />}
          </Stack>
        </Card>)}
      </Stack>
    </Stack>}
    {checkout.isError && !bookedIds.has(checkout.variables.id) &&
      (!selectedHold || selectedHold === checkout.variables.id) && <Alert color="red">{checkout.error instanceof TripsRequestError
        ? checkout.error.message : 'Payment could not be verified. Refresh trips before trying again.'}</Alert>}
    {bookings.isError && <Alert color="red">
      <Stack gap="xs">
        <Text>Could not load your bookings.</Text>
        {isTripAuthError(bookings.error) ? <a href="/login">Sign in again</a>
          : <Button size="sm" variant="light" onClick={() => void bookings.refetch()}>Check again</Button>}
      </Stack>
    </Alert>}
    {cancellationFailed && <Alert color="red">{cancellation.error instanceof TripsRequestError
      ? cancellation.error.message : 'Cancellation could not be verified. Refresh trips before trying again.'}</Alert>}
    {!!allBookings.length && <Stack component="section" gap="lg" aria-live="polite">
      <Title order={2}>Your bookings</Title>
      {bookingGroups.filter(group => group.rows.length > 0).map(group => <Stack key={group.title} gap="sm">
        <Title order={3}>{group.title}</Title>
        <Stack component="ul" gap="sm" p={0} m={0} style={{ listStyle: 'none' }}>
          {group.rows.map(booking => <BookingCard key={booking.id} booking={booking} username={username}
            cancellationPending={cancellation.isPending && cancellation.variables === booking.id}
            onCancel={() => { cancellation.reset(); setCancellingId(booking.id) }} />)}
        </Stack>
      </Stack>)}
    </Stack>}
    <Modal opened={!!cancellingId} onClose={() => {
      if (!cancellation.isPending) setCancellingId(undefined)
    }} title="Cancel booking?" centered closeOnClickOutside={!cancellation.isPending}
      closeOnEscape={!cancellation.isPending} withCloseButton={!cancellation.isPending}>
      <Stack gap="md">
        {cancelling ? <>
          <Text fw={600}>{cancelling.title}</Text>
          <Text size="sm">{cancelling.checkIn} to {cancelling.checkOut}</Text>
          <Text>Booking total <Text component="span" inherit fw={700}>{amount(cancelling)}</Text></Text>
          <Text size="sm">Cancellation releases your dates and removes access to the private address.</Text>
          <Text size="sm">{cancelling.checkoutMode === 'PROVIDER'
            ? `A full refund of ${amount(cancelling)} will be requested. The payment provider must confirm it.`
            : 'This is a demo booking. No real money was charged.'}</Text>
        </> : <Text>Cancellation is unavailable. Close this dialog and refresh your trips.</Text>}
        <Group justify="flex-end">
          <Button variant="default" disabled={cancellation.isPending} onClick={() => setCancellingId(undefined)}>{cancelling ? 'Keep booking' : 'Close'}</Button>
          <Button color="red" loading={cancellation.isPending} disabled={!cancelling?.cancellable}
            onClick={() => cancelling && cancellation.mutate(cancelling.id)}>Confirm cancellation</Button>
        </Group>
      </Stack>
    </Modal>
  </>
}

function HoldListing({ hold }: { hold: Hold }) {
  const listing = useListing(hold.unitId)
  return <Text fw={600} component="span"><Link to="/listings/$id" params={{ id: hold.unitId }} search={{ checkIn: hold.checkIn, checkOut: hold.checkOut }}>
    {listing.data?.title ?? `Rental ${hold.unitId}`}
  </Link></Text>
}

function BookingCard({ booking, username, cancellationPending, onCancel }: {
  booking: Booking; username: string; cancellationPending: boolean; onCancel: () => void
}) {
  const status = bookingStatus(booking)
  const refund = booking.refund
  return <Card component="li" withBorder padding="lg">
    <Stack gap="sm">
      <Title order={4}>{booking.title}</Title>
      <Text size="sm">{booking.checkIn} to {booking.checkOut} · {amount(booking)}</Text>
      <Badge tt="none" color={status.color} c="var(--ink)" variant="light" size="lg" w="fit-content">{status.label}</Badge>
      {status.detail && <Text size="sm">{status.detail}</Text>}
      {refund && <Stack gap="xs" p="sm" bg="var(--mantine-color-gray-0)">
        <Group justify="space-between" gap="xs">
          <Text fw={600}>Refund {amount(refund)}</Text>
          <Badge tt="none" color={refundStatuses[refund.status].color} c="var(--ink)" variant="light">{refundStatuses[refund.status].label}</Badge>
        </Group>
        <Text size="sm">{refundStatuses[refund.status].detail}</Text>
      </Stack>}
      {booking.status === 'CONFIRMED' && booking.checkOut > propertyDay() && !cancellationPending &&
        <BookingLocation id={booking.id} username={username} />}
      {booking.cancellable && <Group>
        <Button type="button" variant="subtle" color="red" disabled={cancellationPending}
          aria-label={`Cancel booking for ${booking.title} from ${booking.checkIn} to ${booking.checkOut}`}
          onClick={onCancel}>Cancel booking</Button>
      </Group>}
    </Stack>
  </Card>
}
