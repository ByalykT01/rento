import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, isAuthError, isSuccess } from '../../api'
import { invalidateListing } from '../listing/listingQuery'
import { invalidateRentalSearch } from '../discovery/useRentalSearch'
import type { components } from '../../api.generated'
import type { Session } from './listings'

type Dates = components['schemas']['StayDates']
type Change = Dates | { remove: string }

export function useCalendar(listingId: string, session: Session) {
  const client = useQueryClient()
  const key = ['owner-calendar', session.username, listingId]
  const calendar = useQuery({
    queryKey: key,
    retry: false,
    queryFn: async ({ signal }) => {
      const [stays, blocks] = await Promise.all([
        api.confirmedStays(listingId, signal),
        api.calendarBlocks(listingId, signal),
      ])
      if (!isSuccess(stays.status) || !isSuccess(blocks.status)) throw new Error('Could not load availability.')
      return [...stays.data, ...blocks.data].sort((a, b) => a.checkIn.localeCompare(b.checkIn))
    },
  })
  const change = useMutation({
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
        await client.invalidateQueries({ queryKey: key })
        throw new Error(result.status === 409
          ? 'These dates are already unavailable. Choose another range.'
          : 'This block or listing is no longer available.')
      }
      if (result.status === 400) throw new Error('Check your dates and try again.')
      if (isAuthError(result.status)) throw new Error('Sign in again to make changes.')
      if (!isSuccess(result.status)) throw new Error('Could not update blocked dates.')
    },
    onSuccess: () => Promise.all([
      client.invalidateQueries({ queryKey: key }),
      invalidateRentalSearch(client),
      invalidateListing(client, listingId),
    ]),
  })

  return { calendar, change }
}
