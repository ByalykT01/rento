import { Alert, Button, Title } from '@mantine/core'
import { Link, useSearch } from '@tanstack/react-router'
import { useInbox, type Conversation } from './inbox'
import { InboxDrafts } from './drafts'
import { Thread } from './Thread'
import './messages.css'

export function MessagesPage() {
  const { conversation: id } = useSearch({ from: '/messages' })
  const inbox = useInbox()
  const conversations = inbox.data?.conversations ?? []
  const selected = conversations.find(item => item.id === id)

  return (
    <div className="page-content messages-page">
      <Title order={1}>Messages</Title>
      {inbox.isPending && <p role="status">Loading conversations…</p>}
      {inbox.isError && <Alert color="red">Could not refresh conversations.{' '}
        <Button variant="subtle" color="red" onClick={() => void inbox.refetch()}>Try again</Button>
      </Alert>}
      {inbox.data === null && <a href="/login">Sign in to see messages</a>}
      {inbox.data && !conversations.length && <p>You have no conversations yet.</p>}
      {inbox.data && !!conversations.length && (
        <div className="message-workspace" data-thread-open={!!selected}>
          <ConversationList conversations={conversations} selectedId={id} />
          <InboxDrafts key={inbox.data.session.username}>
            {selected
              ? <Thread key={selected.id} conversation={selected} session={inbox.data.session} />
              : <p className="message-selection">{id ? 'Conversation unavailable.' : 'Select a conversation to view messages.'}</p>}
          </InboxDrafts>
        </div>
      )}
    </div>
  )
}

function ConversationList({ conversations, selectedId }: { conversations: Conversation[]; selectedId?: string }) {
  return (
    <nav aria-label="Conversations" className="conversation-list">
      <h2>Conversations</h2>
      <ul>
        {conversations.map(item => (
          <li key={item.id}>
            <Link to="/messages" search={{ conversation: item.id }}
              aria-current={item.id === selectedId ? 'page' : undefined}>
              <span className="contact-initial" aria-hidden="true">{Array.from(item.contact)[0]?.toUpperCase()}</span>
              <span className="conversation-summary">
                <strong>{item.listingTitle}</strong>
                <span>{item.contact}{item.hasUnread && <span className="unread-label"> · Unread</span>}</span>
              </span>
            </Link>
          </li>
        ))}
      </ul>
    </nav>
  )
}
