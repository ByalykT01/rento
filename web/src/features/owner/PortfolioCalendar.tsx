import { Alert, Button, Group, Stack, Text, Title } from '@mantine/core'
import { Link, useNavigate } from '@tanstack/react-router'
import { useState } from 'react'
import { propertyDay } from '../../propertyDay'
import { BlockForm, BlockStatus, CalendarEntries, lastDay } from './Availability'
import { useCalendarChange, usePortfolioMonth, type ListingMonth } from './calendar'
import type { Session } from './listings'
import './portfolioCalendar.css'

const monthLabel = new Intl.DateTimeFormat('en-GB', { month: 'long', year: 'numeric', timeZone: 'UTC' })

function offsetMonth(month: string, offset: number) {
  const first = new Date(month + '-01')
  first.setUTCMonth(first.getUTCMonth() + offset)
  return first.toISOString().slice(0, 7)
}

export function PortfolioCalendar({ session, month }: { session: Session; month: string }) {
  const navigate = useNavigate({ from: '/owner' })
  const calendar = usePortfolioMonth(month, session)
  const today = propertyDay()
  const dayCount = Number(lastDay(month).slice(-2))
  const days = Array.from({ length: dayCount }, (_, index) => month + '-' + String(index + 1).padStart(2, '0'))

  function openMonth(next: string) {
    void navigate({ search: { month: next }, resetScroll: false })
  }

  return <Stack gap="lg" className="portfolio-calendar">
    <Group justify="space-between">
      <Title order={1}>Portfolio calendar</Title>
      <Link to="/owner" search={{}}>Back to listings</Link>
    </Group>
    <div className="month-tools">
      <Title order={2} aria-live="polite">{monthLabel.format(new Date(days[0]))}</Title>
      <Group gap="xs" role="group" aria-label="Calendar month">
        <Button size="sm" variant="default" disabled={month === '0001-01'}
          onClick={() => openMonth(offsetMonth(month, -1))}>Previous</Button>
        <Button size="sm" variant="default" onClick={() => openMonth(today.slice(0, 7))}>This month</Button>
        <Button size="sm" variant="default" disabled={month === '9999-12'}
          onClick={() => openMonth(offsetMonth(month, 1))}>Next</Button>
      </Group>
    </div>
    <div className="month-key">
      <span data-kind="CONFIRMED">Confirmed booking</span>
      <span data-kind="BLOCK">Manual block</span>
      <span data-kind="TEMPORARY">Temporarily unavailable</span>
    </div>
    <Text size="sm">Each square is one night. Checkout frees the night for another arrival. Temporary dates can change while a renter checks out.</Text>
    {calendar.isPending && <Text role="status">Loading availability…</Text>}
    {calendar.isError && <Alert color="red">Could not load the portfolio calendar.{' '}
      <Button variant="subtle" onClick={() => void calendar.refetch()}>Try again</Button>
    </Alert>}
    {calendar.isSuccess && (!calendar.data.length
      ? <Text>You have no listings yet.</Text>
      : <ul className="month-list">
          {calendar.data.map(row => <MonthRow key={month + row.listingId} listing={row} days={days}
            session={session} today={today} />)}
        </ul>)}
  </Stack>
}

function MonthRow({ listing, days, session, today }: {
  listing: ListingMonth; days: string[]; session: Session; today: string
}) {
  const [blocking, setBlocking] = useState(false)
  const change = useCalendarChange(listing.listingId, session)
  const { title, entries } = listing
  const heading = 'month-' + listing.listingId
  return <li aria-labelledby={heading}>
    <Group justify="space-between" gap="xs">
      <div>
        <span className="owner-status" data-status={listing.status}>{listing.status === 'DRAFT' ? 'Draft' : 'Published'}</span>
        <h3 id={heading}>{title}</h3>
      </div>
      <Button variant="default" size="sm" aria-expanded={blocking} disabled={change.isPending}
        onClick={() => { change.reset(); setBlocking(!blocking) }}>{blocking ? 'Close form' : 'Add block'}</Button>
    </Group>
    <div className="month-strip" aria-hidden="true">
      {days.map((day, index) => {
        const entry = entries.find(item => day >= item.checkIn && day < item.checkOut)
        return <span key={day} data-kind={entry?.kind} data-today={day === today || undefined}>
          {index % 5 === 0 && index < days.length - 1 ? index + 1 : null}
        </span>
      })}
    </div>
    {blocking && <BlockForm change={change} ready month={days[0].slice(0, 7)} />}
    <BlockStatus change={change} />
    {entries.length ? <CalendarEntries entries={entries} change={change} /> :
      <Text size="sm" c="var(--muted)">No unavailable nights this month.</Text>}
  </li>
}
