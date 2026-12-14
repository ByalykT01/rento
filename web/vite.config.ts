import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'
import { fileURLToPath } from 'node:url'

const projectRoot = fileURLToPath(new URL('../', import.meta.url))

export default defineConfig(({ mode }) => {
  const { RENTO_API_ORIGIN, RENTO_PORT } = loadEnv(mode, projectRoot, ['RENTO_API_ORIGIN', 'RENTO_PORT'])
  const apiOrigin = RENTO_API_ORIGIN || `http://127.0.0.1:${RENTO_PORT || '8080'}`

  return {
    plugins: [react()],
    server: {
      proxy: {
        '/api': apiOrigin,
        '/login': apiOrigin,
        '/logout': apiOrigin,
      },
    },
  }
})
