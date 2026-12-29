import { Alert, Button, Stack, Text, Title } from '@mantine/core'
import type { SubmitEvent } from 'react'
import { formatGrosz } from '../../stayFormatting'
import { useCalendar } from './calendar'
import type { Session } from './listings'

const day = new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeZone: 'UTC' })

export function ListingCalendar({ session, listingId }: { session: Session; listingId: string }) {
  const { calendar, change } = useCalendar(listingId, session)

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!calendar.isSuccess || change.isPending) return
    const form = event.currentTarget
    const fields = new FormData(form)
    change.mutate({ checkIn: String(fields.get('checkIn')), checkOut: String(fields.get('checkOut')) },
      { onSuccess: () => form.reset() })
  }

  return (
    <Stack component="section" className="owner-panel" gap="sm" aria-label="Listing calendar">
      <Title order={3}>Availability</Title>
      <Text size="sm">Block nights from check-in up to checkout. Other guests can arrive on the checkout date.</Text>
      {calendar.isPending && <Text role="status">Loading availability…</Text>}
      {calendar.isError && <Alert color="red">
        Could not load availability. <Button variant="subtle" onClick={() => void calendar.refetch()}>Try again</Button>
      </Alert>}
      <form className="block-form" onSubmit={submit} onChange={() => !change.isPending && change.reset()}>
        <label>Check-in<input name="checkIn" type="date" min="0001-01-01" max="9999-12-31" required disabled={change.isPending} /></label>
        <label>Checkout<input name="checkOut" type="date" min="0001-01-01" max="9999-12-31" required disabled={change.isPending} /></label>
        <Button type="submit" disabled={!calendar.isSuccess || change.isPending}>Block dates</Button>
      </form>
      {change.isError && <Alert color="red">{change.error.message}</Alert>}
      {change.isSuccess && <Text role="status">{'remove' in change.variables ? 'Block removed.' : 'Dates blocked.'}</Text>}
      {calendar.isSuccess && !calendar.data.length && <Text>No manual blocks or confirmed bookings.</Text>}
      {calendar.isSuccess && !!calendar.data.length && (
        <ul className="calendar-entries">
          {calendar.data.map(item => (
            <li key={'id' in item ? item.id : item.checkIn}>
              <strong>{'id' in item ? 'Manual block' : 'Confirmed booking'}</strong>
              <span>{day.format(new Date(item.checkIn))} – {day.format(new Date(item.checkOut))}</span>
              {'id' in item
                ? <Button variant="subtle" color="red" size="sm" disabled={change.isPending}
                    aria-label={'Remove block from ' + item.checkIn + ' to ' + item.checkOut}
                    onClick={() => change.mutate({ remove: item.id })}>Remove</Button>
                : <span>{formatGrosz(item.totalGrosz)}</span>}
            </li>
          ))}
        </ul>
      )}
    </Stack>
  )
}
