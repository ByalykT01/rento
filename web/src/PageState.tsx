import { Alert } from '@mantine/core'
import type { ReactNode } from 'react'

export function Loading() {
  return <p className="page-state" role="status">Loading…</p>
}

export function PageError() {
  return <Alert className="page-state" color="red">
    Could not load this page. <a href={window.location.href}>Try again</a>
  </Alert>
}

export function EmptyState({ children }: { children: ReactNode }) {
  return <p className="page-state">{children}</p>
}
