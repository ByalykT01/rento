import { ActiveHoldsError } from './activeHoldsQuery'
import { useTrips } from './useTrips'
import { isAuthError } from '../../api'
import { EmptyState, Loading } from '../../PageState'
import { Alert, Badge, Button, Card, Group, Modal, Stack, Text, Title } from '@mantine/core'
import { Link } from '@tanstack/react-router'
import { formatExpiry, formatGrosz } from '../../stayFormatting'
import { useListing } from '../listing/listingQuery'
import { bookingStatus, refundStatuses } from './tripStatus'
import { isTripAuthError, TripsRequestError } from './tripRequest'
import { BookingLocation } from './BookingLocation'
import { ProviderCheckout } from './ProviderCheckout'
import { propertyDay } from '../../propertyDay'
import type { components } from '../../api.generated'
import type { RenterSession } from '../../session'

type Booking = components['schemas']['Booking']
type Hold = components['schemas']['Hold']

function amount(stay: Pick<Booking, 'totalGrosz'>) {
  return formatGrosz(stay.totalGrosz)
}

export function ActiveHolds({ session, selectedHold }: { session: RenterSession; selectedHold?: string }) {
  const { username } = session
  const { holds, bookings, tripsVerified, allBookings, visibleHolds, selectedBooking, bookingGroups,
    refreshing, refreshTrips, checkout, checkoutFailed, cancellation, cancellationFailed, cancelling,
    cancellingId, setCancellingId } = useTrips(session, selectedHold)

  return <>
    <Group justify="space-between" align="center">
      <Text size="sm" c="var(--muted)">Manage reservations, payments and your stays.</Text>
      <Button variant="default" size="sm" loading={refreshing} onClick={() => void refreshTrips()}>Refresh trips</Button>
    </Group>
    {!tripsVerified && !holds.isError && !bookings.isError && <Loading />}
    {!selectedHold && tripsVerified && !visibleHolds.length && !allBookings.length &&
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
    {selectedHold && tripsVerified && visibleHolds.length === 0 && !selectedBooking &&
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
    {checkoutFailed && <Alert color="red">{checkout.error instanceof TripsRequestError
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
      closeButtonProps={{ 'aria-label': 'Close cancellation dialog' }}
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
          <Button color="red.9" loading={cancellation.isPending} disabled={!cancelling?.cancellable}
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
