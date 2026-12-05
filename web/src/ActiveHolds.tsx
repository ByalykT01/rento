import { useQuery } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'

export type Hold = { quoteId: string; unitId: string; checkIn: string; checkOut: string; expiresAt: string; currency: string; totalGrosz: number }

export function ActiveHolds({ username }: { username: string }) {
  const holds = useQuery({
    queryKey: ['active-holds', username],
    queryFn: async ({ signal }): Promise<Hold[]> => {
      const response = await fetch('/api/renter/holds', { signal })
      if (!response.ok) throw new Error('Could not load your holds.')
      return response.json()
    },
    refetchInterval: query => {
      const first = query.state.data?.[0]
      return first ? Math.max(1000, Date.parse(first.expiresAt) - Date.now()) : false
    },
  })
  if (holds.isError) return <p role="alert">Could not load your holds.</p>
  if (!holds.data?.length) return null
  return <section><h2>Your active holds</h2><ul>{holds.data.map(hold => (
    <li key={hold.quoteId}>
      <Link to="/listings/$id" params={{ id: hold.unitId }} search={{ checkIn: hold.checkIn, checkOut: hold.checkOut }}>
        {hold.checkIn} to {hold.checkOut}
      </Link>
      {' · '}{new Intl.NumberFormat('en', { style: 'currency', currency: hold.currency }).format(hold.totalGrosz / 100)}
      {' · Held until '}{new Date(hold.expiresAt).toLocaleTimeString()}
    </li>
  ))}</ul></section>
}
