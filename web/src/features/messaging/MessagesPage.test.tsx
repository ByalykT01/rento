// @vitest-environment jsdom
import { act, cleanup, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryHistory, createRouter, RouterProvider } from '@tanstack/react-router'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api } from '../../api'
import { router } from '../../router'
import { sessionClient } from '../../session'
import { renderWithProviders } from '../../test/render'
import { response } from '../../test/response'

const session = { username: 'Ola', csrfHeader: 'X-CSRF', csrfToken: 'test-token' }
const first = { id: 'one', listingId: '1', listingTitle: 'Garden flat', contact: 'Ania', hasUnread: true, readThrough: 0 }
const second = { ...first, id: 'two', listingId: '2', listingTitle: 'River view', contact: 'Jan', hasUnread: false }
const message = { sequence: 1, body: 'Can I arrive at six?', own: false, sentAt: '2026-12-01T10:00:00Z' }

class TestStream extends EventTarget {
  static current: TestStream
  onopen?: () => void
  onerror?: () => void
  close = vi.fn()
  constructor() {
    super()
    TestStream.current = this
  }
}

beforeEach(() => {
  vi.stubGlobal('EventSource', TestStream)
  sessionClient.setQueryData(['session'], { renter: session, owner: null })
  vi.spyOn(api, 'inbox').mockResolvedValue(response({ session, conversations: [first, second] }))
  vi.spyOn(api, 'messages').mockResolvedValue(response([message]))
})

afterEach(() => {
  cleanup()
  sessionClient.clear()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function openPage(url: string) {
  const history = createMemoryHistory({ initialEntries: [url] })
  const testRouter = createRouter({ routeTree: router.routeTree, history })
  renderWithProviders(<RouterProvider router={testRouter} />)
  return userEvent.setup()
}

async function openThread() {
  const user = openPage('/messages?conversation=one')
  await screen.findByText(message.body)
  return user
}

it('keeps the draft and reuses the command id only for an unchanged retry', async () => {
  const send = vi.spyOn(api, 'sendMessage').mockRejectedValue(new Error('Lost acknowledgement'))
  const user = await openThread()
  const draft = screen.getByRole('textbox', { name: 'Message' })
  const submit = screen.getByRole('button', { name: 'Send message' })
  await user.type(draft, 'Yes')
  await user.click(submit)
  await screen.findByText(/Could not confirm delivery/)
  await user.click(screen.getByRole('link', { name: /River view/ }))
  await user.click(screen.getByRole('link', { name: /Garden flat/ }))
  const retry = screen.getByRole('button', { name: 'Send message' })
  await user.click(retry)
  await user.type(screen.getByRole('textbox'), '!')
  await user.click(retry)
  const ids = send.mock.calls.map(([, id]) => id)
  expect(ids).toHaveLength(3)
  expect(ids[1]).toBe(ids[0])
  expect(ids[2]).not.toBe(ids[0])
  expect(send.mock.calls[2][2]).toEqual({ body: 'Yes!' })
})

it('closes the old stream and isolates the draft when switching conversations', async () => {
  const user = await openThread()
  const stream = TestStream.current
  await user.type(screen.getByRole('textbox'), 'Private draft')
  await user.click(screen.getByRole('link', { name: /River view/ }))
  await screen.findByRole('heading', { name: 'Jan' })
  expect(stream.close).toHaveBeenCalledOnce()
  expect(screen.queryByDisplayValue('Private draft')).toBeNull()
  await user.click(screen.getByRole('link', { name: /Garden flat/ }))
  await screen.findByDisplayValue('Private draft')
})

it('finishes a paged read and catches up once after a burst of notifications', async () => {
  await openThread()
  const page = Array.from({ length: 50 }, (_, i) => ({ ...message, sequence: i + 2, body: 'Reply ' + i }))
  const last = { ...message, sequence: 52, body: 'Final reply' }
  const reads = vi.mocked(api.messages)
  let finish!: () => void
  const pending = new Promise<void>(resolve => { finish = resolve })
  reads.mockImplementation(async (_, params) => {
    if (params?.after === 1) return response(page)
    if (params?.after === 51 && reads.mock.calls.length === 3) {
      await pending
      return response([])
    }
    return response([last])
  })
  const notify = () => TestStream.current.dispatchEvent(new Event('messages-changed'))
  act(notify)
  await waitFor(() => expect(reads).toHaveBeenLastCalledWith('one', { after: 51 }, expect.any(AbortSignal)))
  await act(async () => { notify(); notify() })
  finish()
  await screen.findByText(last.body)
  expect(screen.getAllByText('Reply 0')).toHaveLength(1)
  expect(reads.mock.calls.slice(1).map(([, params]) => params?.after)).toEqual([1, 51, 51])
})

it('reconciles from the last sequence when the stream reconnects without a hint', async () => {
  await openThread()
  act(() => TestStream.current.onerror?.())
  await screen.findByText(/Reconnecting/)
  vi.mocked(api.messages).mockResolvedValue(response([{ ...message, sequence: 2, body: 'Six works.' }]))
  act(() => TestStream.current.onopen?.())
  await screen.findByText('Six works.')
  expect(api.messages).toHaveBeenLastCalledWith('one', { after: 1 }, expect.any(AbortSignal))
  expect(screen.getAllByText(message.body)).toHaveLength(1)
})

it('removes private history and closes the stream when the inbox session expires', async () => {
  const user = await openThread()
  const stream = TestStream.current
  vi.mocked(api.inbox).mockResolvedValue(response({ session, conversations: [] }, 401))
  vi.spyOn(api, 'markConversationRead').mockResolvedValue(response(undefined, 204))
  await user.click(screen.getByRole('button', { name: 'Mark as read' }))
  await screen.findByText('Sign in to see messages')
  expect(screen.queryByText(message.body)).toBeNull()
  await waitFor(() => expect(stream.close).toHaveBeenCalledOnce())
})

it('opens the conversation returned by the listing and clears a confirmed draft', async () => {
  vi.spyOn(api, 'holds').mockResolvedValue(response([]))
  vi.spyOn(api, 'listing').mockResolvedValue(response({
    id: '1', title: first.listingTitle, ownerContactAvailable: true, description: null, maxGuests: 2, photos: [],
  }))
  vi.spyOn(api, 'openConversation').mockResolvedValue(response(first))
  const reply = { ...message, body: 'Yes, see you then.', sequence: 2, own: true }
  vi.spyOn(api, 'sendMessage').mockImplementation(async () => {
    vi.mocked(api.messages).mockResolvedValue(response([reply]))
    return response(reply)
  })

  const user = openPage('/listings/1')
  await user.click(await screen.findByRole('button', { name: 'Contact owner' }))
  await screen.findByText(message.body)
  const draft = screen.getByRole('textbox', { name: 'Message' })
  await user.type(draft, reply.body)
  await user.click(screen.getByRole('button', { name: 'Send message' }))
  await screen.findByText(reply.body, { selector: 'p' })
  expect(api.sendMessage).toHaveBeenCalledWith(first.id, expect.any(String), { body: reply.body }, session)
  expect(screen.getByDisplayValue('')).toBe(draft)
})

it('drops private drafts when a refreshed inbox belongs to another account', async () => {
  const user = await openThread()
  await user.type(screen.getByRole('textbox'), 'Only for Ola')
  vi.mocked(api.inbox).mockResolvedValue(response({
    session: { ...session, username: 'Ania' },
    conversations: [{ ...first, contact: 'Ola', hasUnread: false }],
  }))
  vi.spyOn(api, 'markConversationRead').mockResolvedValue(response(undefined, 204))

  await user.click(screen.getByRole('button', { name: 'Mark as read' }))
  await screen.findByRole('heading', { name: 'Ola' })
  expect(screen.queryByDisplayValue('Only for Ola')).toBeNull()
})
