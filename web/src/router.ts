import { discoverySearch } from './features/discovery/discoverySearch'
import { listingSearch } from './features/listing/listingSearch'
import { createRootRoute, createRoute, createRouter, lazyRouteComponent } from '@tanstack/react-router'
import { Shell } from './Shell'
import { Loading, PageError } from './PageState'

function pageTitle(title: string) {
  return () => ({ meta: [{ title: title + ' · Rento' }] })
}

const rootRoute = createRootRoute({ component: Shell })
const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  head: pageTitle('Browse rentals'),
  validateSearch: discoverySearch,
  component: lazyRouteComponent(() => import('./features/discovery/Home'), 'Home'),
})
const detailsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/listings/$id',
  head: pageTitle('Rental details'),
  validateSearch: listingSearch,
  component: lazyRouteComponent(() => import('./features/listing/ListingDetails'), 'ListingPage'),
})
const ownerRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/owner',
  validateSearch: ({ month }: Record<string, unknown>): { month?: string } => ({
    month: typeof month === 'string' && /^(?!0000)\d{4}-(0[1-9]|1[0-2])$/.test(month) ? month : undefined,
  }),
  head: ({ match }) => pageTitle(match.search.month ? 'Portfolio calendar' : 'Your listings')(),
  component: lazyRouteComponent(() => import('./features/owner/OwnerDashboard'), 'OwnerDashboard'),
})
const messagesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/messages',
  head: pageTitle('Messages'),
  validateSearch: (search: Record<string, unknown>): { conversation?: string } => ({
    conversation: typeof search.conversation === 'string' ? search.conversation : undefined,
  }),
  component: lazyRouteComponent(() => import('./features/messaging/MessagesPage'), 'MessagesPage'),
})
const tripsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/trips',
  head: pageTitle('Trips'),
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
