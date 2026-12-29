import { Alert, Button, Text } from '@mantine/core'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import { api, isSuccess } from '../../api'
import { useRenterSession, type RenterSession } from '../../session'
import { inboxKey } from './inbox'

export function ContactOwner({ listingId }: { listingId: string }) {
  const renter = useRenterSession()
  const navigate = useNavigate()
  const client = useQueryClient()
  const open = useMutation({
    mutationFn: async (renter: RenterSession) => {
      const response = await api.openConversation(listingId, renter)
      if (response.status === 401 || response.status === 403) throw new Error('Sign in again to contact the owner.')
      if (!isSuccess(response.status)) throw new Error('Could not contact the owner for this listing.')
      return response.data
    },
    onSuccess: async conversation => {
      await client.invalidateQueries({ queryKey: inboxKey })
      await navigate({ to: '/messages', search: { conversation: conversation.id } })
    },
  })

  if (renter === 'signed-out') return <Text><a href="/login">Sign in to contact the owner</a></Text>
  if (!renter) return null
  return (
    <>
      <Button loading={open.isPending} onClick={() => open.mutate(renter)}>Contact owner</Button>
      {open.isError && <Alert color="red">{open.error.message}</Alert>}
    </>
  )
}
