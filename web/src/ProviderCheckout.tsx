import { Alert, Badge, Button, Stack, Text } from '@mantine/core'
import { useEffect } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, isAuthError, isSuccess } from './api'
import { activeHoldsKey } from './activeHoldsQuery'
import { paymentStatuses } from './tripStatus'
import { isTripAuthError, retryTripRequest, TripsRequestError } from './tripRequest'
import { rememberCheckout } from './checkoutReturn'
import type { components } from './api.generated'
import type { RenterSession } from './session'

type Hold = components['schemas']['Hold']

export function ProviderCheckout({ hold, session }: { hold: Hold, session: RenterSession }) {
  const client = useQueryClient()
  const key = ['payment-attempt', session.username, hold.quoteId]
  const attempt = useQuery({
    queryKey: key,
    gcTime: 0,
    queryFn: async ({ signal }) => {
      const response = await api.paymentAttempt(hold.quoteId, signal)
      if (response.status === 404) return null
      if (!isSuccess(response.status)) throw new TripsRequestError(response.status, 'Could not check your payment.')
      return response.data
    },
    retry: retryTripRequest,
    refetchInterval: query => {
      if (isTripAuthError(query.state.error)) return false
      const status = query.state.data?.status
      return status === 'CREATING' || status === 'AWAITING_AUTHORIZATION' || status === 'CAPTURE_PENDING'
        ? 1000 : false
    },
  })
  const start = useMutation({
    mutationFn: async () => {
      const response = await api.startPaymentAttempt(hold.quoteId, session)
      if (isAuthError(response.status)) throw new Error('Sign in again to continue checkout.')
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
    {attempt.isPending && <Text role="status" size="sm">Checking checkout…</Text>}
    {attempt.isError && <Alert color="red">
      <Stack gap="xs">
        <Text>Could not check payment status.</Text>
        {isTripAuthError(attempt.error) ? <a href="/login">Sign in again</a>
          : <Button size="sm" variant="light" onClick={() => void attempt.refetch()}>Retry</Button>}
      </Stack>
    </Alert>}
    {!attempt.isError && attempt.data === null &&
      <Button type="button" loading={start.isPending} disabled={attempt.isFetching} onClick={() => start.mutate()}>Start checkout</Button>}
    {!attempt.isError && paymentStatus && <Stack gap={4} role="status">
      <Badge tt="none" color={paymentStatuses[paymentStatus].color} c={`${paymentStatuses[paymentStatus].color}.9`} size="lg" w="fit-content" variant="light">{paymentStatuses[paymentStatus].label}</Badge>
      {paymentStatuses[paymentStatus].detail && <Text size="sm">{paymentStatuses[paymentStatus].detail}</Text>}
      {paymentStatus === 'AWAITING_AUTHORIZATION' && !attempt.data?.checkoutUrl &&
        <Text size="sm">The payment link is currently unavailable. Check again for an update.</Text>}
    </Stack>}
    {!attempt.isError && paymentStatus === 'AWAITING_AUTHORIZATION' && attempt.data?.checkoutUrl &&
      <Button component="a" href={attempt.data.checkoutUrl} onClick={() => rememberCheckout(session.username, hold.quoteId)}>Continue to payment</Button>}
    {start.isError && !paymentStatus && <Alert color="red">{start.error.message}</Alert>}
    {!attempt.isError && paymentStatus && ['CREATING', 'AWAITING_AUTHORIZATION', 'CAPTURE_PENDING'].includes(paymentStatus) &&
      <Button variant="default" size="sm" disabled={attempt.isFetching} onClick={() => void attempt.refetch()}>Check payment status</Button>}
  </>
}

