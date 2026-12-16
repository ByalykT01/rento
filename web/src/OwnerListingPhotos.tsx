import { Alert, Button, FileInput } from '@mantine/core'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type SubmitEvent } from 'react'
import { api, isSuccess } from './api'
import { ListingPhotoImage } from './ListingPhotoImage'
import type { components } from './api.generated'

type Session = components['schemas']['Session']
type Upload = { id: string; file: File }
type Change = { upload: Upload } | { remove: string }

export function OwnerListingPhotos({ session, listingId, draft }: { session: Session; listingId: string; draft: boolean }) {
  const client = useQueryClient()
  const [selected, setSelected] = useState<Upload | null>(null)
  const queryKey = ['owner-photos', session.username, listingId]
  const photos = useQuery({
    queryKey,
    gcTime: 0,
    queryFn: async ({ signal }) => {
      const response = await api.ownerPhotos(listingId, signal)
      if (!isSuccess(response.status)) throw new Error('Could not load photos.')
      return response.data
    },
  })
  const change = useMutation({
    mutationFn: async (command: Change) => {
      if ('remove' in command) {
        const response = await api.removeListingPhoto(listingId, command.remove, session)
        if (response.status === 409) throw new Error('Unpublish the listing before removing photos.')
        if (!isSuccess(response.status)) throw new Error('Could not remove the photo. Try again.')
        return
      }
      const { id, file } = command.upload
      if (file.size > 8 * 1024 * 1024) throw new Error('Choose a photo up to 8 MiB.')
      const response = await api.uploadListingPhoto(listingId, id, file, session)
      if (!isSuccess(response.status)) {
        const problem = response.data
        const detail = problem && typeof problem === 'object' && 'detail' in problem ? problem.detail : null
        throw new Error(detail || 'Could not upload the photo. Try again.')
      }
    },
    onSuccess: async (_result, command) => {
      if ('upload' in command) setSelected(null)
      await Promise.all([
        client.invalidateQueries({ queryKey }),
        client.invalidateQueries({ queryKey: ['listing', listingId] }),
      ])
    },
  })
  const full = (photos.data?.length ?? 0) >= 12

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (draft && selected) change.mutate({ upload: selected })
  }

  return (
    <section aria-label="Manage listing photos">
      <h3>Photos</h3>
      {photos.isPending && <p role="status">Loading photos…</p>}
      {photos.isError && <Alert color="red">{photos.error.message}</Alert>}
      {photos.data?.length === 0 && <p>No photos yet.</p>}
      {!!photos.data?.length && <ul className="listing-photo-grid">
        {photos.data.map((photo, index) => <li key={photo.id}>
          <ListingPhotoImage photo={photo} src={api.ownerPhotoUrl(listingId, photo.id)} alt={`Photo ${index + 1}`} />
          {draft && <Button type="button" variant="subtle" color="red" aria-label={`Remove photo ${index + 1}`}
            disabled={change.isPending} onClick={() => change.mutate({ remove: photo.id })}>Remove</Button>}
        </li>)}
      </ul>}
      {!draft && <p>Unpublish the listing to edit its photos.</p>}
      {draft && photos.isSuccess && (full ? <p>This listing has 12 photos. Remove one to upload another.</p> :
        <form className="owner-actions" onSubmit={submit}>
          <FileInput label="Choose a photo" description="JPEG or PNG, up to 8 MiB and 20 megapixels"
            accept="image/jpeg,image/png" value={selected?.file ?? null} disabled={change.isPending}
            clearable onChange={file => {
              change.reset()
              setSelected(file ? { id: crypto.randomUUID(), file } : null)
            }} />
          <Button type="submit" disabled={!selected} loading={change.isPending && !!selected}>Upload photo</Button>
        </form>)}
      {change.isError && <Alert color="red">{change.error.message}</Alert>}
    </section>
  )
}
