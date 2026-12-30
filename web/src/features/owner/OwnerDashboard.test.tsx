// @vitest-environment jsdom
import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryHistory, createRouter, RouterProvider } from '@tanstack/react-router'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api } from '../../api'
import { router } from '../../router'
import { sessionClient } from '../../session'
import { renderWithProviders } from '../../test/render'
import { response } from '../../test/response'
import type { Listing } from './listings'

const session = { username: 'Ola', csrfHeader: 'X-CSRF', csrfToken: 'test-token' }
const draft: Listing = { id: 'a', revision: 0, title: 'Garden flat', status: 'DRAFT', privateLocation: null }
const published: Listing = {
  ...draft, id: 'b', title: 'Riverside loft', status: 'PUBLISHED', longitude: 21, latitude: 52,
}

beforeEach(() => {
  sessionClient.setQueryData(['session'], { owner: session, renter: null })
})

afterEach(() => {
  cleanup()
  sessionClient.clear()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function openOwnerRoute(path = '/owner') {
  const history = createMemoryHistory({ initialEntries: [path] })
  const testRouter = createRouter({ routeTree: router.routeTree, history })
  renderWithProviders(<RouterProvider router={testRouter} />)
}

async function openPortfolio(...rows: Listing[]) {
  vi.spyOn(api, 'ownerListings').mockResolvedValue(response(rows))
  openOwnerRoute()
  await screen.findByText(rows[0]?.title ?? 'You have no listings yet.')
  return userEvent.setup()
}

function button(name: string | RegExp) {
  return screen.getByRole('button', { name })
}

const rate = { id: 'winter', startsOn: '2035-01-01', endsOn: '2035-02-01', nightlyRateGrosz: 32050 }
const sheet = { revision: 0, baseRateGrosz: 25000, rates: [rate] }

async function openRates() {
  vi.spyOn(api, 'listingRates').mockResolvedValue(response(sheet))
  const user = await openPortfolio(published)
  await user.click(button('Manage rates'))
  await screen.findByText(/Base rate/)
  return user
}

it('retains the proposed price and blocks resubmission when another editor changes the listing', async () => {
  const user = await openRates()
  const save = vi.spyOn(api, 'setListingRate').mockResolvedValue(
    response({ type: 'https://github.com/ByalykT01/rento#listing-changed', status: 409 }, 409))
  await user.click(button('Edit rate from ' + rate.startsOn))
  const price = screen.getByLabelText('Nightly rate (PLN)') as HTMLInputElement
  await user.clear(price)
  await user.type(price, '330.25')
  vi.mocked(api.ownerListings).mockResolvedValue(response([{ ...published, revision: 1 }]))
  vi.mocked(api.listingRates).mockResolvedValue(response({ ...sheet, revision: 1 }))
  await user.click(button('Save rate'))

  await screen.findByText(/Review the current rates/)
  expect(save).toHaveBeenCalledWith(published.id, rate.id, {
    startsOn: rate.startsOn, endsOn: rate.endsOn, expectedRevision: 0, nightlyRatePln: 330.25,
  }, session)
  expect(price.value).toBe('330.25')
  expect(button('Save rate').hasAttribute('disabled')).toBe(true)
})

it('removes a rate only after confirmation and refreshes the schedule', async () => {
  const user = await openRates()
  const remove = vi.spyOn(api, 'removeListingRate').mockResolvedValue(response(undefined, 204))
  await user.click(button('Remove rate from ' + rate.startsOn))
  expect(remove).not.toHaveBeenCalled()
  vi.mocked(api.ownerListings).mockResolvedValue(response([{ ...published, revision: 1 }]))
  vi.mocked(api.listingRates).mockResolvedValue(response({ ...sheet, revision: 1, rates: [] }))
  await user.click(button('Confirm removal'))
  await screen.findByText('Rate removed.')
  expect(remove).toHaveBeenCalledWith(published.id, rate.id, 0, session)
  expect(screen.queryByText(/2035-01-01/)).toBeNull()
  expect(button('Add rate').hasAttribute('disabled')).toBe(false)
})

it('returns focus to the opener when the draft editor closes', async () => {
  const user = await openPortfolio()
  const opener = button('New draft')
  await user.click(opener)
  await user.click(button('Close draft editor'))
  await waitFor(() => expect(document.activeElement).toBe(opener))
})

it('filters by publication status and title together and can reset an empty result', async () => {
  const user = await openPortfolio(draft, published)
  await user.click(button(/Published 1/))
  expect(screen.queryByText(draft.title)).toBeNull()
  await user.type(screen.getByRole('searchbox'), 'garden')
  await user.click(button('Clear filters'))
  expect(screen.getAllByRole('listitem')).toHaveLength(2)
})

it('saves a title-only draft but requires a pin to publish it', async () => {
  vi.spyOn(api, 'createListing').mockResolvedValue(response(draft, 201))
  const user = await openPortfolio()
  await user.click(button('New draft'))
  await user.type(screen.getByRole('textbox', { name: /Title/ }), draft.title)
  await user.click(button('Save draft'))

  await screen.findByText('Add a map location to publish.')
  expect(button('Publish').hasAttribute('disabled')).toBe(true)
})

it('reapplies a local title to the latest rate and private location only after review', async () => {
  const oldPin = { address: 'Garden 1', longitude: 21, latitude: 52 }
  const newPin = { address: 'River 2', longitude: 21.1, latitude: 52.1 }
  const latest = { ...draft, revision: 1, nightlyRatePln: 300, privateLocation: newPin }
  const user = await openPortfolio({ ...draft, nightlyRatePln: 250, privateLocation: oldPin })
  await user.click(button('Edit draft'))
  await user.type(screen.getByLabelText(/Title/), ' by the park')
  vi.mocked(api.ownerListings).mockResolvedValue(response([latest]))
  const edit = vi.spyOn(api, 'editListing')
    .mockResolvedValueOnce(response({ type: 'https://github.com/ByalykT01/rento#listing-changed', status: 409 }, 409))
    .mockResolvedValueOnce(response({ ...latest, revision: 2, title: 'Garden flat by the park' }))

  await user.click(button('Save draft'))
  await user.click(await screen.findByRole('button', { name: 'Review my changes' }))
  expect(edit).toHaveBeenCalledOnce()
  await user.click(button('Save draft'))
  expect(edit).toHaveBeenLastCalledWith(draft.id, expect.objectContaining({
    title: 'Garden flat by the park', nightlyRatePln: 300, expectedRevision: 1,
    privateLocation: newPin, longitude: null, latitude: null,
  }), session)
})

it('keeps exact coordinates private and preserves edits when a booking prevents an address change', async () => {
  const edit = vi.spyOn(api, 'editListing').mockResolvedValue(response(draft, 409))
  const user = await openPortfolio({ ...draft, longitude: 21, latitude: 52 })
  await user.click(button('Edit draft'))
  await user.click(screen.getByRole('radio', { name: 'Private address' }))
  await user.type(screen.getByRole('textbox', { name: /Private address/ }), '11 Garden Street')
  await user.type(screen.getByLabelText(/Exact longitude/), '21.04')
  await user.type(screen.getByLabelText(/Exact latitude/), '52.06')
  await user.click(button('Save draft'))

  await screen.findByText(/active booking or hold/)
  expect(edit).toHaveBeenCalledWith(draft.id, expect.objectContaining({
    longitude: null, latitude: null,
    privateLocation: { address: '11 Garden Street', longitude: 21.04, latitude: 52.06 },
  }), session)
  expect(screen.getByDisplayValue('11 Garden Street')).toBeTruthy()
})

it('keeps published photos read-only until the listing returns to drafts', async () => {
  vi.spyOn(api, 'setPublication').mockResolvedValue(response({ ...published, status: 'DRAFT' } as Listing))
  vi.spyOn(api, 'ownerPhotos').mockResolvedValue(response([{ id: 'p', width: 1200, height: 900 }]))
  const user = await openPortfolio(published)
  await user.click(button('Manage photos'))
  await screen.findByAltText('Photo 1')
  expect(screen.queryByRole('button', { name: /Remove photo/ })).toBeNull()
  await user.click(button('Unpublish'))
  await screen.findByRole('button', { name: 'Remove photo 1' })
  expect(button('Edit draft')).toBeTruthy()
})

async function uploadPhoto(user: ReturnType<typeof userEvent.setup>) {
  await screen.findByText('No photos yet.')
  const input = screen.getByRole('region', { name: 'Manage listing photos' })
    .querySelector<HTMLInputElement>('input[type=file]')!
  await user.upload(input, new File(['image'], 'studio.png', { type: 'image/png' }))
  await user.click(button('Upload photo'))
}

it('retries an unconfirmed photo upload with the same identifier', async () => {
  vi.spyOn(api, 'ownerPhotos').mockResolvedValue(response([]))
  const upload = vi.spyOn(api, 'uploadListingPhoto')
    .mockRejectedValueOnce(new Error('Connection interrupted'))
    .mockResolvedValueOnce(response({ id: 'p', width: 640, height: 480 }))
  const user = await openPortfolio(draft)
  await user.click(button('Manage photos'))
  await uploadPhoto(user)
  await screen.findByText(/Could not confirm the upload/)
  await user.click(button('Upload photo'))
  await waitFor(() => expect(upload).toHaveBeenCalledTimes(2))
  expect(upload.mock.calls[1][1]).toBe(upload.mock.calls[0][1])
})

it('does not request the portfolio for a signed-in renter', async () => {
  sessionClient.setQueryData(['session'], { renter: session, owner: null })
  const request = vi.spyOn(api, 'ownerListings')
  openOwnerRoute()
  await screen.findByText('Owner tools are unavailable.')
  expect(request).not.toHaveBeenCalled()
})

function chooseDates(checkIn: string, checkOut: string) {
  fireEvent.change(screen.getByLabelText('Check-in'), { target: { value: checkIn } })
  fireEvent.change(screen.getByLabelText('Checkout'), { target: { value: checkOut } })
}

const monthRow = { listingId: published.id, title: published.title, status: published.status }

it('opens a shared month with one read and only offers removal for manual blocks', async () => {
  const read = vi.spyOn(api, 'ownerCalendar').mockResolvedValue(response([{ ...monthRow, entries: [
    { kind: 'CONFIRMED', checkIn: '2032-01-30', checkOut: '2032-02-01', currency: 'PLN', totalGrosz: 60000 },
    { kind: 'TEMPORARY', checkIn: '2032-02-01', checkOut: '2032-02-03' },
    { kind: 'BLOCK', blockId: 'manual', checkIn: '2032-02-29', checkOut: '2032-03-01' },
  ] }]))
  const individual = vi.spyOn(api, 'confirmedStays')
  const user = userEvent.setup()
  openOwnerRoute('/owner?month=2032-02')
  const row = within(await screen.findByRole('listitem', { name: published.title }))
  expect(row.getByText(/departure 1 Feb 2032/)).toBeTruthy()
  expect(row.getByText('Temporarily unavailable')).toBeTruthy()
  expect(row.getAllByRole('button', { name: /Remove/ })).toHaveLength(1)
  expect(read).toHaveBeenCalledTimes(1)
  expect(individual).not.toHaveBeenCalled()
  await user.click(row.getByRole('button', { name: 'Add block' }))
  expect(row.getByLabelText('Check-in').getAttribute('max')).toBe('2032-02-29')
})

it('aborts the old month and retries only the selected month after a failed read', async () => {
  const read = vi.spyOn(api, 'ownerCalendar')
    .mockImplementationOnce(() => new Promise(() => {}))
    .mockRejectedValueOnce(new Error('Offline'))
    .mockResolvedValue(response([{ ...monthRow, entries: [] }]))
  const user = userEvent.setup()
  openOwnerRoute('/owner?month=2031-12')
  await screen.findByText('Loading availability…')
  await user.click(button('Next'))
  await user.click(await screen.findByRole('button', { name: 'Try again' }))
  await screen.findByText('No unavailable nights this month.')
  expect(read.mock.calls.map(([month]) => month)).toEqual(['2031-12', '2032-01', '2032-01'])
  expect(read.mock.calls[0][1].aborted).toBe(true)
})

it('refreshes the month after a block without requesting each listing calendar', async () => {
  const block = { id: 'm', checkIn: '2030-07-14', checkOut: '2030-07-16' }
  const read = vi.spyOn(api, 'ownerCalendar').mockResolvedValue(response([{ ...monthRow, entries: [] }]))
  vi.spyOn(api, 'createCalendarBlock').mockImplementation(async () => {
    read.mockResolvedValue(response([{ ...monthRow, entries: [{ kind: 'BLOCK', blockId: block.id, ...block }] }]))
    return response(block, 201)
  })
  const user = userEvent.setup()
  openOwnerRoute('/owner?month=2030-07')
  await user.click(await screen.findByRole('button', { name: 'Add block' }))
  chooseDates(block.checkIn, block.checkOut)
  await user.click(button('Block dates'))
  await screen.findByRole('button', { name: /Remove block from 2030-07-14/ })
  expect(read).toHaveBeenCalledTimes(2)
})

it('protects confirmed nights and lets the owner block and release the following nights', async () => {
  const stay = { checkIn: '2030-07-12', checkOut: '2030-07-15', currency: 'PLN' as const, totalGrosz: 60000 }
  const block = { id: 'manual', checkIn: stay.checkOut, checkOut: '2030-07-18' }
  vi.spyOn(api, 'confirmedStays').mockResolvedValue(response([stay]))
  const blocks = vi.spyOn(api, 'calendarBlocks').mockResolvedValue(response([]))
  const add = vi.spyOn(api, 'createCalendarBlock').mockResolvedValueOnce(response(block, 409)).mockImplementation(async () => {
    blocks.mockResolvedValue(response([block]))
    return response(block, 201)
  })
  const remove = vi.spyOn(api, 'deleteCalendarBlock').mockImplementation(async () => {
    blocks.mockResolvedValue(response([]))
    return response(undefined, 204)
  })
  const user = await openPortfolio(published)
  await user.click(button('Manage calendar'))
  await screen.findByText('Confirmed booking')
  chooseDates('2030-07-14', block.checkOut)
  await user.click(button('Block dates'))
  await screen.findByText(/already unavailable/)
  expect(add).toHaveBeenCalledWith(published.id, { checkIn: '2030-07-14', checkOut: block.checkOut }, session)
  chooseDates(block.checkIn, block.checkOut)
  await user.click(button('Block dates'))
  await user.click(await screen.findByRole('button', { name: /Remove block/ }))
  await screen.findByText('Block removed.')
  expect(remove).toHaveBeenCalledWith(published.id, block.id, session)
  expect(screen.getByText('Confirmed booking')).toBeTruthy()
})

it('lets the server accept dates released since the calendar loaded', async () => {
  const block = { id: 'manual', checkIn: '2030-07-14', checkOut: '2030-07-16' }
  vi.spyOn(api, 'confirmedStays').mockResolvedValue(response([]))
  vi.spyOn(api, 'calendarBlocks').mockResolvedValue(response([block]))
  vi.spyOn(api, 'createCalendarBlock').mockResolvedValue(response(block, 201))
  const user = await openPortfolio(published)
  await user.click(button('Manage calendar'))
  await screen.findByText('Manual block')
  chooseDates(block.checkIn, block.checkOut)
  await user.click(button('Block dates'))
  await screen.findByText('Dates blocked.')
})

it('refreshes availability after a server conflict and keeps the selected dates', async () => {
  vi.spyOn(api, 'confirmedStays').mockResolvedValue(response([]))
  const blocks = vi.spyOn(api, 'calendarBlocks').mockResolvedValue(response([]))
  const block = { id: 'manual', checkIn: '2030-08-03', checkOut: '2030-08-05' }
  vi.spyOn(api, 'createCalendarBlock').mockImplementation(async () => {
    blocks.mockResolvedValue(response([block]))
    return response(block, 409)
  })
  const user = await openPortfolio(published)
  await user.click(button('Manage calendar'))
  await screen.findByText('No manual blocks or confirmed bookings.')
  chooseDates(block.checkIn, block.checkOut)
  await user.click(button('Block dates'))
  await screen.findByText(/already unavailable/)
  expect(screen.getByText('Manual block')).toBeTruthy()
  expect((screen.getByLabelText('Check-in') as HTMLInputElement).value).toBe(block.checkIn)
})

it('keeps publication and editing locked when filters remount a pending listing', async () => {
  let finish!: () => void
  const pending = new Promise<void>(resolve => { finish = resolve })
  vi.spyOn(api, 'setPublication').mockReturnValue(pending.then(() => response(published)))
  const user = await openPortfolio({ ...published, status: 'DRAFT' })
  await user.click(button('Publish'))
  await user.click(button(/Published 0/))
  await user.click(button(/All 1/))
  for (const action of ['Manage photos', 'Edit draft', 'Publish']) {
    expect(button(action).hasAttribute('disabled')).toBe(true)
  }
  finish()
  await screen.findByRole('button', { name: 'Unpublish' })
  await waitFor(() => expect(button('Manage photos').hasAttribute('disabled')).toBe(false))
})

it('waits for the photo upload to finish before allowing publication', async () => {
  const photo = { id: 'preview', width: 640, height: 480 }
  let finish!: () => void
  const pending = new Promise<void>(resolve => { finish = resolve })
  vi.spyOn(api, 'ownerPhotos').mockResolvedValue(response([]))
  vi.spyOn(api, 'uploadListingPhoto').mockReturnValue(pending.then(() => response(photo)))
  const user = await openPortfolio({ ...draft, longitude: 0, latitude: 0 })
  await user.click(button('Manage photos'))
  await uploadPhoto(user)
  expect(button('Publish').hasAttribute('disabled')).toBe(true)
  finish()
  await waitFor(() => expect(button('Publish').hasAttribute('disabled')).toBe(false))
})
