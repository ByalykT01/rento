import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig(({ mode }) => {
  const apiOrigin = loadEnv(mode, '.', 'RENTO_API_ORIGIN').RENTO_API_ORIGIN || 'http://127.0.0.1:8080'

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
