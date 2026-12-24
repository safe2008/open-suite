import react from '@vitejs/plugin-react'
import { defineConfig, type ProxyOptions } from 'vite'

// "npm run dev" serves the pages from here and passes everything else on to a running ./run-web.sh.
const HOST = '127.0.0.1' // the Web App's own, so the cookie of its sign-in link counts here too
const DEV = `http://${HOST}:5173`
const APP = `http://${HOST}:${process.env.OPEN_SUITE_PORT ?? 8090}`

const toApp: ProxyOptions = {
  target: APP,
  changeOrigin: true,
  configure: (proxy) => {
    proxy.on('proxyReq', (request, { headers }) => {
      // The Web App answers its own pages only, and in development they are these. Any other origin is passed on as
      // it is, and refused there.
      if (headers.origin === DEV) request.setHeader('Origin', APP)
    })
  },
}

export default defineConfig({
  plugins: [react()],
  // The server's content policy allows files of its own only, so nothing may be inlined as a data: address.
  build: { assetsInlineLimit: 0 },
  server: {
    host: HOST,
    port: 5173,
    strictPort: true,
    cors: false,
    proxy: { '/api': toApp, '/login': toApp },
  },
})
