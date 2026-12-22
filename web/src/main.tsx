import '@mantine/core/styles.css'
import '@mantine/dates/styles.css'
import { MantineProvider, type MantineColorSchemeManager } from '@mantine/core'
import { QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { RouterProvider } from '@tanstack/react-router'
import { router } from './router'
import { theme } from './theme'
import { sessionClient } from './session'
import './shell.css'

// Spring redirects back to the app after login and logout. Tell other open
// windows to recheck their own cookies without broadcasting account data.
const tabs = new BroadcastChannel('rento-session')
tabs.onmessage = () => { void sessionClient.invalidateQueries({ queryKey: ['session'] }) }
tabs.postMessage('check')

window.addEventListener('pagehide', () => {
  document.body.hidden = true
  tabs.close()
})
window.addEventListener('pageshow', event => {
  if (event.persisted) window.location.reload()
})
const colorSchemeManager: MantineColorSchemeManager = {
  get: defaultColorScheme => defaultColorScheme,
  set: () => {},
  clear: () => {},
  subscribe: () => {},
  unsubscribe: () => {},
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <MantineProvider theme={theme} colorSchemeManager={colorSchemeManager}>
      <QueryClientProvider client={sessionClient}><RouterProvider router={router} /></QueryClientProvider>
    </MantineProvider>
  </StrictMode>,
)
