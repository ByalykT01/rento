import { Alert, Button, Group, Modal, SimpleGrid, Stack, Text, Textarea, TextInput } from '@mantine/core'
import { useState, type SubmitEvent } from 'react'
import { locationMode, readDraft, reapplyDraft, type LocationMode } from './draft'
import { ListingChanged, useListingChange, type Listing, type Session } from './listings'

type Props = {
  session: Session
  listing?: Listing
  latest?: Listing
  onRefresh: () => void
  onSaved: (listing: Listing) => void
  onClose: () => void
}

export function DraftEditor({ session, listing, latest, onRefresh, onSaved, onClose }: Props) {
  const save = useListingChange(session, listing?.id)
  const [mode, setMode] = useState(() => locationMode(listing))
  const [error, setError] = useState('')

  const [{ base, values }, setDraft] = useState({ base: listing, values: listing })
  const changed = base && latest && latest.revision !== base.revision
  const stale = changed || save.error instanceof ListingChanged

  function review(saved: Listing, fields: Listing) {
    setDraft({ base: saved, values: fields })
    setMode(locationMode(fields))
    setError('')
    save.reset()
  }

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (save.isPending) return
    try {
      const draft = readDraft(new FormData(event.currentTarget), mode)
      setError('')
      if (stale) {
        if (changed && latest.status === 'DRAFT') review(latest, reapplyDraft(base, draft, latest))
        return
      }
      save.mutate({ listing: base, draft }, { onSuccess: onSaved })
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : 'Check your listing details.')
    }
  }

  return (
    <Modal opened title={listing ? 'Edit draft' : 'New draft'} size="lg" centered
      returnFocus={false} closeButtonProps={{ 'aria-label': 'Close draft editor' }}
      onClose={onClose} closeOnClickOutside={false} closeOnEscape={!save.isPending} withCloseButton={!save.isPending}>
      <form className="draft-editor" onSubmit={submit}>
        <fieldset key={base?.revision} disabled={save.isPending}>
          <Stack gap="md">
            {stale && <Alert color="orange" title="This listing changed">
              {changed ? <Stack gap="xs">
                <SavedDetails listing={latest} />
                {latest.status === 'PUBLISHED'
                  ? <Text size="sm">This listing is published. Unpublish it before editing.</Text>
                  : <>
                      <Text size="sm">Review your edits alongside the latest details. Where both versions changed the same field, your value is kept for review.</Text>
                      <Button type="button" variant="default" onClick={() => review(latest, latest)}>Discard my edits</Button>
                    </>}
              </Stack> : <Button type="button" variant="light" onClick={onRefresh}>Reload saved version</Button>}
            </Alert>}
            {!stale && base !== listing && <Text role="status" size="sm">Review the updated draft before saving.</Text>}
            <TextInput label="Title" name="title" defaultValue={values?.title} maxLength={120} required
              data-autofocus autoFocus={base !== listing} />
            <Textarea label="Description" name="description" defaultValue={values?.description ?? ''} maxLength={4000} rows={3} />
            <SimpleGrid cols={{ base: 1, xs: 2 }}>
              <TextInput label="Guest capacity" name="maxGuests" type="number" min={1} max={2147483647}
                defaultValue={values?.maxGuests ?? ''} />
              <TextInput label="Nightly rate (PLN)" name="nightlyRatePln" type="number" min="0.01"
                max="21474836.47" step="0.01" defaultValue={values?.nightlyRatePln ?? ''} />
            </SimpleGrid>
            <LocationFields listing={values} mode={mode} select={setMode} />
            {(error || (save.isError && !stale)) && <Alert color="red">{error || save.error?.message}</Alert>}
            <Group justify="end">
              <Button variant="default" type="button" onClick={onClose}>Cancel</Button>
              {(!stale || (changed && latest.status === 'DRAFT')) &&
                <Button type="submit" loading={save.isPending}>{stale ? 'Review my changes' : 'Save draft'}</Button>}
            </Group>
          </Stack>
        </fieldset>
      </form>
    </Modal>
  )
}

function SavedDetails({ listing }: { listing: Listing }) {
  const pin = listing.privateLocation ?? listing
  return <details>
    <summary>Compare with saved version</summary>
    <Text size="sm">{listing.title}</Text>
    <Text size="sm">{listing.description || 'No description'}</Text>
    <Text size="sm">Guest capacity: {listing.maxGuests ?? 'Not set'}</Text>
    <Text size="sm">Nightly rate (PLN): {listing.nightlyRatePln ?? 'Not set'}</Text>
    <Text size="sm">{listing.privateLocation?.address ?? (pin.longitude == null ? 'No location' : 'Public pin')}
      {pin.longitude != null && ` · ${pin.longitude}, ${pin.latitude}`}</Text>
  </details>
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
