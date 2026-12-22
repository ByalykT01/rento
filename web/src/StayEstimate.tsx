import { api, isSuccess } from './api'
import { Alert, Anchor, Button, Paper, SimpleGrid, Stack, Text, Title } from '@mantine/core'
import { DatePickerInput } from '@mantine/dates'
import { propertyDay } from './propertyDay'
import { useEffect, useState, type SubmitEvent } from 'react'
import { skipToken, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate } from '@tanstack/react-router'

import { useRenterSession } from './session'
import type { components, operations } from './api.generated'

export type StayEstimateProps = {
  id: string
  checkIn?: string
  checkOut?: string
}

type Estimate = components['schemas']['StayPrice']
type Quote = components['schemas']['Quote']
type Hold = components['schemas']['Hold']
type PriceChanged = operations['acceptQuote']['responses'][412]['content']['application/problem+json']

const pricingErrors: Partial<Record<number, string>> = {
  400: 'Choose check-in today or later in Warsaw and a later checkout date.',
  404: 'Rental unavailable.',
  409: 'This rental is unavailable for those dates.',
  422: 'Price unavailable.',
}

const pln = new Intl.NumberFormat('en', { style: 'currency', currency: 'PLN' })
const priceChangedType: PriceChanged['type'] = 'https://github.com/ByalykT01/rento#price-changed'

function pickerDate(value?: string) {
  if (!value || !/^\d{4}-\d{2}-\d{2}$/.test(value) || value < '0001-01-01') return undefined
  const date = new Date(`${value}T00:00:00Z`)
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value ? value : undefined
}

function formatGrosz(grosz: number) {
  const fraction = grosz % 100
  return pln.formatToParts((grosz - fraction) / 100)
    .map(part => part.type === 'fraction' ? String(fraction).padStart(2, '0') : part.value)
    .join('')
}

export function StayEstimate({ id, checkIn, checkOut }: StayEstimateProps) {
  const navigate = useNavigate({ from: '/listings/$id' })
  const [formState, setFormState] = useState<'applied' | 'editing' | 'invalid'>('applied')
  const estimate = useQuery({
    queryKey: ['listing', id, 'stay-estimate', checkIn, checkOut],
    gcTime: 0,
    queryFn: checkIn && checkOut ? async ({ signal }): Promise<Estimate | string> => {
      const response = await api.estimateStay(id, { checkIn, checkOut }, signal)
      const error = pricingErrors[response.status]
      if (error) return error
      if (!isSuccess(response.status)) throw new Error('Could not load the stay estimate')
      return response.data
    } : skipToken,
  })

  function applyDates(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const nextCheckIn = String(fields.get('checkIn') ?? '')
    const nextCheckOut = String(fields.get('checkOut') ?? '')
    if (nextCheckIn < propertyDay() || !nextCheckOut || nextCheckIn >= nextCheckOut) {
      setFormState('invalid')
      return
    }

    setFormState('applied')
    if (nextCheckIn === checkIn && nextCheckOut === checkOut) {
      void estimate.refetch()
    } else {
      void navigate({ search: { checkIn: nextCheckIn, checkOut: nextCheckOut } })
    }
  }

  return (
    <Paper component="section" withBorder p="lg" aria-labelledby="estimate-heading">
      <Stack gap="md">
        <Title order={2} id="estimate-heading">Stay estimate</Title>
        <form onSubmit={applyDates}>
          <SimpleGrid cols={{ base: 2, sm: 3 }} spacing="sm" className="discovery-dates">
            <DatePickerInput label="Check-in" placeholder="Select date" name="checkIn" minDate={propertyDay()} maxDate="9999-12-31" withAsterisk
              defaultValue={pickerDate(checkIn)} onChange={() => setFormState('editing')} />
            <DatePickerInput label="Checkout" placeholder="Select date" name="checkOut" maxDate="9999-12-31" withAsterisk
              defaultValue={pickerDate(checkOut)} onChange={() => setFormState('editing')} />
            <Button type="submit">Estimate stay</Button>
          </SimpleGrid>
        </form>
        {formState === 'invalid' && <Alert color="red">Choose check-in today or later in Warsaw and a later checkout date.</Alert>}
        <Stack gap="sm" aria-live="polite">
          {formState === 'applied' && estimate.isFetching && <Text>Checking price and availability…</Text>}
          {formState === 'applied' && estimate.isError && <Alert color="red">Could not load the stay estimate.</Alert>}
          {formState === 'applied' && estimate.isSuccess && !estimate.isFetching && (
            typeof estimate.data === 'string'
              ? <Text>{estimate.data}</Text>
              : <Text>
                  {estimate.data.nights} {estimate.data.nights === 1 ? 'night' : 'nights'} at {formatGrosz(estimate.data.nightlyRateGrosz)} per night.
                  {' '}<strong>Estimated total {formatGrosz(estimate.data.totalGrosz)}</strong>
                </Text>
          )}
        </Stack>
        {formState === 'applied' && checkIn && checkOut && (
          <StayQuote id={id} checkIn={checkIn} checkOut={checkOut}
            canRequest={estimate.isSuccess && typeof estimate.data !== 'string'}
            checkingEstimate={estimate.isFetching} />
        )}
      </Stack>
    </Paper>
  )
}

function StayQuote({ id, checkIn, checkOut, canRequest, checkingEstimate }: Required<StayEstimateProps> & {
  canRequest: boolean
  checkingEstimate: boolean
}) {
  const [expiredQuoteId, setExpiredQuoteId] = useState<string>()
  const quote = useMutation({
    mutationFn: async (): Promise<Quote> => {
      const response = await api.issueQuote(id, { checkIn, checkOut })
      if (!isSuccess(response.status)) throw new Error(pricingErrors[response.status] ?? 'Could not get a price quote.')
      return response.data
    },
  })

  const renter = useRenterSession()
  const client = useQueryClient()
  const hold = useMutation({
    mutationFn: async (accepted: Quote): Promise<Hold> => {
      if (!renter || typeof renter === 'string') throw new Error('Sign in as a renter.')
      const response = await api.acceptQuote(accepted.id, renter)
      if (response.status === 412) {
        const problem = response.data
        if (problem && typeof problem === 'object' && 'type' in problem && problem.type === priceChangedType) {
          quote.mutate()
          throw new Error('The rate changed. Review the new price before holding these dates.')
        }
      }
      if (response.status === 410) {
        quote.reset()
        throw new Error('This quote is no longer available. Request a new quote.')
      }
      if (response.status === 403 || response.status === 401) throw new Error('Sign in again to hold these dates.')
      if (!isSuccess(response.status)) throw new Error(pricingErrors[response.status] ?? 'Could not hold these dates. Try again.')
      return response.data
    },
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['listings'] })
      void client.invalidateQueries({ queryKey: ['active-holds'] })
      void client.invalidateQueries({ queryKey: ['listing', id, 'stay-estimate'] })
    },
  })
  const [expiredHoldId, setExpiredHoldId] = useState<string>()
  useEffect(() => {
    if (!hold.data) return
    const { quoteId, expiresAt } = hold.data
    const timer = window.setTimeout(() => {
      setExpiredHoldId(quoteId)
      void client.invalidateQueries({ queryKey: ['listing', id, 'stay-estimate'] })
      void client.invalidateQueries({ queryKey: ['listings'] })
    }, Math.max(0, Date.parse(expiresAt) - Date.now()))
    return () => window.clearTimeout(timer)
  }, [hold.data, client, id])

  const currentQuote = quote.data
  useEffect(() => {
    if (!currentQuote) return
    const remaining = Date.parse(currentQuote.expiresAt) - Date.now()
    const timeout = window.setTimeout(() => setExpiredQuoteId(currentQuote.id), Math.max(0, remaining))
    return () => window.clearTimeout(timeout)
  }, [currentQuote])

  return (
    <>
      {canRequest && (
        <Button type="button" disabled={quote.isPending || hold.isPending || checkingEstimate} onClick={() => { hold.reset(); quote.mutate() }}>
          {currentQuote ? 'Get a new quote' : 'Get a price quote'}
        </Button>
      )}
      <Stack gap="sm" aria-live="polite">
        {hold.data && <Text>{expiredHoldId === hold.data.quoteId ? 'Your hold has expired.' :
          `Your dates are held for ${formatGrosz(hold.data.totalGrosz)} until ${new Date(hold.data.expiresAt).toLocaleTimeString()}.`}</Text>}
        {hold.isError && <Alert color="red">{hold.error.message}</Alert>}
        {hold.data && expiredHoldId !== hold.data.quoteId && <Anchor component={Link} to="/trips" fw={600}>Continue to checkout</Anchor>}
        {currentQuote && !hold.data && currentQuote.id !== expiredQuoteId && renter && typeof renter === 'object' && (
          <Button type="button" disabled={hold.isPending} onClick={() => hold.mutate(currentQuote)}>Hold dates for 10 minutes</Button>
        )}
        {currentQuote && renter === 'signed-out' && <Text><a href="/login">Sign in as a renter to hold dates</a></Text>}
        {quote.isPending && <Text>Requesting a price quote…</Text>}
        {quote.isError && <Alert color="red">{quote.error.message}</Alert>}
        {currentQuote && !hold.data && (currentQuote.id === expiredQuoteId ? <Text>This quote has expired.</Text> : (
          <Text>
            <strong>Quoted total {formatGrosz(currentQuote.price.totalGrosz)}</strong>
            {' · '}Expires at {new Date(currentQuote.expiresAt).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}.
            {' '}Availability can change.
          </Text>
        ))}
      </Stack>
    </>
  )
}
