import { Alert, Anchor, Paper, Text } from '@mantine/core'
import type { ReactNode } from 'react'

export function Loading() {
  return <Paper p="lg" role="status"><Text>Loading…</Text></Paper>
}

export function PageError() {
  return <Alert color="red">
    Could not load this page. <Anchor href={window.location.href}>Try again</Anchor>
  </Alert>
}

export function EmptyState({ children }: { children: ReactNode }) {
  return <Paper p="lg"><Text>{children}</Text></Paper>
}
