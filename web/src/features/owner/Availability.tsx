import { Alert, Button, Text } from '@mantine/core'
import type { SubmitEvent } from 'react'
import { formatGrosz } from '../../stayFormatting'
import type { CalendarEntry, useCalendarChange } from './calendar'

type Change = ReturnType<typeof useCalendarChange>
const day = new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeZone: 'UTC' })

export function BlockForm({ change, ready, month }: { change: Change; ready: boolean; month?: string }) {
  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!ready || change.isPending) return
    const form = event.currentTarget
    const fields = new FormData(form)
    change.mutate({ checkIn: String(fields.get('checkIn')), checkOut: String(fields.get('checkOut')) },
      { onSuccess: () => form.reset() })
  }

  return (
    <form className="block-form" onSubmit={submit} onChange={() => !change.isPending && change.reset()}>
      <label>Check-in<input name="checkIn" type="date" min="0001-01-01" max={month ? lastDay(month) : '9999-12-31'}
        defaultValue={month && month + '-01'} required disabled={change.isPending} /></label>
      <label>Checkout<input name="checkOut" type="date" min={month ? month + '-02' : '0001-01-01'} max="9999-12-31"
        required disabled={change.isPending} /></label>
      <Button type="submit" disabled={!ready || change.isPending}>Block dates</Button>
    </form>
  )
}

export function BlockStatus({ change }: { change: Change }) {
  return <>
    {change.isError && <Alert color="red">{change.error.message}</Alert>}
    {change.isSuccess && <Text role="status">{'remove' in change.variables ? 'Block removed.' : 'Dates blocked.'}</Text>}
  </>
}

export function lastDay(month: string) {
  const end = new Date(month + '-01')
  end.setUTCMonth(end.getUTCMonth() + 1, 0)
  return end.toISOString().slice(0, 10)
}

export function CalendarEntries({ entries, change }: { entries: CalendarEntry[]; change: Change }) {
  return <ul className="calendar-entries">
    {entries.map(item => (
      <li key={item.checkIn} data-kind={item.kind}>
        <strong>{item.kind === 'BLOCK' ? 'Manual block' : item.kind === 'CONFIRMED'
          ? 'Confirmed booking' : 'Temporarily unavailable'}</strong>
        <span>
          {item.kind === 'CONFIRMED' && 'Arrival '}{day.format(new Date(item.checkIn))} –{' '}
          {item.kind === 'CONFIRMED' && 'departure '}{day.format(new Date(item.checkOut))}
        </span>
        {item.kind === 'BLOCK' && <Button variant="subtle" color="red" c="red.9" size="sm" disabled={change.isPending}
          aria-label={'Remove block from ' + item.checkIn + ' to ' + item.checkOut}
          onClick={() => change.mutate({ remove: item.blockId })}>Remove</Button>}
        {item.kind === 'CONFIRMED' && <span>{formatGrosz(item.totalGrosz)}</span>}
      </li>
    ))}
  </ul>
}
