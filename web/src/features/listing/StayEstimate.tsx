import { isAuthError } from '../../api'
import { Alert, Anchor, Badge, Button, Divider, Group, Paper, SimpleGrid, Stack, Text, Title } from '@mantine/core'
import { StayDateInput } from '../../StayDateInput'
import type { ListingSearch } from './listingSearch'
import { propertyDay } from '../../propertyDay'
import { pickerDate, validStayDates } from '../../stayDates'
import { formatGrosz, formatExpiry } from '../../stayFormatting'
import { useEffect, useState, type SubmitEvent } from 'react'
import { Link, useNavigate } from '@tanstack/react-router'
import { ActiveHoldsError } from '../trips/activeHoldsQuery'
import { pricingErrors, ReservationError, useStayPricing } from './useStayPricing'
import { rememberReservation } from './reservationReturn'
import type { components } from '../../api.generated'

type StayEstimateProps = { id: string; search: ListingSearch }

type Estimate = components['schemas']['StayPrice']
type Hold = components['schemas']['Hold']

export function StayEstimate({ id, search }: StayEstimateProps) {
  const { checkIn, checkOut, ...context } = search
  const navigate = useNavigate({ from: '/listings/$id' })
  const dates = validStayDates(checkIn, checkOut)
  const [formState, setFormState] = useState<'applied' | 'editing' | 'invalid'>(
    (checkIn || checkOut) && !dates ? 'invalid' : 'applied',
  )
  const { renter, session, holds, matchingHolds, hasHold, checkingHolds, estimate,
    quote, hold, currentQuote, busy, canRequest, refresh, reset, requestQuote } = useStayPricing(id, dates, formState === 'applied')

  function editDates() {
    setFormState('editing')
    reset()
  }

  function rememberStay() {
    if (dates) rememberReservation(id, dates, context)
  }

  function applyDates(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const fields = new FormData(event.currentTarget)
    const nextCheckIn = String(fields.get('checkIn') ?? '')
    const nextCheckOut = String(fields.get('checkOut') ?? '')
    if (!validStayDates(nextCheckIn, nextCheckOut)) {
      setFormState('invalid')
      return
    }

    reset()
    setFormState('applied')
    if (nextCheckIn === checkIn && nextCheckOut === checkOut) {
      refresh()
    } else {
      void navigate({ search: { ...context, checkIn: nextCheckIn, checkOut: nextCheckOut }, resetScroll: false })
    }
  }

  return (
    <Paper component="section" withBorder p={{ base: 'md', sm: 'lg' }} aria-labelledby="estimate-heading">
      <Stack gap="md">
        <Title order={2} id="estimate-heading">{hasHold ? 'Your reservation' : currentQuote ? 'Stay quote' : 'Stay estimate'}</Title>
        {hasHold && <Stack gap="sm" aria-live="polite">
          {matchingHolds.map(accepted => <HeldStay key={accepted.quoteId} hold={accepted} />)}
        </Stack>}
        {session && holds.isPending && <Text role="status" size="sm">Checking your reservations…</Text>}
        {session && holds.isError && <Alert color="red" title="Could not check your holds">
          <Stack gap="xs">
            <Button size="sm" variant="light" onClick={() => void holds.refetch()}>Check again</Button>
            {holds.error instanceof ActiveHoldsError && isAuthError(holds.error.status)
              ? <Anchor href="/login" onClick={rememberStay}>Sign in again</Anchor>
              : <Anchor component={Link} to="/trips">View your Trips</Anchor>}
          </Stack>
        </Alert>}
        <form onSubmit={applyDates}>
          <Stack gap="sm">
            <SimpleGrid cols={2} spacing="sm">
              <StayDateInput label="Check-in" name="checkIn" minDate={propertyDay()}
                disabled={busy} defaultValue={pickerDate(checkIn)} onChange={editDates} />
              <StayDateInput label="Checkout" name="checkOut"
                disabled={busy} defaultValue={pickerDate(checkOut)} onChange={editDates} />
            </SimpleGrid>
            <Button type="submit" variant={hasHold || currentQuote ? 'default' : 'filled'} disabled={busy}>Estimate stay</Button>
          </Stack>
        </form>
        {formState === 'invalid' && <Alert color="red">{pricingErrors[400]}</Alert>}
        {formState === 'editing' && <Text size="sm" c="var(--muted)">Estimate the selected dates to see the current price.</Text>}
        {formState === 'applied' && dates && !hasHold && !checkingHolds && <>
          {(!currentQuote || estimate.isFetching || estimate.isError || typeof estimate.data === 'string') && <Stack gap="sm" aria-live="polite">
            {estimate.isFetching && <Text role="status">Checking price and availability…</Text>}
            {estimate.isError && <Alert color="red">
              <Text>Could not load the stay estimate.</Text>
              <Button variant="light" size="sm" onClick={() => void estimate.refetch()}>Try again</Button>
            </Alert>}
            {estimate.isSuccess && !estimate.isFetching && (typeof estimate.data === 'string'
              ? <Alert color="yellow">
                <Stack gap="xs">
                  <Text>{estimate.data}</Text>
                  <Button variant="light" size="sm" onClick={() => void estimate.refetch()}>Check availability again</Button>
                </Stack>
              </Alert>
              : !currentQuote && <PriceSummary price={estimate.data} checkIn={dates.checkIn} label="Estimated total" />)}
          </Stack>}
          {hold.isError && <Alert color="red">{hold.error instanceof ReservationError
            ? hold.error.message : 'Could not confirm the hold. Check Trips or retry the same quote.'}
            {hold.error instanceof ReservationError && isAuthError(hold.error.status)
              ? <Text><Anchor href="/login" onClick={rememberStay}>Sign in again</Anchor></Text>
              : <Text><Anchor component={Link} to="/trips">View your Trips</Anchor></Text>}
          </Alert>}
          {quote.isError && <Alert color="red">{quote.error instanceof ReservationError ? quote.error.message : 'Could not get a price quote. Try again.'}</Alert>}
          {quote.isPending && <Text role="status">Requesting a price quote…</Text>}
          {currentQuote && <Stack gap="sm" aria-live="polite">
            <PriceSummary price={currentQuote.price} checkIn={dates.checkIn} label="Quoted total" />
            <ExpiryNotice key={currentQuote.id} expiresAt={currentQuote.expiresAt} label="Quote expires at" />
            <Text size="sm" c="var(--muted)">Availability and price are checked when you hold the dates.</Text>
            {session && <Button type="button" loading={hold.isPending} disabled={estimate.isFetching || quote.isPending} onClick={() => hold.mutate(currentQuote)}>
              Hold dates for 10 minutes
            </Button>}
            {renter === 'signed-out' && <Button component="a" href="/login" onClick={rememberStay}>Sign in to hold dates</Button>}
            {renter === null && <Text size="sm">A renter account is required to hold dates.</Text>}
          </Stack>}
          {canRequest && <Button type="button" variant={currentQuote ? 'default' : 'filled'}
            loading={quote.isPending} disabled={hold.isPending || estimate.isFetching} onClick={requestQuote}>
            {currentQuote ? 'Get a new quote' : 'Get a price quote'}
          </Button>}
        </>}
        {formState === 'applied' && !dates && !hasHold && <Text size="sm" c="var(--muted)">Choose your stay dates for a price and availability check.</Text>}
      </Stack>
    </Paper>
  )
}

const rateDate = new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeZone: 'UTC' })

function PriceSummary({ price, checkIn, label }: { price: Estimate; checkIn: string; label: string }) {
  const start = new Date(checkIn)
  const lines = price.breakdown.map(period => {
    const date = rateDate.format(start)
    start.setUTCDate(start.getUTCDate() + period.nights)
    return <Text size="sm" key={date}>
      {price.breakdown.length > 1 && date + ' · '}
      {formatGrosz(period.nightlyRateGrosz)} × {period.nights} {period.nights === 1 ? 'night' : 'nights'}
    </Text>
  })
  return <Stack gap="xs">
    {lines}
    <Divider />
    <Group justify="space-between" gap="xs" align="baseline">
      <Text fw={600}>{label}</Text>
      <Text size="xl" fw={700} style={{ fontVariantNumeric: 'tabular-nums' }}>{formatGrosz(price.totalGrosz)}</Text>
    </Group>
  </Stack>
}

function HeldStay({ hold }: { hold: Hold }) {
  return <Stack gap="xs" bg="pine.0" p="md" style={{ borderRadius: 'var(--mantine-radius-md)' }}>
    <Badge variant="light" color="pine" w="fit-content">Your dates are held</Badge>
    <Text size="sm">{hold.checkIn} to {hold.checkOut}</Text>
    <Group justify="space-between" gap="xs">
      <Text fw={600}>Reserved total</Text>
      <Text size="xl" fw={700}>{formatGrosz(hold.totalGrosz)}</Text>
    </Group>
    <ExpiryNotice expiresAt={hold.expiresAt} label="Held until" />
    <Button renderRoot={props => <Link {...props} to="/trips" search={{ hold: hold.quoteId }} />}>Continue to checkout</Button>
  </Stack>
}

function ExpiryNotice({ expiresAt, label }: { expiresAt: string; label: string }) {
  const [elapsed, setElapsed] = useState(() => Date.now() >= Date.parse(expiresAt))
  useEffect(() => {
    const timeout = window.setTimeout(() => setElapsed(true), Math.max(0, Date.parse(expiresAt) - Date.now()))
    return () => window.clearTimeout(timeout)
  }, [expiresAt])

  return <Stack gap={4}>
    <Text size="sm">{label} <Text component="time" inherit fw={600} dateTime={expiresAt}>{formatExpiry(expiresAt)}</Text> (Warsaw time)</Text>
    {elapsed && <Text size="sm" c="var(--muted)">The displayed expiry time has passed. The server will check whether it is still available.</Text>}
  </Stack>
}
