import { Image, Text } from '@mantine/core'
import { useState } from 'react'
import type { components } from './api.generated'

export function ListingPhotoImage({ photo, src, alt }: {
  photo: components['schemas']['ListingPhoto']
  src: string
  alt: string
}) {
  const [failed, setFailed] = useState(false)
  if (failed) return <Text c="dimmed">Photo unavailable</Text>
  return <Image radius="md" fit="contain" mah="24rem" bg="var(--mantine-color-default-hover)" src={src} width={photo.width} height={photo.height} alt={alt} loading="lazy"
    onError={() => setFailed(true)} />
}
