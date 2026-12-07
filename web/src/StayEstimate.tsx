import { Alert, Button } from '@mantine/core'
import { DatePickerInput } from '@mantine/dates'
import { useEffect, useState, type SubmitEvent } from 'react'
import { skipToken, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'

import { useRenterSession } from './renterSession'
import type { components, operations } from './quote-and-hold.generated'

export type StayEstimateProps = {
  id: string
  checkIn?: string
  checkOut?: string
}

type Estimate = {
  currency: 'PLN'
  nights: number
  nightlyRateGrosz: number
  totalGrosz: number
}

type Quote = operations['issueQuote']['responses'][201]['content']['application/json']
type Hold = operations['acceptQuote']['responses'][200]['content']['application/json']
type PriceChanged = operations['acceptQuote']['responses'][412]['content']['application/problem+json']

const pricingErrors: Partial<Record<number, string>> = {
  400: 'Choose a valid check-in date and a later checkout date.',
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
      const params = new URLSearchParams({ checkIn, checkOut })
      const response = await fetch(`/api/listings/${encodeURIComponent(id)}/stay-estimate?${params}`, { signal })
      const error = pricingErrors[response.status]
      if (error) return error
      if (!response.ok) throw new Error('Could not load the stay estimate')
      return response.json()
    } : skipToken,
  })

  function applyDates(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const nextCheckIn = String(fields.get('checkIn') ?? '')
    const nextCheckOut = String(fields.get('checkOut') ?? '')
    if (!nextCheckIn || !nextCheckOut || nextCheckIn >= nextCheckOut) {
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
    <section aria-labelledby="estimate-heading">
      <h2 id="estimate-heading">Stay estimate</h2>
      <form className="discovery-dates" onSubmit={applyDates}>
        <DatePickerInput label="Check-in" placeholder="Select date" name="checkIn" maxDate="9999-12-31" withAsterisk
          defaultValue={pickerDate(checkIn)} onChange={() => setFormState('editing')} />
        <DatePickerInput label="Checkout" placeholder="Select date" name="checkOut" maxDate="9999-12-31" withAsterisk
          defaultValue={pickerDate(checkOut)} onChange={() => setFormState('editing')} />
        <Button type="submit">Estimate stay</Button>
      </form>
      {formState === 'invalid' && <Alert color="red">Choose both dates, with checkout after check-in.</Alert>}
      <div aria-live="polite">
        {formState === 'applied' && estimate.isFetching && <p>Checking price and availability…</p>}
        {formState === 'applied' && estimate.isError && <Alert color="red">Could not load the stay estimate.</Alert>}
        {formState === 'applied' && estimate.isSuccess && !estimate.isFetching && (
          typeof estimate.data === 'string'
            ? <p>{estimate.data}</p>
            : <p>
                {estimate.data.nights} {estimate.data.nights === 1 ? 'night' : 'nights'} at {formatGrosz(estimate.data.nightlyRateGrosz)} per night.
                {' '}<strong>Estimated total {formatGrosz(estimate.data.totalGrosz)}</strong>
              </p>
        )}
      </div>
      {formState === 'applied' && checkIn && checkOut && (
        <StayQuote id={id} checkIn={checkIn} checkOut={checkOut}
          canRequest={estimate.isSuccess && typeof estimate.data !== 'string'}
          checkingEstimate={estimate.isFetching} />
      )}
    </section>
  )
}

function StayQuote({ id, checkIn, checkOut, canRequest, checkingEstimate }: Required<StayEstimateProps> & {
  canRequest: boolean
  checkingEstimate: boolean
}) {
  const [expiredQuoteId, setExpiredQuoteId] = useState<string>()
  const quote = useMutation({
    mutationFn: async (): Promise<Quote> => {
      const response = await fetch(`/api/listings/${encodeURIComponent(id)}/stay-quotes`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ checkIn, checkOut } satisfies components['schemas']['StayDates']),
      })
      if (!response.ok) throw new Error(pricingErrors[response.status] ?? 'Could not get a price quote.')
      return response.json()
    },
  })

  const renter = useRenterSession()
  const client = useQueryClient()
  const hold = useMutation({
    mutationFn: async (accepted: Quote): Promise<Hold> => {
      if (!renter.data || typeof renter.data === 'string') throw new Error('Sign in as a renter.')
      const response = await fetch(`/api/renter/holds/${accepted.id}`, {
        method: 'PUT',
        headers: { [renter.data.csrfHeader]: renter.data.csrfToken },
      })
      if (response.status === 412) {
        const problem = await response.json().catch(() => null) as { type?: string } | null
        if (problem?.type === priceChangedType) {
          quote.mutate()
          throw new Error('The rate changed. Review the new price before holding these dates.')
        }
      }
      if (response.status === 410) {
        quote.reset()
        throw new Error('This quote is no longer available. Request a new quote.')
      }
      if (response.status === 403 || response.status === 401) throw new Error('Sign in again to hold these dates.')
      if (!response.ok) throw new Error(pricingErrors[response.status] ?? 'Could not hold these dates. Try again.')
      return response.json()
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
      <div aria-live="polite">
        {hold.data && <p>{expiredHoldId === hold.data.quoteId ? 'Your hold has expired.' :
          `Your dates are held for ${formatGrosz(hold.data.totalGrosz)} until ${new Date(hold.data.expiresAt).toLocaleTimeString()}.`}</p>}
        {hold.isError && <Alert color="red">{hold.error.message}</Alert>}
        {currentQuote && !hold.data && currentQuote.id !== expiredQuoteId && renter.data && typeof renter.data === 'object' && (
          <Button type="button" disabled={hold.isPending} onClick={() => hold.mutate(currentQuote)}>Hold dates for 10 minutes</Button>
        )}
        {currentQuote && renter.data === 'signed-out' && <p><a href="/login">Sign in as a renter to hold dates</a></p>}
        {quote.isPending && <p>Requesting a price quote…</p>}
        {quote.isError && <Alert color="red">{quote.error.message}</Alert>}
        {currentQuote && !hold.data && (currentQuote.id === expiredQuoteId ? <p>This quote has expired.</p> : (
          <p>
            <strong>Quoted total {formatGrosz(currentQuote.price.totalGrosz)}</strong>
            {' · '}Expires at {new Date(currentQuote.expiresAt).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}.
            {' '}Availability can change.
          </p>
        ))}
      </div>
    </>
  )
}
