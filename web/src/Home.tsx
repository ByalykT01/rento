import { Alert, Container, Stack, Title, Text } from '@mantine/core'
import { useQuery } from '@tanstack/react-query'
import { api, isSuccess } from './api'
import { Discovery } from './Discovery'

export function Home() {
  const status = useQuery({
    queryKey: ['status'],
    queryFn: async ({ signal }) => {
      const response = await api.status(signal)
      if (!isSuccess(response.status)) throw new Error('The API is unavailable')
      return response.data
    },
  })

  return (
    <Container className="page-content home" px={0} size="80rem">
      <Stack gap="lg">
        <Title order={1}>Find a rental in Warsaw</Title>
        <Discovery />
        {status.isPending && <Text size="sm" c="var(--muted)">Checking the service…</Text>}
        {status.isError && <Alert color="red">The service is unavailable.</Alert>}
        {status.data && <Text size="sm" c="var(--muted)">Service connected · PostGIS {status.data.postgisVersion}</Text>}
      </Stack>
    </Container>
  )
}
