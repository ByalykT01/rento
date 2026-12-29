import { api, isSuccess } from '../../api'
import type { components } from '../../api.generated'

export type Message = components['schemas']['ConversationMessage']
const pageSize = 50

export async function readBefore(id: string, before: number, signal?: AbortSignal) {
  const response = await api.messages(id, { before }, signal)
  if (!isSuccess(response.status)) throw new Error('Could not load messages.')
  return response.data
}

// Publish a catch-up only when every page has arrived. A cancelled read never
// moves the cursor past messages that the user has not received.
export async function refreshHistory(id: string, cached: Message[] | undefined, signal: AbortSignal) {
  if (!cached) return readBefore(id, 0, signal)
  const added: Message[] = []
  let after = cached.at(-1)?.sequence ?? 0
  while (true) {
    const response = await api.messages(id, { after }, signal)
    if (!isSuccess(response.status)) throw new Error('Could not refresh messages.')
    const page = response.data
    added.push(...page)
    if (page.length < pageSize) return added.length ? [...cached, ...added] : cached
    const next = page[page.length - 1].sequence
    if (next <= after) throw new Error('Message history did not advance.')
    after = next
  }
}
