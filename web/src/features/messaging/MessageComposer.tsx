import { Alert, Button, Textarea } from '@mantine/core'
import { useIsMutating, useMutation } from '@tanstack/react-query'
import type { SubmitEvent } from 'react'
import { useDraft } from './drafts'
import { api, isAuthError, isSuccess } from '../../api'
import type { Session } from './inbox'

type Outgoing = { id: string; body: string }
type Props = { conversationId: string; session: Session; onSent: () => Promise<void> }

export function MessageComposer({ conversationId, session, onSent }: Props) {
  const draft = useDraft(conversationId)
  const mutationKey = ['send-message', session.username, conversationId]
  const sending = useIsMutating({ mutationKey }) > 0
  const send = useMutation({
    mutationKey,
    mutationFn: async (message: Outgoing) => {
      const response = await api.sendMessage(conversationId, message.id, { body: message.body }, session)
        .catch(() => { throw new Error('Could not confirm delivery. Try sending again.') })
      if (isAuthError(response.status)) throw new Error('Sign in again to send messages.')
      if (response.status === 400) throw new Error('Enter a message of 1 to 2000 characters.')
      if (!isSuccess(response.status)) throw new Error('Could not confirm delivery. Try sending again.')
    },
    onSuccess: (_, message) => {
      draft.acknowledge(message.id)
      return onSent()
    },
  })

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!draft.body.trim() || sending) return
    // An unconfirmed write may have succeeded. Replay the same command unless edited.
    const message = { id: draft.id ?? crypto.randomUUID(), body: draft.body }
    draft.save(message)
    send.mutate(message)
  }

  return (
    <form className="message-composer" onSubmit={submit}>
      {sending && <span role="status">Sending…</span>}
      {send.isError && <Alert color="red">{send.error.message}</Alert>}
      <div className="composer-row">
        <Textarea aria-label="Message" placeholder="Write a message…" autosize minRows={1} maxRows={4}
          value={draft.body} maxLength={2000} readOnly={sending}
          onChange={event => {
            if (send.isError) send.reset()
            draft.save({ body: event.currentTarget.value })
          }} />
        <Button type="submit" aria-label="Send message" disabled={!draft.body.trim()} loading={sending}>
          Send<span className="send-detail">&nbsp;message</span>
        </Button>
      </div>
    </form>
  )
}
