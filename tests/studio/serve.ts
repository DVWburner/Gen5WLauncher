import { createStudio } from '../../studio/backend/app.ts'
import { mkdtempSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { tmpdir } from 'node:os'
const dir = mkdtempSync(join(tmpdir(), 'studio-browser-'))
const app = createStudio(dir)
await app.listen({ host: '127.0.0.1', port: 18471 })
process.on('SIGTERM', async () => {
  await app.close()
  rmSync(dir, { recursive: true, force: true })
})
