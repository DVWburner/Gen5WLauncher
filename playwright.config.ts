import { defineConfig } from '@playwright/test'

const url = 'http://127.0.0.1:18471'

export default defineConfig({
  testDir: 'tests',
  testMatch: '**/*.spec.ts',
  workers: 1,
  use: { baseURL: url },
  webServer: {
    command: 'node --import tsx tests/serve.ts',
    url: url + '/api/packs',
    gracefulShutdown: { signal: 'SIGTERM', timeout: 5000 },
  },
})
