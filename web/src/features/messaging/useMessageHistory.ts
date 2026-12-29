import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api'
import { readBefore, refreshHistory, type Message } from './history'

export function useMessageHistory(id: string, username: string) {
  const client = useQueryClient()
  const key = useMemo(() => ['messages', username, id], [username, id])
  const [connection, setConnection] = useState<'connecting' | 'open' | 'retrying'>('connecting')
  const [previous, setPrevious] = useState<Message[]>([])
  const history = useQuery({
    queryKey: key,
    gcTime: 0,
    retry: 1,
    refetchInterval: connection === 'open' ? 30_000 : 3000,
    queryFn: ({ signal }) => refreshHistory(id, client.getQueryData<Message[]>(key), signal),
  })
  const older = useMutation({
    mutationFn: (before: number) => readBefore(id, before),
    onSuccess: page => setPrevious(messages => [...page, ...messages]),
  })

  const pending = useRef<Promise<void> | null>(null)
  const queued = useRef(false)
  const refresh = useCallback(() => {
    if (pending.current) {
      queued.current = true
      return pending.current
    }
    const filter = { queryKey: key, exact: true }
    // Join an active read and catch up once more for events received during it.
    async function catchUp() {
      let needsFollowUp = client.isFetching(filter) > 0
      do {
        queued.current = false
        await client.refetchQueries({ ...filter, type: 'active' }, { cancelRefetch: false })
        if (needsFollowUp) queued.current = true
        needsFollowUp = false
      } while (queued.current)
    }
    pending.current = catchUp().finally(() => { pending.current = null })
    return pending.current
  }, [client, key])

  useEffect(() => {
    const stream = new EventSource(api.conversationEventsUrl(id))
    stream.onopen = () => {
      setConnection('open')
      void refresh()
    }
    stream.onerror = () => setConnection('retrying')
    stream.addEventListener('messages-changed', refresh)
    return () => {
      stream.removeEventListener('messages-changed', refresh)
      stream.close()
    }
  }, [id, refresh])

  const messages = useMemo(() => previous.concat(history.data ?? []), [previous, history.data])
  return {
    messages, refresh, reconnecting: connection === 'retrying',
    loading: history.isPending,
    failed: history.isError,
    loadingOlder: older.isPending,
    olderFailed: older.isError,
    loadOlder: () => older.mutate(messages[0].sequence),
  }
}
