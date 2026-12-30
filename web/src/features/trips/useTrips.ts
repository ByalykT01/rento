import { activeHoldsKey, useActiveHolds } from './activeHoldsQuery'
import { api, isAuthError, isSuccess } from '../../api'
import { useEffect, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { invalidateListing } from '../listing/listingQuery'
import { invalidateRentalSearch } from '../discovery/useRentalSearch'
import { isTripAuthError, retryTripRequest, TripsRequestError } from './tripRequest'
import { propertyDay } from '../../propertyDay'
import type { components } from '../../api.generated'
import type { RenterSession } from '../../session'

type Booking = components['schemas']['Booking']
type DemoPayment = components['schemas']['DemoPayment']

export function useTrips(session: RenterSession, selectedHold?: string) {
  const { username } = session
  const client = useQueryClient()
  const holds = useActiveHolds(session)
  const bookingsKey = ['bookings', username] as const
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
  // Cached successes survive remounts and intermediate retry failures.
  const bookingsVerified = bookings.isFetchedAfterMount && bookings.isSuccess && bookings.failureCount === 0
  const tripsVerified = bookingsVerified && holds.isFetchedAfterMount && holds.isSuccess && holds.failureCount === 0
  const allBookings = bookingsVerified ? bookings.data : []
  // The two endpoints can return snapshots from either side of payment acceptance.
  const bookedIds = new Set(allBookings.map(booking => booking.id))
  const visibleHolds = tripsVerified ? holds.data.filter(hold =>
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
  const checkoutFailed = bookingsVerified && checkout.isError && !bookedIds.has(checkout.variables.id) &&
    (!selectedHold || selectedHold === checkout.variables.id)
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

  return { holds, bookings, tripsVerified, allBookings, visibleHolds, selectedBooking, bookingGroups,
    refreshing, refreshTrips, checkout, checkoutFailed, cancellation, cancellationFailed, cancelling, cancellingId, setCancellingId }
}
