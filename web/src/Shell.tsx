import { Anchor, AppShell, Container, Group, Text } from '@mantine/core'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { Link, Outlet } from '@tanstack/react-router'
import { useState } from 'react'
import { Loading, PageError } from './PageState'
import { useSession } from './session'

export function Shell() {
  const session = useSession()
  if (session.isPending) return <Loading />
  if (session.isError) return <PageError />

  const { renter, owner } = session.data
  const guest = renter === 'signed-out' || owner === 'signed-out'
  const actor = renter || owner
  const username = actor && typeof actor === 'object' ? actor.username : null
  const role = renter ? 'renter' : 'owner'

  return (
    <AppShell mode="static" header={{ height: 'auto' }} className="app-shell" style={{ visibility: session.isFetching ? 'hidden' : 'visible' }}>
      <AppShell.Header className="site-header" h="auto" pos="static">
        <Container fluid className="site-container" px={0}>
          <Group className="site-bar" gap="lg">
            <Anchor component={Link} className="brand" to="/">Rento</Anchor>
            <Group component="nav" gap="lg" aria-label="Main">
              <Link to="/" activeOptions={{ exact: true }}>Browse rentals</Link>
              {renter && !guest && <Link to="/trips">Trips</Link>}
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
      <AppShell.Main>
        <Workspace key={JSON.stringify([role, username])} />
      </AppShell.Main>
    </AppShell>
  )
}

function Workspace() {
  const [client] = useState(() => new QueryClient())
  return <QueryClientProvider client={client}><Outlet /></QueryClientProvider>
}
