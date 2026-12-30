import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, isAuthError, isSuccess } from '../../api'
import { invalidateListing } from '../listing/listingQuery'
import { listingsKey, type Session } from './listings'

export type Upload = { id: string; file: File }
type Change = { upload: Upload } | { remove: string }

export const photoLimit = 12
export const photoChangeKey = (id: string) => ['owner-photo-change', id]

async function changePhoto(listingId: string, session: Session, command: Change) {
  if ('upload' in command && command.upload.file.size > 8 * 1024 * 1024) {
    throw new Error('Choose a photo up to 8 MiB.')
  }
  const result = await ('upload' in command
    ? api.uploadListingPhoto(listingId, command.upload.id, command.upload.file, session)
    : api.removeListingPhoto(listingId, command.remove, session)
  ).catch(() => {
    throw new Error('upload' in command
      ? 'Could not confirm the upload. Try again with the same file.'
      : 'Could not confirm removal. Reload the photos to check.')
  })
  if (isSuccess(result.status)) return
  if (isAuthError(result.status)) throw new Error('Sign in again to manage photos.')
  const problem = result.data
  if (problem && typeof problem === 'object' && 'detail' in problem && problem.detail) {
    throw new Error(problem.detail)
  }
  if (result.status === 409) throw new Error('Check the listing status and photo limit before trying again.')
  throw new Error('Could not update photos. Please try again.')
}

export function useListingPhotos(listingId: string, session: Session) {
  const client = useQueryClient()
  const queryKey = ['owner-photos', session.username, listingId]
  const photos = useQuery({
    queryKey,
    gcTime: 0,
    retry: false,
    queryFn: async ({ signal }) => {
      const response = await api.ownerPhotos(listingId, signal)
      if (!isSuccess(response.status)) throw new Error('Could not load photos.')
      return response.data
    },
  })
  const change = useMutation({
    mutationKey: photoChangeKey(listingId),
    mutationFn: (command: Change) => changePhoto(listingId, session, command),
    onSuccess: () => Promise.all([
      client.invalidateQueries({ queryKey }),
      client.invalidateQueries({ queryKey: listingsKey(session) }),
      invalidateListing(client, listingId),
    ]),
  })

  return { photos, change }
}
