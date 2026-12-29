import { Container, Stack, Title } from '@mantine/core'
import { useSearch } from '@tanstack/react-router'
import { ActiveHolds } from './ActiveHolds'
import { EmptyState } from '../../PageState'
import { useRenterSession } from '../../session'

export function Trips() {
  const { hold } = useSearch({ from: '/trips' })
  const renter = useRenterSession()
  return (
    <Container className="page-content trips" px={0} size="52rem">
      <Stack gap="lg">
        <Title order={1}>Trips</Title>
        {renter === 'signed-out' ? <EmptyState><a href="/login">Sign in to see your trips</a></EmptyState>
          : renter ? <ActiveHolds session={renter} selectedHold={hold} />
            : <EmptyState>Trips are available to renters.</EmptyState>}
      </Stack>
    </Container>
  )
}
