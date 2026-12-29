import { Alert, Button, Group, Modal, SimpleGrid, Stack, Text, Textarea, TextInput } from '@mantine/core'
import { useState, type SubmitEvent } from 'react'
import { locationMode, readDraft, type LocationMode } from './draft'
import { useListingChange, type Listing, type Session } from './listings'

type Props = {
  session: Session
  listing?: Listing
  onSaved: (listing: Listing) => void
  onClose: () => void
}

export function DraftEditor({ session, listing, onSaved, onClose }: Props) {
  const save = useListingChange(session, listing?.id)
  const [mode, setMode] = useState(() => locationMode(listing))
  const [error, setError] = useState('')

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (save.isPending) return
    try {
      const draft = readDraft(new FormData(event.currentTarget), mode)
      setError('')
      save.mutate({ id: listing?.id, draft }, { onSuccess: onSaved })
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : 'Check your listing details.')
    }
  }

  return (
    <Modal opened title={listing ? 'Edit draft' : 'New draft'} size="lg" centered
      onClose={onClose} closeOnClickOutside={false} closeOnEscape={!save.isPending} withCloseButton={!save.isPending}>
      <form className="draft-editor" onSubmit={submit}>
        <fieldset disabled={save.isPending}>
          <Stack gap="md">
            <TextInput label="Title" name="title" defaultValue={listing?.title} maxLength={120} required data-autofocus />
            <Textarea label="Description" name="description" defaultValue={listing?.description ?? ''} maxLength={4000} rows={3} />
            <SimpleGrid cols={{ base: 1, xs: 2 }}>
              <TextInput label="Guest capacity" name="maxGuests" type="number" min={1} max={2147483647}
                defaultValue={listing?.maxGuests ?? ''} />
              <TextInput label="Nightly rate (PLN)" name="nightlyRatePln" type="number" min="0.01"
                max="21474836.47" step="0.01" defaultValue={listing?.nightlyRatePln ?? ''} />
            </SimpleGrid>
            <LocationFields listing={listing} mode={mode} select={setMode} />
            {(error || save.isError) && <Alert color="red">{error || save.error?.message}</Alert>}
            <Group justify="end">
              <Button variant="default" type="button" onClick={onClose}>Cancel</Button>
              <Button type="submit" loading={save.isPending}>Save draft</Button>
            </Group>
          </Stack>
        </fieldset>
      </form>
    </Modal>
  )
}

type LocationProps = { listing?: Listing; mode: LocationMode; select: (mode: LocationMode) => void }

function LocationFields({ listing, mode, select }: LocationProps) {
  const exact = listing?.privateLocation
  return (
    <fieldset>
      <legend>Location</legend>
      <div className="location-options">
        <label><input type="radio" name="mode" checked={mode === 'later'} onChange={() => select('later')} /> Add later</label>
        <label><input type="radio" name="mode" checked={mode === 'public'} onChange={() => select('public')} /> Public pin</label>
        <label><input type="radio" name="mode" checked={mode === 'private'} onChange={() => select('private')} /> Private address</label>
      </div>
      {mode === 'later' && <Text size="sm">You can save without a location. A map pin is required to publish.</Text>}
      {exact && mode !== 'private' && <Alert color="orange">Saving will remove the saved private address and exact pin.</Alert>}
      <fieldset hidden={mode !== 'public'} disabled={mode !== 'public'}>
        <Stack gap="xs">
          <Text size="sm">Enter an approximate point near the property. These coordinates will be public.</Text>
          <SimpleGrid cols={2}>
            <TextInput label="Longitude" name="longitude" type="number" min={-180} max={180}
              step="any" defaultValue={listing?.longitude ?? ''} required />
            <TextInput label="Latitude" name="latitude" type="number" min={-90} max={90}
              step="any" defaultValue={listing?.latitude ?? ''} required />
          </SimpleGrid>
        </Stack>
      </fieldset>
      <fieldset hidden={mode !== 'private'} disabled={mode !== 'private'}>
        <Stack gap="xs">
          <Text size="sm">Confirmed renters can see the exact location until checkout day. The public map shows an approximate pin.</Text>
          <TextInput label="Private address" name="privateAddress" maxLength={300} defaultValue={exact?.address ?? ''} required />
          <SimpleGrid cols={2}>
            <TextInput label="Exact longitude" name="exactLongitude" type="number" min={-180} max={180}
              step="any" defaultValue={exact?.longitude ?? ''} required />
            <TextInput label="Exact latitude" name="exactLatitude" type="number" min={-90} max={90}
              step="any" defaultValue={exact?.latitude ?? ''} required />
          </SimpleGrid>
        </Stack>
      </fieldset>
    </fieldset>
  )
}
