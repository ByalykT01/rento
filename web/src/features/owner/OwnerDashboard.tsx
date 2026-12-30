import { Alert, Button, Group, Stack, TextInput, Title } from '@mantine/core'
import { useFocusReturn } from '@mantine/hooks'
import { Link, useSearch } from '@tanstack/react-router'
import { useState } from 'react'
import { propertyDay } from '../../propertyDay'
import { useSession } from '../../session'
import { DraftEditor } from './DraftEditor'
import { ListingRow } from './ListingRow'
import { PortfolioCalendar } from './PortfolioCalendar'
import { useListings, type Listing, type Session } from './listings'
import './owner.css'

const filters = [
  { status: 'ALL', label: 'All' },
  { status: 'DRAFT', label: 'Drafts' },
  { status: 'PUBLISHED', label: 'Published' },
] as const

export function OwnerDashboard() {
  const owner = useSession().data?.owner
  const { month } = useSearch({ from: '/owner' })
  return (
    <div className="page-content owner-workspace">
      {owner && typeof owner === 'object'
        ? month
          ? <PortfolioCalendar key={owner.username} session={owner} month={month} />
          : <Portfolio key={owner.username} session={owner} />
        : <>
            <Title order={1}>Your listings</Title>
            {owner === 'signed-out' ? <a href="/login">Sign in as an owner</a> : <p>Owner tools are unavailable.</p>}
          </>}
    </div>
  )
}

function Portfolio({ session }: { session: Session }) {
  const listings = useListings(session)
  const [filter, setFilter] = useState<Listing['status'] | 'ALL'>('ALL')
  const [search, setSearch] = useState('')
  const [editor, setEditor] = useState<Listing | 'new' | null>(null)
  // The dialog unmounts on close, so its opener owns the focus transition.
  useFocusReturn({ opened: !!editor })
  const [notice, setNotice] = useState('')
  const rows = listings.data ?? []
  const term = search.trim().toLowerCase()
  const matches = (row: Listing) => (filter === 'ALL' || row.status === filter)
    && row.title.toLowerCase().includes(term)
  const visible = rows.filter(matches)

  function edit(listing: Listing | 'new') {
    setNotice('')
    setEditor(listing)
  }

  function showAll() {
    setSearch('')
    setFilter('ALL')
  }

  return (
    <Stack gap="lg">
      <Group justify="space-between">
        <Title order={1}>Your listings</Title>
        <Group>
          <Link to="/owner" search={{ month: propertyDay().slice(0, 7) }}>Portfolio calendar</Link>
          <Button onClick={() => edit('new')} disabled={!listings.isSuccess}>New draft</Button>
        </Group>
      </Group>
      {notice && <div role="status" className="owner-notice">{notice}</div>}
      {listings.isPending && <p role="status">Loading your listings…</p>}
      {listings.isError && <Alert color="red">Could not load your listings.{' '}
        <Button color="red" variant="subtle" onClick={() => void listings.refetch()}>Try again</Button>
      </Alert>}
      {listings.isSuccess && !rows.length && (
        <div className="owner-empty">
          <Title order={2}>You have no listings yet.</Title>
          <p>Start with a title. You can add a location, photos and availability before publishing.</p>
        </div>
      )}
      {listings.isSuccess && rows.length > 0 && (
        <div className="portfolio">
          <div className="portfolio-tools">
            <div role="group" aria-label="Filter by status" className="owner-filters">
              {filters.map(({ status, label }) => (
                <button key={status} aria-pressed={filter === status} onClick={() => setFilter(status)}>
                  {label} <span>{status === 'ALL' ? rows.length : rows.filter(row => row.status === status).length}</span>
                </button>
              ))}
            </div>
            <TextInput type="search" aria-label="Search listings" placeholder="Search by title"
              value={search} onChange={event => setSearch(event.currentTarget.value)} />
          </div>
          {!visible.length && <div className="owner-empty">
            No matching listings. <Button variant="subtle" onClick={showAll}>Clear filters</Button>
          </div>}
          <ul className="owner-list">
            {visible.map(listing => <ListingRow key={listing.id} listing={listing} session={session}
              onEdit={() => edit(listing)} onNotice={setNotice} />)}
          </ul>
        </div>
      )}
      {editor && <DraftEditor session={session} listing={editor === 'new' ? undefined : editor}
        latest={editor !== 'new' && listings.isSuccess ? rows.find(row => row.id === editor.id) : undefined}
        onRefresh={() => void listings.refetch()}
        onClose={() => setEditor(null)}
        onSaved={listing => {
          setEditor(null)
          if (!matches(listing)) showAll()
          setNotice('Draft saved for ' + listing.title + '.')
        }} />}
    </Stack>
  )
}
