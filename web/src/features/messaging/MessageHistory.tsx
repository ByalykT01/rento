import { Alert, Button } from '@mantine/core'
import { useLayoutEffect, useRef } from 'react'
import type { useMessageHistory } from './useMessageHistory'

const timestamp = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })
type Props = { history: ReturnType<typeof useMessageHistory>; contact: string }

export function MessageHistory({ history, contact }: Props) {
  const viewport = useRef<HTMLDivElement>(null)
  const previous = useRef<{ first: number; height: number } | null>(null)
  const followLatest = useRef(true)
  const { messages } = history
  const first = messages[0]?.sequence

  useLayoutEffect(() => {
    const area = viewport.current
    if (!area || first === undefined) return
    const before = previous.current
    if (before && first < before.first) {
      // Keep the first visible message in place when earlier pages are prepended.
      area.scrollTop += area.scrollHeight - before.height
    } else if (followLatest.current || messages.at(-1)?.own) {
      area.scrollTop = area.scrollHeight
    }
    previous.current = { first, height: area.scrollHeight }
  }, [first, messages])

  return (
    <div className="message-scroll" role="region" aria-label="Conversation messages" tabIndex={0}
      ref={viewport} onScroll={event => {
        const area = event.currentTarget
        followLatest.current = area.scrollHeight - area.scrollTop - area.clientHeight < 48
      }}>
      {history.loading && <p role="status">Loading messages…</p>}
      {history.failed && <Alert color="red">Could not refresh messages.{' '}
        <Button variant="subtle" color="red" onClick={() => void history.refresh()}>Try again</Button>
      </Alert>}
      {!history.loading && !history.failed && !messages.length && <p>No messages yet. Send the first message below.</p>}
      {first > 1 && <Button variant="default" size="sm" loading={history.loadingOlder}
        onClick={history.loadOlder}>Load older messages</Button>}
      {history.olderFailed && <Alert color="red">Could not load older messages. Try again.</Alert>}
      {!!messages.length && <ol aria-label="Message history" aria-live="polite">
        {messages.map(message => (
          <li key={message.sequence} className={message.own ? 'outgoing' : 'incoming'}>
            <div>
              <strong>{message.own ? 'You' : contact}</strong>
              <time dateTime={message.sentAt}>{timestamp.format(new Date(message.sentAt))}</time>
            </div>
            <p>{message.body}</p>
          </li>
        ))}
      </ol>}
    </div>
  )
}
