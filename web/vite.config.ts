import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

export default defineConfig({
  plugins: [react()],
  // The server's content policy allows files of its own only, so nothing may be inlined as a data: address.
  build: { assetsInlineLimit: 0 },
})
