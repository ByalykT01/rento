import { api, isAuthError, isSuccess } from '../../api'
import { stayEstimateKey } from './listingQuery'
import { invalidateRentalSearch } from '../discovery/useRentalSearch'
import { useEffect } from 'react'
import { skipToken, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { activeHoldsKey, useActiveHolds } from '../trips/activeHoldsQuery'
import { useRenterSession } from '../../session'
import type { components } from '../../api.generated'

type Estimate = components['schemas']['StayPrice']
type Quote = components['schemas']['Quote']
type Hold = components['schemas']['Hold']

function samePrice(a: Estimate, b: Estimate) {
  return a.currency === b.currency && a.totalGrosz === b.totalGrosz
    && a.breakdown.length === b.breakdown.length
    && a.breakdown.every((rate, index) => rate.nights === b.breakdown[index].nights
      && rate.nightlyRateGrosz === b.breakdown[index].nightlyRateGrosz)
}

export const pricingErrors: Partial<Record<number, string>> = {
  400: 'Choose check-in today or later in Warsaw and a later checkout date.',
  404: 'Rental unavailable. Choose another listing or check again.',
  409: 'These dates are no longer available. Choose different dates or check again.',
  422: 'Price unavailable. Check again later or contact the owner.',
}

export class ReservationError extends Error {
  constructor(readonly status: number, message: string) {
    super(message)
  }
}

export function useStayPricing(id: string, dates: components['schemas']['StayDates'] | null, applied: boolean) {
  const client = useQueryClient()
  const renter = useRenterSession()
  const session = typeof renter === 'object' && renter !== null ? renter : undefined
  const holds = useActiveHolds(session)
  const matchingHolds = holds.isSuccess ? holds.data.filter(hold =>
    hold.unitId === id && (!dates || (hold.checkIn === dates.checkIn && hold.checkOut === dates.checkOut))) : []
  const hasHold = matchingHolds.length > 0
  const checkingHolds = !!session && (holds.isPending || holds.isError)
  const estimateKey = [...stayEstimateKey(id), dates?.checkIn, dates?.checkOut] as const
  const estimate = useQuery({
    queryKey: estimateKey,
    gcTime: 0,
    enabled: !hasHold && !checkingHolds && applied,
    queryFn: dates ? async ({ signal }): Promise<Estimate | string> => {
      const response = await api.estimateStay(id, dates, signal)
      const error = pricingErrors[response.status]
      if (error) return error
      if (!isSuccess(response.status)) throw new Error('Could not load the stay estimate.')
      return response.data
    } : skipToken,
  })

  function refreshAvailability() {
    void client.invalidateQueries({ queryKey: stayEstimateKey(id) })
    void invalidateRentalSearch(client)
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
    && (typeof estimate.data === 'string' || (estimate.data && !samePrice(estimate.data, quote.data.price)))
  const currentQuote = quoteContradicted ? undefined : quote.data
  const resetQuote = quote.reset
  useEffect(() => {
    if (quoteContradicted && !hold.isPending) resetQuote()
  }, [quoteContradicted, hold.isPending, resetQuote])

  function refresh() {
    if (session) void holds.refetch()
    if (!hasHold && !checkingHolds) void estimate.refetch()
  }

  function reset() {
    quote.reset()
    hold.reset()
  }

  function requestQuote() {
    hold.reset()
    quote.mutate()
  }

  return { renter, session, holds, matchingHolds, hasHold, checkingHolds, estimate,
    quote, hold, currentQuote, busy, canRequest, refresh, reset, requestQuote }
}
