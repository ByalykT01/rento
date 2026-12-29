import { afterEach, expect, it, vi } from 'vitest'
import { api } from '../../api'
import { response } from '../../test/response'
import { refreshHistory, type Message } from './history'

function page(start: number, length: number): Message[] {
  return Array.from({ length }, (_, i) => ({
    sequence: start + i, body: 'Hello', own: false, sentAt: '2026-12-01T10:00:00Z',
  }))
}

afterEach(() => vi.restoreAllMocks())

it('opens at the latest page and catches up from its last sequence across a page boundary', async () => {
  const read = vi.spyOn(api, 'messages')
    .mockResolvedValueOnce(response(page(51, 50)))
    .mockResolvedValueOnce(response(page(101, 50)))
    .mockResolvedValueOnce(response(page(151, 2)))
  const signal = new AbortController().signal
  const recent = await refreshHistory('thread', undefined, signal)
  const updated = await refreshHistory('thread', recent, signal)

  expect(read.mock.calls.map(([, cursor]) => cursor)).toEqual([{ before: 0 }, { after: 100 }, { after: 150 }])
  expect(updated).toEqual(page(51, 102))
})

it('leaves the cached cursor intact when a later page fails', async () => {
  const cached = page(1, 1)
  vi.spyOn(api, 'messages')
    .mockResolvedValueOnce(response(page(2, 50)))
    .mockResolvedValueOnce(response([], 503))
  await expect(refreshHistory('thread', cached, new AbortController().signal)).rejects.toThrow()
  expect(cached).toEqual(page(1, 1))
})

it('stops a broken cursor from requesting the same page forever', async () => {
  vi.spyOn(api, 'messages').mockResolvedValueOnce(response(page(1, 50)))
  await expect(refreshHistory('thread', page(1, 50), new AbortController().signal))
    .rejects.toThrow('did not advance')
})
