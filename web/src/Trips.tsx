import { ActiveHolds } from './ActiveHolds'
import { EmptyState } from './PageState'
import { useRenterSession } from './session'

export function Trips() {
  const renter = useRenterSession()
  return (
    <main className="trips">
      <h1>Trips</h1>
      {renter === 'signed-out' ? <EmptyState><a href="/login">Sign in to see your trips</a></EmptyState>
        : renter ? <ActiveHolds session={renter} />
          : <EmptyState>Trips are available to renters.</EmptyState>}
    </main>
  )
}
