import { Alert, Button, SimpleGrid, TextInput } from '@mantine/core'
import { useState, type SubmitEvent } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { StayDateInput } from '../../StayDateInput'
import { propertyDay } from '../../propertyDay'
import { validStayDates } from '../../stayDates'
import { budgetField, parseBudget, type DiscoverySearch, type StayFilters } from './discoverySearch'

type Props = { applied: DiscoverySearch; onApply: () => void; onRepeat: () => void }

function sameFilters(a: StayFilters, b: StayFilters) {
  return a.checkIn === b.checkIn && a.checkOut === b.checkOut &&
    a.minGuests === b.minGuests && a.maxTotalGrosz === b.maxTotalGrosz
}

function fields(filters: StayFilters) {
  return {
    checkIn: filters.checkIn ?? '',
    checkOut: filters.checkOut ?? '',
    guests: filters.minGuests?.toString() ?? '',
    budget: budgetField(filters.maxTotalGrosz),
  }
}

export function StaySearch({ applied, onApply, onRepeat }: Props) {
  const navigate = useNavigate({ from: '/' })
  const [previous, setPrevious] = useState(applied)
  const [draft, setDraft] = useState(() => fields(applied))
  const [error, setError] = useState<'dates' | 'budget' | null>(null)

  // A shared search replaces the form. Panning the map must preserve unfinished edits.
  if (!sameFilters(previous, applied)) {
    setPrevious(applied)
    setDraft(fields(applied))
    setError(null)
  }

  const dates = validStayDates(draft.checkIn, draft.checkOut)

  function edit(changes: Partial<typeof draft>) {
    setError(null)
    setDraft({ ...draft, ...changes })
  }

  function apply(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if ((draft.checkIn || draft.checkOut) && !dates) {
      setError('dates')
      return
    }
    const filters: StayFilters = { ...dates }
    if (draft.guests) filters.minGuests = Number(draft.guests)
    if (dates && draft.budget.trim()) {
      const total = parseBudget(draft.budget.trim())
      if (!total) {
        setError('budget')
        return
      }
      filters.maxTotalGrosz = total
    }

    setError(null)
    onApply()
    if (sameFilters(applied, filters)) onRepeat()
    else void navigate({ search: { ...filters, area: applied.area }, replace: true, resetScroll: false })
  }

  function clearDates() {
    edit({ checkIn: '', checkOut: '', budget: '' })
    void navigate({ search: { area: applied.area, minGuests: applied.minGuests }, replace: true, resetScroll: false })
  }

  return (
    <form aria-label="Rental filters" onSubmit={apply}>
      <SimpleGrid cols={2} spacing="sm" className="discovery-dates">
        <StayDateInput name="checkIn" label="Check-in" minDate={propertyDay()} withAsterisk={false}
          value={draft.checkIn || null} onChange={value => edit({ checkIn: value ?? '' })} />
        <StayDateInput name="checkOut" label="Checkout" withAsterisk={false}
          value={draft.checkOut || null} onChange={value => edit({ checkOut: value ?? '' })} />
        <TextInput name="minGuests" label="Guests" type="number" min={1} max={2147483647}
          inputMode="numeric" placeholder="Any" value={draft.guests}
          onChange={event => edit({ guests: event.currentTarget.value })} />
        <TextInput name="budget" label="Max total (PLN)" inputMode="decimal" disabled={!dates}
          placeholder={dates ? 'Any budget' : 'Add dates first'} value={draft.budget}
          aria-invalid={error === 'budget'} aria-describedby={error === 'budget' ? 'filter-error' : undefined}
          onChange={event => edit({ budget: event.currentTarget.value })} />
        <Button type="submit">Search rentals</Button>
        <Button variant="default" type="button" onClick={clearDates}>Clear dates</Button>
        {error && <Alert id="filter-error" color="red" className="discovery-date-error">{error === 'dates'
          ? 'Choose check-in today or later in Warsaw and a later checkout date.'
          : 'Enter a positive stay budget with at most two decimal places.'}</Alert>}
      </SimpleGrid>
    </form>
  )
}
