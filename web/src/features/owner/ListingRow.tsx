import { Alert, Button } from '@mantine/core'
import { Link } from '@tanstack/react-router'
import { useIsMutating } from '@tanstack/react-query'
import { useState } from 'react'
import { formatGrosz } from '../../stayFormatting'
import { ListingCalendar } from './ListingCalendar'
import { ListingPhotos } from './ListingPhotos'
import { ListingRates } from './ListingRates'
import { photoChangeKey } from './photos'
import { hasMapPin, listingChangeKey, useListingChange, type Listing, type Session } from './listings'

type Props = {
  listing: Listing
  session: Session
  onEdit: () => void
  onNotice: (message: string) => void
}

export function ListingRow({ listing, session, onEdit, onNotice }: Props) {
  const [panel, setPanel] = useState<'photos' | 'calendar' | 'rates' | null>(null)
  const publication = useListingChange(session, listing.id)
  const publishing = useIsMutating({ mutationKey: listingChangeKey(session, listing.id) }) > 0
  const changingPhotos = useIsMutating({ mutationKey: photoChangeKey(listing.id) }) > 0
  const draft = listing.status === 'DRAFT'
  const needsPin = draft && !hasMapPin(listing)
  const busy = publishing || changingPhotos

  function togglePublication() {
    onNotice('')
    publication.mutate({ listing, published: draft }, {
      onSuccess: saved => onNotice(saved.title + (draft ? ' is now published.' : ' is back in drafts.')),
    })
  }

  return (
    <li aria-labelledby={'listing-' + listing.id}>
      <div className="listing-row">
        <div className="listing-summary">
          <span className="owner-status" data-status={listing.status}>{draft ? 'Draft' : 'Published'}</span>
          <h2 id={'listing-' + listing.id}>{listing.title}</h2>
          <div className="listing-terms">
            <span>{listing.nightlyRatePln == null ? 'Rate not set' : formatGrosz(Math.round(listing.nightlyRatePln * 100)) + ' / night'}</span>
            {listing.maxGuests != null && <span>{listing.maxGuests} {listing.maxGuests === 1 ? 'guest' : 'guests'}</span>}
          </div>
          {needsPin && <p className="missing-pin" id={'pin-' + listing.id}>Add a map location to publish.</p>}
          {listing.privateLocation && <details>
            <summary>Private location</summary>
            {listing.privateLocation.address} · {listing.privateLocation.latitude}, {listing.privateLocation.longitude}
          </details>}
        </div>
        <div className="listing-actions">
          {draft
            ? <Button variant="default" size="sm" disabled={busy} onClick={onEdit}>Edit draft</Button>
            : <Link to="/listings/$id" params={{ id: listing.id }} search={{}}>View listing</Link>}
          <Button size="sm" variant="subtle" aria-expanded={panel === 'photos'} disabled={busy}
            onClick={() => setPanel(panel === 'photos' ? null : 'photos')}>
            {panel === 'photos' ? 'Hide photos' : 'Manage photos'}
          </Button>
          <Button size="sm" variant="subtle" aria-expanded={panel === 'calendar'} disabled={busy}
            onClick={() => setPanel(panel === 'calendar' ? null : 'calendar')}>
            {panel === 'calendar' ? 'Hide calendar' : 'Manage calendar'}
          </Button>
          <Button size="sm" variant="subtle" aria-expanded={panel === 'rates'} disabled={busy}
            onClick={() => setPanel(panel === 'rates' ? null : 'rates')}>
            {panel === 'rates' ? 'Hide rates' : 'Manage rates'}
          </Button>
          <Button size="sm" variant={draft ? 'filled' : 'default'} disabled={needsPin || busy}
            aria-describedby={needsPin ? 'pin-' + listing.id : undefined}
            loading={publishing} onClick={togglePublication}>
            {draft ? 'Publish' : 'Unpublish'}
          </Button>
        </div>
      </div>
      {publication.isError && <Alert color="red">{publication.error.message}</Alert>}
      {panel === 'photos' && <ListingPhotos listingId={listing.id} draft={draft} session={session} busy={publishing} />}
      {panel === 'calendar' && <ListingCalendar listingId={listing.id} session={session} />}
      {panel === 'rates' && <ListingRates listing={listing} session={session} busy={busy} />}
    </li>
  )
}
