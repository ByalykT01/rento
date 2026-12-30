import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, isAuthError, isSuccess } from '../../api'
import { invalidateListing } from '../listing/listingQuery'
import { invalidateRentalSearch } from '../discovery/useRentalSearch'
import type { components } from '../../api.generated'
import type { Session } from './listings'

type Dates = components['schemas']['StayDates']
type Change = Dates | { remove: string }
export type ListingMonth = components['schemas']['ListingMonth']
export type CalendarEntry = ListingMonth['entries'][number]

const calendarKey = (session: Session) => ['owner-calendar', session.username] as const

export function usePortfolioMonth(month: string, session: Session) {
  return useQuery({
    queryKey: [...calendarKey(session), 'month', month],
    retry: false,
    gcTime: 0,
    refetchInterval: 30_000,
    queryFn: async ({ signal }) => {
      const response = await api.ownerCalendar(month, signal)
      if (!isSuccess(response.status)) throw new Error('Could not load the portfolio calendar.')
      return response.data
    },
  })
}

export function useCalendar(listingId: string, session: Session) {
  return useQuery({
    queryKey: [...calendarKey(session), 'listing', listingId],
    retry: false,
    queryFn: async ({ signal }) => {
      const [stays, blocks] = await Promise.all([
        api.confirmedStays(listingId, signal),
        api.calendarBlocks(listingId, signal),
      ])
      if (!isSuccess(stays.status) || !isSuccess(blocks.status)) throw new Error('Could not load availability.')
      const entries: CalendarEntry[] = [
        ...stays.data.map(stay => ({ ...stay, kind: 'CONFIRMED' as const })),
        ...blocks.data.map(({ id, ...dates }) => ({ ...dates, kind: 'BLOCK' as const, blockId: id })),
      ]
      return entries.sort((a, b) => a.checkIn.localeCompare(b.checkIn))
    },
  })
}

export function useCalendarChange(listingId: string, session: Session) {
  const client = useQueryClient()
  const refresh = () => client.invalidateQueries({ queryKey: calendarKey(session) })
  return useMutation({
    mutationFn: async (command: Change) => {
      if (!('remove' in command)) {
        if (!command.checkIn || !command.checkOut || command.checkIn >= command.checkOut) {
          throw new Error('Choose a checkout date after check-in.')
        }
      }
      const result = 'remove' in command
        ? await api.deleteCalendarBlock(listingId, command.remove, session)
        : await api.createCalendarBlock(listingId, command, session)
      if (result.status === 409 || result.status === 404) {
        await refresh()
        throw new Error(result.status === 409
          ? 'These dates are already unavailable. Choose another range.'
          : 'This block or listing is no longer available.')
      }
      if (result.status === 400) throw new Error('Check your dates and try again.')
      if (isAuthError(result.status)) throw new Error('Sign in again to make changes.')
      if (!isSuccess(result.status)) throw new Error('Could not update blocked dates.')
    },
    onSuccess: () => Promise.all([
      refresh(),
      invalidateRentalSearch(client),
      invalidateListing(client, listingId),
    ]),
  })
}
