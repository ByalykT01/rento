import { EmptyState } from './PageState'
import { Alert, Button, Textarea, Container, Paper, Stack, Title, Text } from '@mantine/core'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useSearch } from '@tanstack/react-router'
import { useEffect, useMemo, useRef, useState, type SubmitEvent } from 'react'
import { api, isSuccess } from './api'
import type { components } from './api.generated'

type Session = components['schemas']['Session']
type Conversation = components['schemas']['InboxConversation']
type Message = components['schemas']['ConversationMessage']
type Inbox = components['schemas']['Inbox']
type OutgoingMessage = { id: string; body: string }

const inboxKey = ['inbox']

export function MessagesPage() {
  const { conversation: conversationId } = useSearch({ from: '/messages' })
  const inbox = useQuery<Inbox | null>({
    queryKey: inboxKey,
    gcTime: 0,
    retry: false,
    refetchInterval: query => query.state.data === null ? false : 5000,
    queryFn: async ({ signal }) => {
      const response = await api.inbox(signal)
      if (response.status === 401 || response.status === 403) return null
      if (!isSuccess(response.status)) throw new Error('Could not load your conversations.')
      return response.data
    },
  })
  const selected = inbox.data?.conversations.find(conversation => conversation.id === conversationId)

  return (
    <Container className="page-content" px={0} size="52rem">
      <Stack gap="lg">
        <Title order={1}>Messages</Title>
        {inbox.isPending && <Text role="status">Loading conversations…</Text>}
        {inbox.isError && <Alert color="red">Could not load your conversations.</Alert>}
        {inbox.data === null && <a href="/login">Sign in to see messages</a>}
        {inbox.isSuccess && inbox.data && <>
          {inbox.data.conversations.length === 0 && <EmptyState>You have no conversations yet.</EmptyState>}
          {inbox.data.conversations.length > 0 && <Paper component="nav" withBorder p="md" aria-label="Conversations"><Stack component="ul" gap="sm" p={0} m={0} style={{ listStyle: 'none' }}>
            {inbox.data.conversations.map(conversation => (
              <li key={conversation.id}>
                <Link to="/messages" search={{ conversation: conversation.id }}
                  aria-current={conversation.id === conversationId ? 'page' : undefined}>
                  {conversation.listingTitle} · {conversation.contact}{conversation.hasUnread && ' · Unread'}
                </Link>
              </li>
            ))}
          </Stack></Paper>}
          {conversationId && !selected && !inbox.isFetching && <Text>Conversation unavailable.</Text>}
          {selected && <Thread key={`${inbox.data.session.username}:${selected.id}`}
            conversation={selected} session={inbox.data.session} />}
        </>}
      </Stack>
    </Container>
  )
}

function Thread({ conversation, session }: { conversation: Conversation; session: Session }) {
  const client = useQueryClient()
  const key = useMemo(() => ['messages', session.username, conversation.id], [session.username, conversation.id])
  const [draft, setDraft] = useState('')
  const [connected, setConnected] = useState(false)
  const [olderMessages, setOlderMessages] = useState<Message[]>([])
  const attempt = useRef<OutgoingMessage | null>(null)
  const history = useQuery({
    queryKey: key,
    gcTime: 0,
    // A failed forward page leaves the previously displayed history intact.
    retry: 1,
    refetchInterval: connected ? 30_000 : 3000,
    queryFn: async ({ signal }) => {
      const cached = client.getQueryData<Message[]>(key)
      if (!cached) {
        const response = await api.messages(conversation.id, { before: 0 }, signal)
        if (!isSuccess(response.status)) throw new Error('Could not load messages.')
        return response.data
      }

      const added: Message[] = []
      const lastSeen = cached.at(-1)?.sequence ?? 0
      let page: Message[]
      do {
        const response = await api.messages(conversation.id, { after: added.at(-1)?.sequence ?? lastSeen }, signal)
        if (!isSuccess(response.status)) throw new Error('Could not refresh messages.')
        page = response.data
        added.push(...page)
      } while (page.length === 50)
      return added.length ? [...cached, ...added] : cached
    },
  })
  const oldest = olderMessages[0] ?? history.data?.[0]
  const older = useMutation({
    mutationFn: async (before: number) => {
      const response = await api.messages(conversation.id, { before })
      if (!isSuccess(response.status)) throw new Error('Could not load older messages.')
      return response.data
    },
    onSuccess: page => setOlderMessages(messages => [...page, ...messages]),
  })
  useEffect(() => {
    const stream = new EventSource(api.conversationEventsUrl(conversation.id))
    const refresh = () => {
      const filter = { queryKey: key, exact: true }
      // An in-flight history read may have started before this message committed.
      void client.cancelQueries(filter).then(() => {
        if (stream.readyState !== EventSource.CLOSED) return client.invalidateQueries(filter)
      })
    }
    stream.onopen = () => {
      setConnected(true)
      refresh()
    }
    stream.onerror = () => setConnected(false)
    stream.addEventListener('messages-changed', refresh)
    return () => stream.close()
  }, [client, conversation.id, key])
  const markRead = useMutation({
    mutationFn: async (sequence: number) => {
      const response = await api.markConversationRead(conversation.id, sequence, session)
      if (!isSuccess(response.status)) throw new Error('Could not mark messages as read.')
    },
    onSuccess: () => client.invalidateQueries({ queryKey: inboxKey }),
  })
  const latest = history.data?.at(-1)?.sequence
  const send = useMutation({
    mutationFn: async (message: OutgoingMessage) => {
      const response = await api.sendMessage(conversation.id, message.id, { body: message.body }, session)
        .catch(() => { throw new Error('Could not confirm delivery. Try sending again.') })
      if (response.status === 401 || response.status === 403) throw new Error('Sign in again to send messages.')
      if (response.status === 400) throw new Error('Enter a message of 1 to 2000 characters.')
      if (!isSuccess(response.status)) throw new Error('Could not confirm delivery. Try sending again.')
    },
    onSuccess: async () => {
      setDraft('')
      attempt.current = null
      await client.invalidateQueries({ queryKey: key })
    },
  })

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!draft.trim() || send.isPending) return
    const message = attempt.current?.body === draft ? attempt.current : { id: crypto.randomUUID(), body: draft }
    attempt.current = message
    send.mutate(message)
  }

  return (
    <Stack component="section" gap="md">
      <Title order={2}>{conversation.listingTitle} · {conversation.contact}</Title>
      {history.isPending && <Text role="status">Loading messages…</Text>}
      {history.isError && <Alert color="red">Could not refresh messages.</Alert>}
      {history.data?.length === 0 && <Text>No messages yet.</Text>}
      {oldest && oldest.sequence > 1 && <Button variant="default" loading={older.isPending}
        onClick={() => older.mutate(oldest.sequence)}>Load older messages</Button>}
      {older.isError && <Alert color="red">Could not load older messages.</Alert>}
      {!!history.data?.length && <Stack component="ol" aria-label="Message history" aria-live="polite" gap="sm" p={0} m={0} style={{ listStyle: 'none' }}>
        {[...olderMessages, ...history.data].map(message => (
          <Paper component="li" key={message.sequence} withBorder p="md" bg={message.own ? 'pine.0' : 'white'}>
            <strong>{message.own ? 'You' : conversation.contact}</strong>{' · '}
            <time dateTime={message.sentAt}>{new Date(message.sentAt).toLocaleString()}</time>
            <Text style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{message.body}</Text>
          </Paper>
        ))}
      </Stack>}
      {conversation.hasUnread && latest !== undefined && latest > conversation.readThrough &&
        <Button type="button" variant="default" loading={markRead.isPending}
          title="Includes messages on earlier pages" onClick={() => markRead.mutate(latest)}>Mark as read</Button>}
      {markRead.isError && <Alert color="red">Could not mark messages as read. Try again.</Alert>}
      <form onSubmit={submit}>
        <Stack gap="sm">
          <Textarea label="Message" value={draft} maxLength={2000}
            disabled={send.isPending} onChange={event => setDraft(event.currentTarget.value)} />
          <Button type="submit" disabled={!draft.trim()} loading={send.isPending}>Send message</Button>
          {send.isError && <Alert color="red">{send.error.message}</Alert>}
        </Stack>
      </form>
    </Stack>
  )
}
