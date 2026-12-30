import { Button, Grid, Stack, Text } from '@mantine/core'
import { lazy, Suspense, useEffect, useState, type ComponentType } from 'react'
import { useSearch } from '@tanstack/react-router'
import { useMediaQuery } from '@mantine/hooks'
import type { MapProps } from './RentalMap'
import { discoverySearch, hasFilters } from './discoverySearch'
import { useRentalSearch } from './useRentalSearch'
import { StaySearch } from './StaySearch'
import { RentalResults } from './RentalResults'
import './discovery.css'

function MapLoadError({ setMapUnavailable }: MapProps) {
  useEffect(() => { setMapUnavailable(true) }, [setMapUnavailable])
  return null
}

const RentalMap = lazy<ComponentType<MapProps>>(() => import('./RentalMap').catch(() => ({ default: MapLoadError })))

export function Discovery() {
  const narrow = useMediaQuery('(max-width: 48em)', false, { getInitialValueInEffect: false })
  const [mobileMap, setMobileMap] = useState(false)
  const applied = useSearch({ from: '/', select: discoverySearch, structuralSharing: true })
  const [mapUnavailable, setMapUnavailable] = useState(false)
  const showMap = !mapUnavailable && (!narrow || mobileMap)
  const showList = !narrow || !showMap
  const [cityMode, setOverview] = useState(false)
  const overview = cityMode && showMap && !hasFilters(applied)
  const results = useRentalSearch(applied, overview)

  return (
    <Stack component="section" gap="lg" aria-label="Find a rental">
      <StaySearch applied={applied} onApply={() => setOverview(false)}
        onRepeat={() => void results.search.refetch()} />
      {narrow && !mapUnavailable && <Button variant="default"
        onClick={() => {
          setOverview(false)
          setMobileMap(!mobileMap)
        }}>
        {mobileMap ? 'Show list' : 'Show map'}
      </Button>}
      <Grid gap="lg" align="flex-start">
        {showMap && <Grid.Col span={narrow ? 12 : 7} order={narrow ? 1 : 2} className="map-column">
          <Suspense fallback={<Text role="status">Loading map…</Text>}>
            <RentalMap applied={applied} features={results.features} overview={overview}
              setOverview={setOverview} setMapUnavailable={setMapUnavailable} />
          </Suspense>
        </Grid.Col>}
        <Grid.Col span={narrow || !showMap ? 12 : 5} order={narrow ? 2 : 1}>
          <RentalResults {...results} applied={applied} overview={overview} showList={showList}
            mapUnavailable={mapUnavailable} />
        </Grid.Col>
      </Grid>
    </Stack>
  )
}
