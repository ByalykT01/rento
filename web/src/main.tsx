import '@mantine/core/styles.css'
import '@mantine/dates/styles.css'
import { Alert, MantineProvider, type MantineColorSchemeManager } from '@mantine/core'
import { StrictMode } from 'react'
import { ListingDetails } from './ListingDetails'
import { ActiveHolds } from './ActiveHolds'
import { useRenterSession } from './renterSession'
import { Discovery } from './Discovery'
import { OwnerDashboard } from './OwnerDashboard'
import { createRoot } from 'react-dom/client'
import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { createRootRoute, createRoute, createRouter, Link, RouterProvider } from '@tanstack/react-router'

function Home() {
  const renter = useRenterSession()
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
      <Link to="/owner">Owner dashboard</Link>
      {renter.data === 'signed-out' && <p><a href="/login">Sign in as a renter</a></p>}
      {renter.data && typeof renter.data === 'object' && (
        <p>Signed in as {renter.data.username} · <a href="/logout">Sign out</a></p>
      )}
      {renter.isError && <Alert color="red">Could not check renter sign-in.</Alert>}
      {renter.data && typeof renter.data === 'object' && <ActiveHolds session={renter.data} />}
      <Discovery />
      {status.isPending && <p>Checking the service…</p>}
      {status.isError && <Alert color="red">The service is unavailable.</Alert>}
      {status.data && <p>Service connected · PostGIS {status.data.postgisVersion}</p>}
    </main>
  )
}

const rootRoute = createRootRoute()
const indexRoute = createRoute({ getParentRoute: () => rootRoute, path: '/', component: Home })
const detailsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/listings/$id',
  validateSearch: (search: Record<string, unknown>): { checkIn?: string; checkOut?: string } => ({
    checkIn: typeof search.checkIn === 'string' ? search.checkIn : undefined,
    checkOut: typeof search.checkOut === 'string' ? search.checkOut : undefined,
  }),
  component: function ListingPage() {
    const { checkIn, checkOut } = detailsRoute.useSearch()
    return <ListingDetails id={detailsRoute.useParams().id} checkIn={checkIn} checkOut={checkOut} />
  },
})
const ownerRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/owner',
  component: OwnerDashboard,
})
const router = createRouter({ routeTree: rootRoute.addChildren([indexRoute, detailsRoute, ownerRoute]) })
const queryClient = new QueryClient()
const colorSchemeManager: MantineColorSchemeManager = {
  get: defaultColorScheme => defaultColorScheme,
  set: () => {},
  clear: () => {},
  subscribe: () => {},
  unsubscribe: () => {},
}

declare module '@tanstack/react-router' {
  interface Register { router: typeof router }
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <MantineProvider colorSchemeManager={colorSchemeManager}>
      <QueryClientProvider client={queryClient}><RouterProvider router={router} /></QueryClientProvider>
    </MantineProvider>
  </StrictMode>,
)
