import { discoverySearch, readArea, type DiscoverySearch } from './features/discovery/discoverySearch'
import { createRootRoute, createRoute, createRouter, lazyRouteComponent } from '@tanstack/react-router'
import { Shell } from './Shell'
import { Loading, PageError } from './PageState'

const rootRoute = createRootRoute({ component: Shell })
const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  validateSearch: discoverySearch,
  component: lazyRouteComponent(() => import('./features/discovery/Home'), 'Home'),
})
const detailsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/listings/$id',
  validateSearch: (search: Record<string, unknown>): DiscoverySearch & { fromDiscovery?: boolean } => ({
    fromDiscovery: search.fromDiscovery === true || undefined,
    area: readArea(search.area),
    checkIn: typeof search.checkIn === 'string' ? search.checkIn : undefined,
    checkOut: typeof search.checkOut === 'string' ? search.checkOut : undefined,
  }),
  component: lazyRouteComponent(() => import('./features/listing/ListingDetails'), 'ListingPage'),
})
const ownerRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/owner',
  component: lazyRouteComponent(() => import('./features/owner/OwnerDashboard'), 'OwnerDashboard'),
})
const messagesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/messages',
  validateSearch: (search: Record<string, unknown>): { conversation?: string } => ({
    conversation: typeof search.conversation === 'string' ? search.conversation : undefined,
  }),
  component: lazyRouteComponent(() => import('./features/messaging/MessagesPage'), 'MessagesPage'),
})
const tripsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/trips',
  validateSearch: (search: Record<string, unknown>): { hold?: string } => ({
    hold: typeof search.hold === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(search.hold)
      ? search.hold.toLowerCase() : undefined,
  }),
  component: lazyRouteComponent(() => import('./features/trips/Trips'), 'Trips'),
})
export const router = createRouter({
  routeTree: rootRoute.addChildren([indexRoute, detailsRoute, ownerRoute, messagesRoute, tripsRoute]),
  defaultPendingComponent: Loading,
  defaultErrorComponent: PageError,
  scrollRestoration: true,
})
declare module '@tanstack/react-router' {
  interface Register { router: typeof router }
}
