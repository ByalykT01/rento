import { Alert, Button, Stack, Text } from '@mantine/core'
import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api, isAuthError, isSuccess } from '../../api'
import type { components } from '../../api.generated'

export function BookingLocation({ id, username }: { id: string; username: string }) {
  const [visible, setVisible] = useState(false)
  return <Stack gap="xs" align="flex-start">
    <Button type="button" variant="subtle" aria-expanded={visible} onClick={() => setVisible(!visible)}>
      {visible ? 'Hide address' : 'Show address'}
    </Button>
    {visible && <PrivateAddress id={id} username={username} />}
  </Stack>
}

// The observer exists only while the authorized address is visible.
function PrivateAddress({ id, username }: { id: string; username: string }) {
  const location = useQuery<components['schemas']['PrivateLocation'] | null>({
    queryKey: ['booking-location', username, id],
    gcTime: 0,
    retry: false,
    refetchInterval: query => query.state.data ? 15000 : false,
    refetchOnWindowFocus: 'always',
    queryFn: async ({ signal }) => {
      const response = await api.bookingLocation(id, signal)
      if (response.status === 404 || isAuthError(response.status)) return null
      if (!isSuccess(response.status)) throw new Error('Could not load the booking location.')
      return response.data
    },
  })
  return <Stack gap="xs" aria-live="polite">
    {location.isFetching ? <Text size="sm">Loading address…</Text>
      : location.isError ? <Alert color="red">
        <Stack gap="xs"><Text>{location.error.message}</Text>
          <Button size="sm" variant="light" onClick={() => void location.refetch()}>Try again</Button>
        </Stack>
      </Alert>
      : location.data ? <Text>{location.data.address} · {location.data.latitude}, {location.data.longitude}</Text>
        : <Text size="sm">This address is no longer available.</Text>}
  </Stack>
}
