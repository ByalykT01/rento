import { Alert, Button } from '@mantine/core'
import { Link } from '@tanstack/react-router'
import { useMarkRead, type Conversation, type Session } from './inbox'
import { MessageComposer } from './MessageComposer'
import { MessageHistory } from './MessageHistory'
import { useMessageHistory } from './useMessageHistory'

export function Thread({ conversation, session }: { conversation: Conversation; session: Session }) {
  const history = useMessageHistory(conversation.id, session.username)
  const markRead = useMarkRead(conversation.id, session)
  const latest = history.messages.at(-1)?.sequence

  return (
    <section className="message-thread" aria-labelledby="thread-title">
      <header>
        <Link className="back-to-inbox" to="/messages" search={{}}>All conversations</Link>
        <div className="thread-heading">
          <div>
            <h2 id="thread-title">{conversation.contact}</h2>
            <Link to="/listings/$id" params={{ id: conversation.listingId }} search={{}}>
              {conversation.listingTitle}
            </Link>
          </div>
          {conversation.hasUnread && latest !== undefined && latest > conversation.readThrough &&
            <Button type="button" size="sm" variant="light" loading={markRead.isPending}
              title="Includes messages on earlier pages" onClick={() => markRead.mutate(latest)}>Mark as read</Button>}
        </div>
        {history.reconnecting && <span role="status">Reconnecting… Checking for new messages.</span>}
        {markRead.isError && <Alert color="red">Could not mark messages as read. Try again.</Alert>}
      </header>
      <MessageHistory history={history} contact={conversation.contact} />
      <MessageComposer conversationId={conversation.id} session={session} onSent={history.refresh} />
    </section>
  )
}
