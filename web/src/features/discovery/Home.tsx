import { Title } from '@mantine/core'
import { Discovery } from './Discovery'

export function Home() {
  return (
    <div className="page-content discovery-page">
      <Title order={1}>Find a rental in Warsaw</Title>
      <Discovery />
    </div>
  )
}
