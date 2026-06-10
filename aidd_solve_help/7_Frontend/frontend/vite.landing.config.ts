import { defineConfig, type Plugin } from 'vite'
import react from '@vitejs/plugin-react'
import path from 'path'

function landingIndexPlugin(): Plugin {
  return {
    name: 'landing-index',
    configureServer(server) {
      server.middlewares.use((req, _res, next) => {
        const url = req.url?.split('?')[0] ?? ''
        if (url === '/' || url === '/index.html') {
          req.url = '/landing.html'
          next()
          return
        }
        if (url.startsWith('/legal') && !url.includes('.')) {
          req.url = '/landing.html'
        }
        next()
      })
    },
  }
}

/** Отдельный dev-сервер лендинга: http://localhost:7777 (не трогает основное приложение на :5173 / :3000). */
export default defineConfig({
  base: '/',
  plugins: [react(), landingIndexPlugin()],
  resolve: {
    alias: { '@': path.resolve(__dirname, 'src') },
  },
  server: {
    host: true,
    port: 7777,
    strictPort: true,
  },
  build: {
    outDir: 'dist-landing',
    rollupOptions: {
      input: path.resolve(__dirname, 'landing.html'),
    },
  },
})
