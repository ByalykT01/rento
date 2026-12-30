import { Alert, Button, Group, Stack, Text, Title } from '@mantine/core'
import { useState, type SubmitEvent } from 'react'
import { formatGrosz } from '../../stayFormatting'
import { ListingChanged, type Listing, type Session } from './listings'
import { useRates, type Rate } from './rates'

type Props = { listing: Listing; session: Session; busy: boolean }
type Editor = { revision: number; id: string; rate?: Rate; removing: boolean }

export function ListingRates({ listing, session, busy }: Props) {
  const { sheet, change, refresh } = useRates(listing.id, session)
  const [editor, setEditor] = useState<Editor | null>(null)
  const rates = sheet.data
  const stale = editor && (editor.revision !== rates?.revision || editor.revision !== listing.revision
    || change.error instanceof ListingChanged)

  function start(rate?: Rate, removing = false) {
    if (!rates) return
    change.reset()
    setEditor({ revision: rates.revision, id: rate?.id ?? crypto.randomUUID(), rate, removing })
  }

  function cancel() {
    setEditor(null)
    change.reset()
  }

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!editor || busy || stale || !sheet.isSuccess) return
    const { id, revision } = editor
    const saved = { onSuccess: () => setEditor(null) }
    if (editor.removing) {
      change.mutate({ id, removeAtRevision: revision }, saved)
      return
    }
    const fields = new FormData(event.currentTarget)
    change.mutate({ id, set: {
      expectedRevision: revision,
      startsOn: String(fields.get('startsOn')),
      endsOn: String(fields.get('endsOn')),
      nightlyRatePln: Number(fields.get('nightlyRatePln')),
    } }, saved)
  }

  const disabled = busy || !!editor || rates?.revision !== listing.revision
  return <Stack component="section" className="owner-panel" gap="sm" aria-label="Nightly rates">
    <Title order={3}>Nightly rates</Title>
    {sheet.isPending && <Text role="status">Loading rates…</Text>}
    {sheet.isError && <Alert color="red">Could not load rates.{' '}
      <Button variant="subtle" onClick={() => void sheet.refetch()}>Try again</Button>
    </Alert>}
    {sheet.isSuccess && rates && <>
      <Group justify="space-between">
        <Text fw={600}>{rates.baseRateGrosz == null ? 'Set a base rate in the draft to enable dated stays.'
          : 'Base rate ' + formatGrosz(rates.baseRateGrosz) + ' per night'}</Text>
        <Button size="sm" disabled={disabled || rates.baseRateGrosz == null} onClick={() => start()}>Add rate</Button>
      </Group>
      <Text size="sm">The end date is excluded. Adjacent ranges are allowed. Changes on published listings take effect immediately. Held and booked stays keep their agreed price.</Text>
      {rates.rates.length > 0 && <ul className="calendar-entries rates-list">
        {rates.rates.map(rate => <li key={rate.id}>
          <span>{rate.startsOn} – {rate.endsOn}</span>
          <strong>{formatGrosz(rate.nightlyRateGrosz)} / night</strong>
          <Group gap="xs">
            <Button size="sm" variant="default" disabled={disabled || rates.baseRateGrosz == null}
              aria-label={'Edit rate from ' + rate.startsOn} onClick={() => start(rate)}>Edit</Button>
            <Button size="sm" color="red" c="red.9" variant="subtle" disabled={disabled}
              aria-label={'Remove rate from ' + rate.startsOn} onClick={() => start(rate, true)}>Remove</Button>
          </Group>
        </li>)}
      </ul>}
    </>}
    {editor && <form className="block-form rate-form" onSubmit={submit}>
      {editor.removing
        ? <Text className="rate-actions">Remove the rate from {editor.rate?.startsOn} to {editor.rate?.endsOn}?</Text>
        : <>
            <label>First night<input type="date" name="startsOn" min="0001-01-01" max="9999-12-30"
              required disabled={busy} defaultValue={editor.rate?.startsOn} /></label>
            <label>End date<input type="date" name="endsOn" min="0001-01-02" max="9999-12-31"
              required disabled={busy} defaultValue={editor.rate?.endsOn} /></label>
            <label>Nightly rate (PLN)<input type="number" min="0.01" step="0.01" max="21474836.47"
              name="nightlyRatePln" required disabled={busy} defaultValue={editor.rate && editor.rate.nightlyRateGrosz / 100} /></label>
          </>}
      <Group className="rate-actions">
        <Button type="submit" color={editor.removing ? 'red.9' : undefined}
          disabled={busy || !!stale || !sheet.isSuccess}>{editor.removing ? 'Confirm removal' : 'Save rate'}</Button>
        <Button type="button" variant="default" disabled={busy} onClick={cancel}>Cancel</Button>
      </Group>
    </form>}
    {!change.isPending && (stale || (sheet.isSuccess && rates?.revision !== listing.revision))
      ? <Alert color="orange">This listing changed. Review the current rates and start the change again.{' '}
          <Button size="sm" variant="default" onClick={() => void refresh()}>Refresh rates</Button>
        </Alert>
      : change.isError && <Alert color="red">{change.error.message}</Alert>}
    {change.isSuccess && <Text role="status">{'set' in change.variables ? 'Rate saved.' : 'Rate removed.'}</Text>}
  </Stack>
}
