import { defineConfig, type Plugin } from 'vite'
import react from '@vitejs/plugin-react'
import fs from 'fs'
import path from 'path'

/**
 * Dev fallback: если public/models/room ещё пуст — отдаём из game-room-demo.
 * На проде модели лежат в frontend/public/models/room/ и попадают в dist.
 */
function serveRoomModels(): Plugin {
  const root = path.resolve(__dirname, '../../../game-room-demo/public/models')
  return {
    name: 'serve-room-models',
    configureServer(server) {
      server.middlewares.use((req, res, next) => {
        const url = (req.url || '').split('?')[0]
        if (!url.startsWith('/models/room/')) return next()
        const name = path.basename(url)
        if (!/^[\w.-]+$/.test(name)) return next()
        const localPublic = path.resolve(__dirname, 'public/models/room', name)
        const file = fs.existsSync(localPublic) ? localPublic : path.join(root, name)
        const allowed = fs.existsSync(localPublic)
          ? path.resolve(__dirname, 'public/models/room')
          : root
        if (path.dirname(file) !== allowed || !fs.existsSync(file)) return next()
        res.setHeader('Content-Type', 'model/gltf-binary')
        res.setHeader('Cache-Control', 'public, max-age=3600')
        fs.createReadStream(file).pipe(res)
      })
    },
  }
}

/**
 * Панель SBPTestCase нужна на VPS с test.best2pay.net (флаг с бэка paygine_sbp_test).
 * Вырезать только явно: VITE_STRIP_SBP_TEST_PANEL=true на живом проде без тестового шлюза.
 */
function stripSbpTestPanel(mode: string) {
  const stubId = '\0paygine-sbp-test-stub'
  const forceStrip = process.env.VITE_STRIP_SBP_TEST_PANEL === 'true'
  return {
    name: 'strip-sbp-test-panel',
    enforce: 'pre' as const,
    resolveId(source: string) {
      if (!forceStrip || mode !== 'production') return null
      if (source.replace(/\\/g, '/').includes('PaygineSbpTestPanel')) return stubId
      return null
    },
    load(id: string) {
      if (id !== stubId) return null
      return 'export function PaygineSbpTestPanel(){return null}\nexport default PaygineSbpTestPanel\n'
    },
  }
}

export default defineConfig(({ mode }) => ({
  /**
   * Всегда `/`: при refresh на `/app/...` относительный `./` резолвит чанки как `/app/assets/...` → 404 и белый экран
   * (Docker :5173, LAN). Capacitor с `server.url` на тот же origin — тоже корректно.
   */
  base: '/',
  plugins: [stripSbpTestPanel(mode), serveRoomModels(), react()],
  resolve: {
    alias: { '@': path.resolve(__dirname, 'src') },
  },
  optimizeDeps: {
    include: ['three', '@react-three/fiber', '@react-three/drei'],
  },
  build: {
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (id.includes('node_modules/three') || id.includes('@react-three') || id.includes('node_modules\\three')) {
            return 'three'
          }
          if (id.includes('@2gis/mapgl')) return 'map'
          if (id.includes('@mantine')) return 'mantine'
          if (id.includes('@vkid')) return 'vkid'
        },
      },
    },
  },
  server: {
    host: true,
    /** CLI: dev → 5173, dev:hmr → 5174 (рядом с Docker nginx на 5173). */
    port: Number(process.env.VITE_DEV_PORT) || 5173,
    strictPort: true,
    proxy: {
      '/v1': {
        target: 'http://localhost:8080',
        changeOrigin: true,
        ws: true,
        timeout: 300_000,
        proxyTimeout: 300_000,
      },
    },
  },
}))
