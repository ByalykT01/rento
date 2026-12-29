import { createContext, useContext, useState, type Dispatch, type ReactNode, type SetStateAction } from 'react'

type Draft = { body: string; id?: string }
type Drafts = Map<string, Draft>

const DraftContext = createContext<[Drafts, Dispatch<SetStateAction<Drafts>>] | null>(null)

// Mounted once per signed-in inbox. Only the composer subscribes to edits.
export function InboxDrafts({ children }: { children: ReactNode }) {
  const state = useState<Drafts>(() => new Map())
  return <DraftContext.Provider value={state}>{children}</DraftContext.Provider>
}

export function useDraft(conversationId: string) {
  const context = useContext(DraftContext)
  if (!context) throw new Error('A message draft requires an open inbox.')
  const [drafts, setDrafts] = context
  const draft = drafts.get(conversationId)

  function save(value: Draft) {
    setDrafts(current => new Map(current).set(conversationId, value))
  }

  function acknowledge(id: string) {
    setDrafts(current => {
      // A late acknowledgement must never clear a newer draft.
      if (current.get(conversationId)?.id !== id) return current
      const next = new Map(current)
      next.delete(conversationId)
      return next
    })
  }

  return { body: draft?.body ?? '', id: draft?.id, save, acknowledge }
}
