import { Alert, Button, FileInput, Group, SimpleGrid, Stack, Text, Title } from '@mantine/core'
import { useState, type SubmitEvent } from 'react'
import { api } from '../../api'
import { ListingPhotoImage } from '../../ListingPhotoImage'
import type { Session } from './listings'
import { photoLimit, useListingPhotos, type Upload } from './photos'

type Props = { session: Session; listingId: string; draft: boolean; busy: boolean }

export function ListingPhotos({ session, listingId, draft, busy }: Props) {
  const [selected, setSelected] = useState<Upload | null>(null)
  const { photos, change } = useListingPhotos(listingId, session)
  const full = (photos.data?.length ?? 0) >= photoLimit
  const disabled = busy || change.isPending

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!draft || !selected || disabled || full) return
    change.mutate({ upload: selected }, { onSuccess: () => setSelected(null) })
  }

  return (
    <Stack component="section" className="owner-panel" gap="sm" aria-label="Manage listing photos">
      <Title order={3}>Photos{photos.data && ' (' + photos.data.length + '/' + photoLimit + ')'}</Title>
      {photos.isPending && <Text role="status">Loading photos…</Text>}
      {photos.isError && <Alert color="red">Could not load photos. <Button variant="subtle" onClick={() => void photos.refetch()}>Try again</Button></Alert>}
      {photos.data?.length === 0 && <Text>No photos yet.</Text>}
      {!!photos.data?.length && <SimpleGrid component="ul" cols={{ base: 1, xs: 2, md: 4 }} p={0} m={0} style={{ listStyle: 'none' }}>
        {photos.data.map((photo, index) => <li key={photo.id}>
          <ListingPhotoImage photo={photo} src={api.ownerPhotoUrl(listingId, photo.id)} alt={`Photo ${index + 1}`} />
          {draft && <Button type="button" variant="subtle" color="red" aria-label={`Remove photo ${index + 1}`}
            disabled={disabled} onClick={() => change.mutate({ remove: photo.id })}>Remove</Button>}
        </li>)}
      </SimpleGrid>}
      {!draft && <Text>Unpublish the listing to edit its photos.</Text>}
      {draft && photos.isSuccess && (full ? <Text>This listing has {photoLimit} photos. Remove one to upload another.</Text> :
        <form onSubmit={submit}>
          <Group align="end" gap="sm">
            <FileInput label="Choose a photo" description="JPEG or PNG, up to 8 MiB and 20 megapixels"
              accept="image/jpeg,image/png" value={selected?.file ?? null} disabled={disabled}
              name="listing-photo" clearable onChange={file => {
                change.reset()
                setSelected(file ? { id: crypto.randomUUID(), file } : null)
              }} />
            <Button type="submit" disabled={!selected || disabled} loading={change.isPending && 'upload' in change.variables}>Upload photo</Button>
          </Group>
        </form>)}
      {change.isError && <Alert color="red">
        {change.error.message}
        <Button type="button" variant="subtle" onClick={() => {
          change.reset()
          void photos.refetch()
        }}>Reload photos</Button>
      </Alert>}
    </Stack>
  )
}
