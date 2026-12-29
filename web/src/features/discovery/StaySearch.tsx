import { Alert, Button, SimpleGrid } from '@mantine/core'
import { StayDateInput } from '../../StayDateInput'
import { useState, type SubmitEvent } from 'react'
import { useNavigate, useSearch } from '@tanstack/react-router'
import { propertyDay } from '../../propertyDay'
import { validStayDates } from '../../stayDates'

type Props = { onApply: () => void; onRepeat: () => void }

export function StaySearch({ onApply, onRepeat }: Props) {
  const navigate = useNavigate({ from: '/' })
  const applied = useSearch({ from: '/' })
  const [checkIn, setCheckIn] = useState<string | null>(applied.checkIn ?? null)
  const [checkOut, setCheckOut] = useState<string | null>(applied.checkOut ?? null)
  const [dateError, setDateError] = useState(false)

  function applyDates(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    const dates = validStayDates(checkIn ?? undefined, checkOut ?? undefined)
    if (!dates) {
      setDateError(true)
      return
    }
    setDateError(false)
    onApply()
    if (applied.checkIn === checkIn && applied.checkOut === checkOut) {
      onRepeat()
    } else {
      void navigate({ search: previous => ({ ...previous, ...dates }), replace: true, resetScroll: false })
    }
  }

  function clearDates() {
    setCheckIn(null)
    setCheckOut(null)
    void navigate({ search: { area: applied.area }, replace: true, resetScroll: false })
    setDateError(false)
  }

  return (
    <form aria-label="Stay dates" onSubmit={applyDates} onReset={clearDates}>
      <SimpleGrid cols={2} spacing="sm" className="discovery-dates">
        <StayDateInput name="checkIn" label="Check-in" minDate={propertyDay()}
          value={checkIn} onChange={setCheckIn} />
        <StayDateInput name="checkOut" label="Checkout"
          value={checkOut} onChange={setCheckOut} />
        <Button type="submit">Search dates</Button>
        <Button variant="default" type="reset">Clear dates</Button>
        {dateError && <Alert color="red" className="discovery-date-error">Choose check-in today or later in Warsaw and a later checkout date.</Alert>}
      </SimpleGrid>
    </form>
  )
}
