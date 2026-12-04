import { useState, type FormEvent } from 'react'
import { skipToken, useQuery } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'

export type StayEstimateProps = {
  id: string
  checkIn?: string
  checkOut?: string
}

type Estimate = {
  currency: 'PLN'
  nights: number
  nightlyRateGrosz: number
  totalGrosz: number
}

const pln = new Intl.NumberFormat('en', { style: 'currency', currency: 'PLN' })

function formatGrosz(grosz: number) {
  const fraction = grosz % 100
  return pln.formatToParts((grosz - fraction) / 100)
    .map(part => part.type === 'fraction' ? String(fraction).padStart(2, '0') : part.value)
    .join('')
}

export function StayEstimate({ id, checkIn, checkOut }: StayEstimateProps) {
  const navigate = useNavigate({ from: '/listings/$id' })
  const [formState, setFormState] = useState<'applied' | 'editing' | 'invalid'>('applied')
  const estimate = useQuery({
    queryKey: ['listing', id, 'stay-estimate', checkIn, checkOut],
    gcTime: 0,
    queryFn: checkIn && checkOut ? async ({ signal }): Promise<Estimate | string> => {
      const params = new URLSearchParams({ checkIn, checkOut })
      const response = await fetch(`/api/listings/${encodeURIComponent(id)}/stay-estimate?${params}`, { signal })
      if (response.status === 400) return 'Choose a valid check-in date and a later checkout date.'
      if (response.status === 404) return 'Rental unavailable.'
      if (response.status === 409) return 'This rental is unavailable for those dates.'
      if (response.status === 422) return 'Price unavailable.'
      if (!response.ok) throw new Error('Could not load the stay estimate')
      return response.json()
    } : skipToken,
  })

  function applyDates(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const nextCheckIn = String(fields.get('checkIn'))
    const nextCheckOut = String(fields.get('checkOut'))
    if (nextCheckIn >= nextCheckOut) {
      setFormState('invalid')
      return
    }

    setFormState('applied')
    if (nextCheckIn === checkIn && nextCheckOut === checkOut) {
      void estimate.refetch()
    } else {
      void navigate({ search: { checkIn: nextCheckIn, checkOut: nextCheckOut } })
    }
  }

  return (
    <section aria-labelledby="estimate-heading">
      <h2 id="estimate-heading">Stay estimate</h2>
      <form className="discovery-dates" onChange={() => setFormState('editing')} onSubmit={applyDates}>
        <label>Check-in <input name="checkIn" type="date" max="9999-12-31" required defaultValue={checkIn} /></label>
        <label>Checkout <input name="checkOut" type="date" max="9999-12-31" required defaultValue={checkOut} /></label>
        <button type="submit">Estimate stay</button>
      </form>
      {formState === 'invalid' && <p role="alert">Choose a checkout date after check-in.</p>}
      <div aria-live="polite">
        {formState === 'applied' && estimate.isFetching && <p>Checking price and availability…</p>}
        {formState === 'applied' && estimate.isError && <p>Could not load the stay estimate.</p>}
        {formState === 'applied' && estimate.isSuccess && !estimate.isFetching && (
          typeof estimate.data === 'string'
            ? <p>{estimate.data}</p>
            : <p>
                {estimate.data.nights} {estimate.data.nights === 1 ? 'night' : 'nights'} at {formatGrosz(estimate.data.nightlyRateGrosz)} per night.
                {' '}<strong>Estimated total {formatGrosz(estimate.data.totalGrosz)}</strong>
              </p>
        )}
      </div>
    </section>
  )
}
