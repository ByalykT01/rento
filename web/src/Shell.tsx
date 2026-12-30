import { Anchor, AppShell, Container, Group, Text } from '@mantine/core'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { HeadContent, Link, Outlet, useNavigate, useRouterState } from '@tanstack/react-router'
import { useDidUpdate } from '@mantine/hooks'
import { useEffect, useState } from 'react'
import { Loading, PageError } from './PageState'
import { useSession } from './session'
import { takeCheckout } from './features/trips/checkoutReturn'
import { takeReservation } from './features/listing/reservationReturn'

export function Shell() {
  return <><HeadContent /><SessionShell /></>
}

function SessionShell() {
  const session = useSession()
  const navigate = useNavigate()
  const path = useRouterState({ select: state => state.resolvedLocation?.pathname ?? state.location.pathname })
  useDidUpdate(() => document.getElementById('main-content')?.focus({ preventScroll: true }), [path])
  const renterSession = session.data?.renter
  const ownerSession = session.data?.owner
  useEffect(() => {
    if ((!renterSession || typeof renterSession !== 'object') && (!ownerSession || typeof ownerSession !== 'object')) return
    const pending = takeReservation()
    if (renterSession && typeof renterSession === 'object') {
      const checkout = takeCheckout(renterSession.username)
      const returningToTrips = window.location.pathname === '/trips' && !new URLSearchParams(window.location.search).has('hold')
      if (checkout && (returningToTrips || window.location.pathname === '/')) {
        void navigate({ to: '/trips', search: { hold: checkout }, replace: true })
        return
      }
    }
    if (pending && renterSession && typeof renterSession === 'object' && window.location.pathname === '/') {
      void navigate({ to: '/listings/$id', params: { id: pending.listingId },
        search: pending.search, replace: true })
    }
  }, [renterSession, ownerSession, navigate])
  if (session.isPending) return <Loading />
  if (session.isError) return <PageError />

  const { renter, owner } = session.data
  const guest = renter === 'signed-out' || owner === 'signed-out'
  const actor = renter || owner
  const username = actor && typeof actor === 'object' ? actor.username : null
  const role = renter ? 'renter' : 'owner'

  return (
    <AppShell mode="static" header={{ height: 'auto' }} className="app-shell" style={{ visibility: session.isFetching ? 'hidden' : 'visible' }}>
      <a className="skip-link" href="#main-content">Skip to main content</a>
      <AppShell.Header className="site-header" h="auto" pos="static">
        <Container fluid className="site-container" px={0}>
          <Group className="site-bar" gap="lg">
            <Anchor component={Link} className="brand" to="/">Rento</Anchor>
            <Group component="nav" gap="lg" aria-label="Main">
              <Link to="/" activeOptions={{ exact: true }}>Browse rentals</Link>
              {renter && !guest && <Link to="/trips" search={{}}>Trips</Link>}
              {owner && <Link to="/owner">{guest ? 'Owner dashboard' : 'Listings'}</Link>}
              {username && <Link to="/messages" search={{}}>Messages</Link>}
            </Group>
            <Group className="account" gap="md">
              {username && <><Text size="sm">Signed in as {username}</Text><Anchor href="/logout">Sign out</Anchor></>}
              {guest && <Anchor href="/login">Sign in as {renter ? 'a renter' : 'an owner'}</Anchor>}
            </Group>
          </Group>
        </Container>
      </AppShell.Header>
      <AppShell.Main id="main-content" tabIndex={-1}>
        <Workspace key={JSON.stringify([role, username])} />
      </AppShell.Main>
    </AppShell>
  )
}

function Workspace() {
  const [client] = useState(() => new QueryClient())
  return <QueryClientProvider client={client}><Outlet /></QueryClientProvider>
}
