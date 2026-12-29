import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, isAuthError, isSuccess } from '../../api'
import type { components } from '../../api.generated'

export type Session = components['schemas']['Session']
export type Conversation = components['schemas']['InboxConversation']
export const inboxKey = ['inbox'] as const

export function useInbox() {
  return useQuery<components['schemas']['Inbox'] | null>({
    queryKey: inboxKey,
    gcTime: 0,
    retry: false,
    refetchInterval: query => query.state.data === null ? false : 5000,
    queryFn: async ({ signal }) => {
      const response = await api.inbox(signal)
      if (isAuthError(response.status)) return null
      if (!isSuccess(response.status)) throw new Error('Could not load your conversations.')
      return response.data
    },
  })
}

export function useMarkRead(id: string, session: Session) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async (sequence: number) => {
      const response = await api.markConversationRead(id, sequence, session)
      if (!isSuccess(response.status)) throw new Error('Could not mark messages as read.')
    },
    onSuccess: () => client.invalidateQueries({ queryKey: inboxKey }),
  })
}
