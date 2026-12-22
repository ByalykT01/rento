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
    <div style={{ visibility: session.isFetching ? 'hidden' : 'visible' }}>
      <header className="site-header">
        <div className="site-bar">
          <Link className="brand" to="/">Rento</Link>
          <nav aria-label="Main">
            <Link to="/" activeOptions={{ exact: true }}>Browse rentals</Link>
            {renter && !guest && <Link to="/trips">Trips</Link>}
            {owner && <Link to="/owner">{guest ? 'Owner dashboard' : 'Listings'}</Link>}
            {username && <Link to="/messages" search={{}}>Messages</Link>}
          </nav>
          <div className="account">
            {username && <><span>Signed in as {username}</span><a href="/logout">Sign out</a></>}
            {guest && <a href="/login">Sign in as {renter ? 'a renter' : 'an owner'}</a>}
          </div>
        </div>
      </header>
      <Workspace key={JSON.stringify([role, username])} />
    </div>
  )
}

function Workspace() {
  const [client] = useState(() => new QueryClient())
  return <QueryClientProvider client={client}><Outlet /></QueryClientProvider>
}
