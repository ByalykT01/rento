import { Alert } from '@mantine/core'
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
    <main className="home">
      <h1>Find a rental in Warsaw</h1>
      <Discovery />
      {status.isPending && <p>Checking the service…</p>}
      {status.isError && <Alert color="red">The service is unavailable.</Alert>}
      {status.data && <p>Service connected · PostGIS {status.data.postgisVersion}</p>}
    </main>
  )
}
