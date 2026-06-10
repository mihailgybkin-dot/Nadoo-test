import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import path from 'path'

export default defineConfig(() => ({
  /**
   * Всегда `/`: при refresh на `/app/...` относительный `./` резолвит чанки как `/app/assets/...` → 404 и белый экран
   * (Docker :5173, LAN). Capacitor с `server.url` на тот же origin — тоже корректно.
   */
  base: '/',
  plugins: [react()],
  resolve: {
    alias: { '@': path.resolve(__dirname, 'src') },
  },
  optimizeDeps: {
    include: ['three', '@react-three/fiber', '@react-three/drei'],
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
        timeout: 300_000,
        proxyTimeout: 300_000,
      },
    },
  },
}))
