import { useState } from 'react'
import type { components } from './api.generated'
import './listingPhotos.css'

export function ListingPhotoImage({ photo, src, alt }: {
  photo: components['schemas']['ListingPhoto']
  src: string
  alt: string
}) {
  const [failed, setFailed] = useState(false)
  if (failed) return <p>Photo unavailable</p>
  return <img src={src} width={photo.width} height={photo.height} alt={alt} loading="lazy"
    onError={() => setFailed(true)} />
}
