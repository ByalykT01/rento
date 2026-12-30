import { Alert, Button, Stack, Text, Title } from '@mantine/core'
import { BlockForm, BlockStatus, CalendarEntries } from './Availability'
import { useCalendar, useCalendarChange } from './calendar'
import type { Session } from './listings'

export function ListingCalendar({ session, listingId }: { session: Session; listingId: string }) {
  const calendar = useCalendar(listingId, session)
  const change = useCalendarChange(listingId, session)
  return (
    <Stack component="section" className="owner-panel" gap="sm" aria-label="Listing calendar">
      <Title order={3}>Availability</Title>
      <Text size="sm">Block nights from check-in up to checkout. Other guests can arrive on the checkout date.</Text>
      {calendar.isPending && <Text role="status">Loading availability…</Text>}
      {calendar.isError && <Alert color="red">
        Could not load availability. <Button variant="subtle" onClick={() => void calendar.refetch()}>Try again</Button>
      </Alert>}
      <BlockForm change={change} ready={calendar.isSuccess} />
      <BlockStatus change={change} />
      {calendar.isSuccess && (!calendar.data.length
        ? <Text>No manual blocks or confirmed bookings.</Text>
        : <CalendarEntries entries={calendar.data} change={change} />)}
    </Stack>
  )
}
