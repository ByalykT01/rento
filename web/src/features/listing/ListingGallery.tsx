import { Button, Group, Stack, Text } from '@mantine/core'
import { useState } from 'react'
import { api } from '../../api'
import { ListingPhotoImage } from '../../ListingPhotoImage'
import type { components } from '../../api.generated'

export function ListingGallery({ listing }: { listing: components['schemas']['ListingDetails'] }) {
  const [selected, setSelected] = useState(0)
  const index = Math.min(selected, listing.photos.length - 1)
  const photo = listing.photos[index]

  return (
    <Stack component="section" aria-label="Listing photos" gap="sm">
      <ListingPhotoImage key={photo.id} photo={photo} src={api.listingPhotoUrl(listing.id, photo.id)}
        alt={`${listing.title}, photo ${index + 1}`} loading="eager" />
      {listing.photos.length > 1 && <Group justify="space-between" gap="xs">
        <Button type="button" variant="default" size="sm" disabled={index === 0}
          onClick={() => setSelected(index - 1)}>Previous photo</Button>
        <Text size="sm" aria-live="polite">{index + 1} of {listing.photos.length}</Text>
        <Button type="button" variant="default" size="sm" disabled={index === listing.photos.length - 1}
          onClick={() => setSelected(index + 1)}>Next photo</Button>
      </Group>}
    </Stack>
  )
}
