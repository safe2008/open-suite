import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: 'e2e',
  timeout: 60_000,
  // The Chrome that is installed; set PW_CHANNEL to use another, or to nothing for Playwright's own.
  use: { channel: process.env.PW_CHANNEL ?? 'chrome' },
})
