import { api, isAuthError, isSuccess } from './api'
import { Alert, Anchor, Badge, Button, Divider, Group, Paper, SimpleGrid, Stack, Text, Title } from '@mantine/core'
import { DatePickerInput } from '@mantine/dates'
import { propertyDay } from './propertyDay'
import { formatGrosz, formatExpiry } from './stayFormatting'
import { useEffect, useState, type SubmitEvent } from 'react'
import { skipToken, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate } from '@tanstack/react-router'
import { ActiveHoldsError, activeHoldsKey, useActiveHolds } from './activeHoldsQuery'
import { useRenterSession } from './session'
import { rememberReservation } from './reservationReturn'
import type { components } from './api.generated'

export type StayEstimateProps = {
  id: string
  checkIn?: string
  checkOut?: string
}

type Estimate = components['schemas']['StayPrice']
type Quote = components['schemas']['Quote']
type Hold = components['schemas']['Hold']

const pricingErrors: Partial<Record<number, string>> = {
  400: 'Choose check-in today or later in Warsaw and a later checkout date.',
  404: 'Rental unavailable. Choose another listing or check again.',
  409: 'These dates are no longer available. Choose different dates or check again.',
  422: 'Price unavailable. Check again later or contact the owner.',
}

class ReservationError extends Error {
  constructor(readonly status: number, message: string) {
    super(message)
  }
}

function pickerDate(value?: string) {
  if (!value || !/^\d{4}-\d{2}-\d{2}$/.test(value) || value < '0001-01-01') return undefined
  const date = new Date(`${value}T00:00:00Z`)
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value ? value : undefined
}

function validStayDates(checkIn?: string, checkOut?: string) {
  if (!checkIn || !checkOut || !pickerDate(checkIn) || !pickerDate(checkOut)
      || checkIn < propertyDay() || checkOut <= checkIn) return null
  return { checkIn, checkOut }
}

export function StayEstimate({ id, checkIn, checkOut }: StayEstimateProps) {
  const navigate = useNavigate({ from: '/listings/$id' })
  const client = useQueryClient()
  const renter = useRenterSession()
  const session = typeof renter === 'object' && renter !== null ? renter : undefined
  const holds = useActiveHolds(session)
  const dates = validStayDates(checkIn, checkOut)
  const [formState, setFormState] = useState<'applied' | 'editing' | 'invalid'>(
    (checkIn || checkOut) && !dates ? 'invalid' : 'applied',
  )
  const matchingHolds = holds.isSuccess ? holds.data.filter(hold =>
    hold.unitId === id && (!dates || (hold.checkIn === dates.checkIn && hold.checkOut === dates.checkOut))) : []
  const hasHold = matchingHolds.length > 0
  const checkingHolds = !!session && (holds.isPending || holds.isError)
  const estimateKey = ['listing', id, 'stay-estimate', checkIn, checkOut] as const
  const estimate = useQuery({
    queryKey: estimateKey,
    gcTime: 0,
    enabled: !hasHold && !checkingHolds && formState === 'applied',
    queryFn: dates ? async ({ signal }): Promise<Estimate | string> => {
      const response = await api.estimateStay(id, dates, signal)
      const error = pricingErrors[response.status]
      if (error) return error
      if (!isSuccess(response.status)) throw new Error('Could not load the stay estimate.')
      return response.data
    } : skipToken,
  })

  function refreshAvailability() {
    void client.invalidateQueries({ queryKey: ['listing', id, 'stay-estimate'] })
    void client.invalidateQueries({ queryKey: ['listings'] })
  }

  const quote = useMutation({
    mutationFn: async (): Promise<Quote> => {
      if (!dates) throw new Error('Choose valid stay dates first.')
      const response = await api.issueQuote(id, dates)
      if (!isSuccess(response.status)) throw new ReservationError(response.status,
        pricingErrors[response.status] ?? 'Could not get a price quote. Try again.')
      return response.data
    },
    onError: error => {
      if (error instanceof ReservationError && pricingErrors[error.status]) refreshAvailability()
    },
  })

  const hold = useMutation({
    mutationFn: async (accepted: Quote): Promise<Hold> => {
      if (!session) throw new Error('Sign in as a renter.')
      const response = await api.acceptQuote(accepted.id, session)
      if (response.status === 412) {
        throw new ReservationError(412, 'The rate changed. Request a new quote and review the updated price before holding these dates.')
      }
      if (response.status === 410) {
        throw new ReservationError(410, 'This quote is no longer available. Request a new quote.')
      }
      if (isAuthError(response.status)) {
        throw new ReservationError(response.status, 'Sign in again to hold these dates.')
      }
      if (!isSuccess(response.status)) throw new ReservationError(response.status,
        pricingErrors[response.status] ?? 'Could not confirm the hold. Check Trips or retry the same quote.')
      return response.data
    },
    onSuccess: async accepted => {
      const key = activeHoldsKey(session?.username)
      await client.cancelQueries({ queryKey: key })
      client.setQueryData<Hold[]>(key, existing => [...(existing ?? []).filter(row => row.quoteId !== accepted.quoteId), accepted])
      quote.reset()
      refreshAvailability()
    },
    onError: error => {
      if (error instanceof ReservationError && (pricingErrors[error.status] || [410, 412].includes(error.status))) {
        quote.reset()
        refreshAvailability()
      }
    },
    // Even a lost response may have created a hold. Check the same account's active holds.
    onSettled: () => client.invalidateQueries({ queryKey: activeHoldsKey(session?.username) }),
  })

  const busy = quote.isPending || hold.isPending
  const canRequest = estimate.isSuccess && typeof estimate.data !== 'string'
  const quoteContradicted = !!quote.data && estimate.dataUpdatedAt > quote.submittedAt
    && (typeof estimate.data === 'string' || (estimate.data && estimate.data.totalGrosz !== quote.data.price.totalGrosz))
  const currentQuote = quoteContradicted ? undefined : quote.data
  const resetQuote = quote.reset
  useEffect(() => {
    if (quoteContradicted && !hold.isPending) resetQuote()
  }, [quoteContradicted, hold.isPending, resetQuote])

  function editDates() {
    setFormState('editing')
    quote.reset()
    hold.reset()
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

    quote.reset()
    hold.reset()
    setFormState('applied')
    if (nextCheckIn === checkIn && nextCheckOut === checkOut) {
      if (session) void holds.refetch()
      if (!hasHold && !checkingHolds) void estimate.refetch()
    } else {
      void navigate({ search: { checkIn: nextCheckIn, checkOut: nextCheckOut }, resetScroll: false })
    }
  }

  function requestQuote() {
    hold.reset()
    quote.mutate()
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
              ? <Anchor href="/login" onClick={() => dates && rememberReservation(id, dates)}>Sign in again</Anchor>
              : <Anchor component={Link} to="/trips">View your Trips</Anchor>}
          </Stack>
        </Alert>}
        <form onSubmit={applyDates}>
          <Stack gap="sm">
            <SimpleGrid cols={2} spacing="sm">
              <DatePickerInput label="Check-in" placeholder="Select date" name="checkIn" minDate={propertyDay()} maxDate="9999-12-31" withAsterisk
                disabled={busy} valueFormat="DD MMM YYYY" defaultValue={pickerDate(checkIn)} onChange={editDates} />
              <DatePickerInput label="Checkout" placeholder="Select date" name="checkOut" maxDate="9999-12-31" withAsterisk
                disabled={busy} valueFormat="DD MMM YYYY" defaultValue={pickerDate(checkOut)} onChange={editDates} />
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
              : !currentQuote && <PriceSummary price={estimate.data} label="Estimated total" />)}
          </Stack>}
          {hold.isError && <Alert color="red">{hold.error instanceof ReservationError
            ? hold.error.message : 'Could not confirm the hold. Check Trips or retry the same quote.'}
            {hold.error instanceof ReservationError && isAuthError(hold.error.status)
              ? <Text><Anchor href="/login" onClick={() => rememberReservation(id, dates)}>Sign in again</Anchor></Text>
              : <Text><Anchor component={Link} to="/trips">View your Trips</Anchor></Text>}
          </Alert>}
          {quote.isError && <Alert color="red">{quote.error instanceof ReservationError ? quote.error.message : 'Could not get a price quote. Try again.'}</Alert>}
          {quote.isPending && <Text role="status">Requesting a price quote…</Text>}
          {currentQuote && <Stack gap="sm" aria-live="polite">
            <PriceSummary price={currentQuote.price} label="Quoted total" />
            <ExpiryNotice key={currentQuote.id} expiresAt={currentQuote.expiresAt} label="Quote expires at" />
            <Text size="sm" c="var(--muted)">Availability and price are checked when you hold the dates.</Text>
            {session && <Button type="button" loading={hold.isPending} disabled={estimate.isFetching || quote.isPending} onClick={() => hold.mutate(currentQuote)}>
              Hold dates for 10 minutes
            </Button>}
            {renter === 'signed-out' && <Button component="a" href="/login" onClick={() => rememberReservation(id, dates)}>Sign in to hold dates</Button>}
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

function PriceSummary({ price, label }: { price: Estimate; label: string }) {
  return <Stack gap="xs">
    <Text size="sm">{formatGrosz(price.nightlyRateGrosz)} × {price.nights} {price.nights === 1 ? 'night' : 'nights'}</Text>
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
