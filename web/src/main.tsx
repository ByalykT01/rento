import { StrictMode } from 'react'
import { Discovery } from './Discovery'
import { createRoot } from 'react-dom/client'
import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { createRootRoute, createRoute, createRouter, RouterProvider } from '@tanstack/react-router'

function Home() {
  const status = useQuery({
    queryKey: ['status'],
    queryFn: async ({ signal }) => {
      const response = await fetch('/api/status', { signal })
      if (!response.ok) throw new Error('The API is unavailable')
      return response.json() as Promise<{ status: string; postgisVersion: string }>
    },
  })

  return (
    <main>
      <h1>Rento</h1>
      <Discovery />
      {status.isPending && <p>Checking the service…</p>}
      {status.isError && <p role="alert">The service is unavailable.</p>}
      {status.data && <p>Service connected · PostGIS {status.data.postgisVersion}</p>}
    </main>
  )
}

const rootRoute = createRootRoute()
const indexRoute = createRoute({ getParentRoute: () => rootRoute, path: '/', component: Home })
const router = createRouter({ routeTree: rootRoute.addChildren([indexRoute]) })
const queryClient = new QueryClient()

declare module '@tanstack/react-router' {
  interface Register { router: typeof router }
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}><RouterProvider router={router} /></QueryClientProvider>
  </StrictMode>,
)
