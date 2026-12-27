import { createServer } from 'vite'
import { createStudio } from '../../studio/backend/app.ts'

const api = createStudio()
const editor = await createServer({ server: { host: '127.0.0.1' } })
await api.listen({ port: 8471, host: '127.0.0.1' })
editor.httpServer?.once('close', () => api.close())
await editor.listen()
editor.printUrls()
